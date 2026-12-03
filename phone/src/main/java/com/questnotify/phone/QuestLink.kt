package com.turnertechsolutions.headsupvr.phone

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.turnertechsolutions.headsupvr.shared.Protocol
import com.turnertechsolutions.headsupvr.shared.SecureChannel
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps one encrypted connection open to the Quest and pushes queued notifications over it.
 * Runs on its own background thread. The connection is TCP over Wi-Fi (headset found via mDNS, or the
 * IP address typed in the app) or, when the headset isn't on the same Wi-Fi, Bluetooth RFCOMM to a
 * paired headset. Both carry exactly the same encrypted frames.
 */
object QuestLink {
    private const val TAG = "QuestLink"
    private const val HANDSHAKE_TIMEOUT_MS = 10_000L

    enum class State { NO_CODE, SEARCHING, CONNECTING, CONNECTED, BAD_CODE, OFFLINE }

    @Volatile var state = State.SEARCHING
        private set
    @Volatile var detail = ""
        private set
    /** "Wi-Fi" or "Bluetooth" while connected, otherwise empty. */
    @Volatile var transport = ""
        private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val queue = LinkedBlockingDeque<JSONObject>(100)
    private val wake = LinkedBlockingQueue<Unit>()
    private val KICK = JSONObject() // sentinel: "drop the connection and start over"

    private lateinit var app: Context
    private var worker: Thread? = null
    /** The open (or opening) socket, so [reconnect] can abort it from any thread. */
    @Volatile private var current: Closeable? = null
    @Volatile private var backoffMs = 2_000L

    /** Version the connected Quest app speaks (1 = no replies). */
    @Volatile var peerVersion = 1
        private set

    /** Called on the reader thread for every message from the Quest except pongs. */
    @Volatile var inbound: ((JSONObject) -> Unit)? = null

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    @Synchronized
    fun start(context: Context) {
        app = context.applicationContext
        if (worker?.isAlive == true) return
        worker = Thread({ runLoop() }, "QuestLink").apply {
            isDaemon = true
            start()
        }
    }

    /** Queue a message for the Quest. If the queue is full the oldest message is dropped. */
    fun send(json: JSONObject) {
        while (!queue.offerLast(json)) queue.pollFirst()
    }

    /** Drop the current connection and retry right away (e.g. after the pairing code or transport changed). */
    fun reconnect() {
        backoffMs = 2_000L
        queue.offerFirst(KICK)
        wake.offer(Unit)
        closeCurrent()
    }

    // --- Bluetooth helpers for the UI ------------------------------------------------------

    /** Android 12+ needs the "Nearby devices" (BLUETOOTH_CONNECT) permission to use paired devices. */
    fun bluetoothAllowed(c: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun adapter(c: Context): BluetoothAdapter? =
        (c.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun bluetoothOn(c: Context): Boolean = bluetoothAllowed(c) && adapter(c)?.isEnabled == true

    /** Paired (bonded) devices as (address, name), for picking the headset by hand. */
    @SuppressLint("MissingPermission") // guarded by bluetoothAllowed()
    fun pairedDevices(c: Context): List<Pair<String, String>> {
        if (!bluetoothAllowed(c)) return emptyList()
        return try {
            adapter(c)?.bondedDevices.orEmpty()
                .map { it.address to (it.name ?: it.address) }
                .sortedWith(compareByDescending<Pair<String, String>> { looksLikeQuest(it.second) }.thenBy { it.second })
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    // ---------------------------------------------------------------------------------------

    private class BadCodeException : Exception()

    /** No way to reach the headset right now; [message] explains why. */
    private class NoLinkException(message: String) : Exception(message)

    /** One open connection to the headset, over either transport. */
    private class Conn(val input: InputStream, val output: OutputStream, val via: String, val closer: Closeable)

    private fun runLoop() {
        while (true) {
            try {
                val code = Prefs.pairingCode(app)
                if (code == null) {
                    set(State.NO_CODE, "Enter the pairing code shown in the Quest app.")
                    pause(5_000)
                    continue
                }
                session(code, open())
            } catch (e: BadCodeException) {
                set(
                    State.BAD_CODE,
                    "The Quest rejected the pairing code. Re-enter the code shown in the headset."
                )
                pause(15_000)
            } catch (e: NoLinkException) {
                set(State.OFFLINE, e.message ?: "Quest not found.")
                pauseWithBackoff()
            } catch (e: Exception) {
                Log.i(TAG, "Connection ended: $e")
                set(State.OFFLINE, "Disconnected (${e.message ?: e.javaClass.simpleName}). Retrying…")
                pauseWithBackoff()
            }
        }
    }

    /** Opens a connection using the transport chosen in the app: Wi-Fi, Bluetooth, or Wi-Fi then Bluetooth. */
    private fun open(): Conn {
        val mode = Prefs.transport(app)
        var wifiProblem: String? = null

        if (mode != Prefs.TRANSPORT_BLUETOOTH) {
            set(State.SEARCHING, "Looking for your Quest on Wi-Fi…")
            val target = findQuest()
            if (target == null) {
                wifiProblem = "Quest not found on Wi-Fi."
            } else {
                set(State.CONNECTING, "Connecting to ${target.address?.hostAddress ?: target.hostString}…")
                try {
                    return openTcp(target)
                } catch (e: IOException) {
                    if (mode == Prefs.TRANSPORT_WIFI) throw e
                    Log.i(TAG, "Wi-Fi connect failed, trying Bluetooth: $e")
                    wifiProblem = "Couldn't reach the Quest on Wi-Fi."
                }
            }
            if (mode == Prefs.TRANSPORT_WIFI) {
                throw NoLinkException(
                    "Quest not found. Make sure the HeadsUp Vr app has been opened on the " +
                        "headset and both devices are on the same Wi-Fi."
                )
            }
        }

        return try {
            openBluetooth()
        } catch (e: NoLinkException) {
            throw if (wifiProblem != null) NoLinkException("$wifiProblem ${e.message}") else e
        }
    }

    private fun openTcp(target: InetSocketAddress): Conn {
        val s = Socket()
        current = s
        try {
            s.connect(target, 5_000)
            s.tcpNoDelay = true
            return Conn(s.getInputStream(), s.getOutputStream(), "Wi-Fi", s)
        } catch (e: IOException) {
            closeCurrent()
            throw e
        }
    }

    @SuppressLint("MissingPermission") // guarded by bluetoothAllowed()
    private fun openBluetooth(): Conn {
        val adapter = adapter(app) ?: throw NoLinkException("This phone has no Bluetooth.")
        if (!bluetoothAllowed(app)) {
            throw NoLinkException("To connect over Bluetooth, tap \"Allow Bluetooth\" in the app.")
        }
        if (!adapter.isEnabled) throw NoLinkException("Turn on Bluetooth to connect without Wi-Fi.")

        val candidates = bluetoothCandidates(adapter)
        if (candidates.isEmpty()) {
            throw NoLinkException("To use Bluetooth, pair this phone with your Quest in Bluetooth settings.")
        }
        val uuid = UUID.fromString(Protocol.BT_UUID)
        for (device in candidates) {
            val name = device.name ?: device.address
            set(State.CONNECTING, "Connecting to $name over Bluetooth…")
            try {
                // Discovery slows connections down a lot; we never start it, but another app might have.
                try { adapter.cancelDiscovery() } catch (_: SecurityException) {}
                val s = device.createRfcommSocketToServiceRecord(uuid)
                current = s
                s.connect() // fails quickly if the device doesn't run our service, ~10 s if it's out of range
                Prefs.setBtLast(app, device.address)
                return Conn(s.inputStream, s.outputStream, "Bluetooth", s)
            } catch (e: IOException) {
                Log.i(TAG, "Bluetooth connect to $name failed: $e")
                closeCurrent()
            }
        }
        throw NoLinkException(
            "Your Quest didn't answer over Bluetooth. Open HeadsUp Vr on the headset once and check that " +
                "Bluetooth is on there."
        )
    }

    /** The chosen headset, or else the last one that worked plus anything named like a Quest. */
    @SuppressLint("MissingPermission")
    private fun bluetoothCandidates(adapter: BluetoothAdapter): List<BluetoothDevice> {
        val bonded = adapter.bondedDevices.orEmpty().toList()
        Prefs.btDevice(app)?.let { chosen -> return bonded.filter { it.address == chosen } }
        val last = Prefs.btLast(app)
        val likely = bonded
            .filter { it.address == last || looksLikeQuest(it.name) }
            .sortedByDescending { it.address == last }
        if (likely.isNotEmpty()) return likely
        // Nothing recognisable: try a few paired devices that aren't headphones, watches, keyboards, etc.
        val accessories = setOf(
            BluetoothClass.Device.Major.AUDIO_VIDEO, BluetoothClass.Device.Major.PERIPHERAL,
            BluetoothClass.Device.Major.WEARABLE, BluetoothClass.Device.Major.HEALTH,
            BluetoothClass.Device.Major.TOY, BluetoothClass.Device.Major.IMAGING
        )
        return bonded.filter { it.bluetoothClass?.majorDeviceClass !in accessories }.take(4)
    }

    private fun looksLikeQuest(name: String?): Boolean {
        val n = name?.lowercase() ?: return false
        return "quest" in n || "oculus" in n || "meta" in n
    }

    private fun session(code: String, conn: Conn) {
        val channel = SecureChannel(code)
        current = conn.closer
        try {
            val out = DataOutputStream(BufferedOutputStream(conn.output))
            val input = DataInputStream(BufferedInputStream(conn.input))

            // Bluetooth sockets have no read timeout, so a watchdog closes a handshake that hangs.
            val watchdog = Thread({
                try {
                    Thread.sleep(HANDSHAKE_TIMEOUT_MS)
                    closeQuietly(conn.closer)
                } catch (_: InterruptedException) {
                }
            }, "QuestLink-handshake").apply { isDaemon = true; start() }

            val reply = try {
                channel.writeJson(
                    out,
                    JSONObject()
                        .put("type", Protocol.T_HELLO)
                        .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                        .put("v", Protocol.VERSION)
                )
                // The Quest silently hangs up if our code doesn't match its code.
                try {
                    channel.readJson(input)
                } catch (e: EOFException) {
                    throw BadCodeException()
                } catch (e: GeneralSecurityException) {
                    throw BadCodeException()
                }
            } finally {
                watchdog.interrupt()
            }
            if (reply.optString("type") != Protocol.T_WELCOME) throw BadCodeException()

            backoffMs = 2_000L
            queue.removeIf { it === KICK }
            peerVersion = reply.optInt("v", 1)
            transport = conn.via
            set(State.CONNECTED, "Connected to ${reply.optString("name", "Quest")} over ${conn.via}")

            // From here on a reader thread handles everything the Quest sends (pongs, replies, …)
            // and this thread only writes.
            val dead = JSONObject() // sentinel for this session only
            val pongs = LinkedBlockingQueue<Unit>()
            val reader = Thread({
                try {
                    while (true) {
                        val m = channel.readJson(input)
                        if (m.optString("type") == Protocol.T_PONG) pongs.offer(Unit)
                        else inbound?.let { h ->
                            try { h(m) } catch (e: Exception) { Log.w(TAG, "Inbound handler failed", e) }
                        }
                    }
                } catch (e: Exception) {
                    Log.i(TAG, "Reader ended: $e")
                    closeQuietly(conn.closer)
                    queue.offerFirst(dead)
                }
            }, "QuestLink-reader").apply { isDaemon = true; start() }

            try {
                var lastOk = System.currentTimeMillis()
                while (true) {
                    val msg = queue.pollFirst(20, TimeUnit.SECONDS)
                    if (msg === KICK) throw IOException("Reconnecting")
                    if (msg === dead) throw IOException("Connection lost")
                    try {
                        // If the link has been quiet for a while (phone asleep, headset asleep), make sure
                        // it's still alive *before* sending, so a message isn't written into a dead socket.
                        if (msg == null || System.currentTimeMillis() - lastOk > 25_000) {
                            pongs.clear()
                            channel.writeJson(out, Protocol.ping())
                            if (pongs.poll(6, TimeUnit.SECONDS) == null) throw IOException("No answer from Quest")
                        }
                        if (msg != null) channel.writeJson(out, msg)
                        lastOk = System.currentTimeMillis()
                    } catch (e: Exception) {
                        if (msg != null) queue.offerFirst(msg) // retry after reconnecting
                        throw e
                    }
                }
            } finally {
                closeCurrent()
                reader.join(2_000)
                queue.removeIf { it === dead }
            }
        } finally {
            transport = ""
            closeCurrent()
        }
    }

    private fun findQuest(): InetSocketAddress? {
        Prefs.manualHost(app)?.let { manual ->
            val parts = manual.trim().split(":")
            val port = parts.getOrNull(1)?.toIntOrNull() ?: Protocol.PORT
            return InetSocketAddress(parts[0], port)
        }
        return discover(8_000)
    }

    @Suppress("DEPRECATION") // resolveService / host are fine on every Android version we support
    private fun discover(timeoutMs: Long): InetSocketAddress? {
        val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        val found = LinkedBlockingQueue<InetSocketAddress>()
        val resolving = AtomicBoolean(false)

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!resolving.compareAndSet(false, true)) return
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        resolving.set(false)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host
                        if (host != null) found.offer(InetSocketAddress(host, info.port))
                        else resolving.set(false)
                    }
                })
            }
        }

        try {
            nsd.discoverServices(Protocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD discovery failed", e)
            return null
        }
        try {
            return found.poll(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
        }
    }

    private fun set(newState: State, newDetail: String) {
        state = newState
        detail = newDetail
        listeners.forEach { it() }
    }

    private fun pause(ms: Long) {
        wake.clear()
        wake.poll(ms, TimeUnit.MILLISECONDS)
    }

    private fun pauseWithBackoff() {
        pause(backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
    }

    private fun closeCurrent() {
        val c = current ?: return
        current = null
        closeQuietly(c)
    }

    private fun closeQuietly(c: Closeable) {
        try { c.close() } catch (_: IOException) {}
    }
}

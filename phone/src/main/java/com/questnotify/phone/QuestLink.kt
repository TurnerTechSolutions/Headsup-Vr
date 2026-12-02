package com.turnertechsolutions.headsupvr.phone

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.turnertechsolutions.headsupvr.shared.Protocol
import com.turnertechsolutions.headsupvr.shared.SecureChannel
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps one encrypted TCP connection open to the Quest and pushes queued notifications over it.
 * Runs on its own background thread; finds the headset automatically via mDNS (NSD),
 * or uses the IP address typed in the app if you set one.
 */
object QuestLink {
    private const val TAG = "QuestLink"

    enum class State { NO_CODE, SEARCHING, CONNECTING, CONNECTED, BAD_CODE, OFFLINE }

    @Volatile var state = State.SEARCHING
        private set
    @Volatile var detail = ""
        private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val queue = LinkedBlockingDeque<JSONObject>(100)
    private val wake = LinkedBlockingQueue<Unit>()
    private val KICK = JSONObject() // sentinel: "drop the connection and start over"

    private lateinit var app: Context
    private var worker: Thread? = null
    @Volatile private var socket: Socket? = null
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

    /** Drop the current connection and retry right away (e.g. after the pairing code changed). */
    fun reconnect() {
        backoffMs = 2_000L
        queue.offerFirst(KICK)
        wake.offer(Unit)
        closeSocket()
    }

    // ---------------------------------------------------------------------------------------

    private class BadCodeException : Exception()

    private fun runLoop() {
        while (true) {
            try {
                val code = Prefs.pairingCode(app)
                if (code == null) {
                    set(State.NO_CODE, "Enter the pairing code shown in the Quest app.")
                    pause(5_000)
                    continue
                }
                set(State.SEARCHING, "Looking for your Quest on Wi-Fi…")
                val target = findQuest()
                if (target == null) {
                    set(
                        State.OFFLINE,
                        "Quest not found. Make sure the Quest Notify app has been opened on the " +
                            "headset and both devices are on the same Wi-Fi."
                    )
                    pauseWithBackoff()
                    continue
                }
                set(State.CONNECTING, "Connecting to ${target.address?.hostAddress ?: target.hostString}…")
                session(code, target)
            } catch (e: BadCodeException) {
                set(
                    State.BAD_CODE,
                    "The Quest rejected the pairing code. Re-enter the code shown in the headset."
                )
                pause(15_000)
            } catch (e: Exception) {
                Log.i(TAG, "Connection ended: $e")
                set(State.OFFLINE, "Disconnected (${e.message ?: e.javaClass.simpleName}). Retrying…")
                pauseWithBackoff()
            }
        }
    }

    private fun session(code: String, target: InetSocketAddress) {
        val channel = SecureChannel(code)
        val s = Socket()
        socket = s
        try {
            s.connect(target, 5_000)
            s.tcpNoDelay = true
            s.soTimeout = 10_000
            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            val input = DataInputStream(BufferedInputStream(s.getInputStream()))

            channel.writeJson(
                out,
                JSONObject()
                    .put("type", Protocol.T_HELLO)
                    .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                    .put("v", Protocol.VERSION)
            )
            // The Quest silently hangs up if our code doesn't match its code.
            val reply = try {
                channel.readJson(input)
            } catch (e: EOFException) {
                throw BadCodeException()
            } catch (e: GeneralSecurityException) {
                throw BadCodeException()
            }
            if (reply.optString("type") != Protocol.T_WELCOME) throw BadCodeException()

            backoffMs = 2_000L
            queue.removeIf { it === KICK }
            peerVersion = reply.optInt("v", 1)
            set(State.CONNECTED, "Connected to ${reply.optString("name", "Quest")}")

            // From here on a reader thread handles everything the Quest sends (pongs, replies, …)
            // and this thread only writes.
            s.soTimeout = 0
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
                    try { s.close() } catch (_: IOException) {}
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
                closeSocket()
                reader.join(2_000)
                queue.removeIf { it === dead }
            }
        } finally {
            closeSocket()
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

    private fun closeSocket() {
        val s = socket ?: return
        socket = null
        try { s.close() } catch (_: IOException) {}
    }
}

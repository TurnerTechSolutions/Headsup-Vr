package com.turnertechsolutions.headsupvr.quest

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.turnertechsolutions.headsupvr.shared.Protocol
import com.turnertechsolutions.headsupvr.shared.SecureChannel
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Runs in the background on the headset (as a foreground service, so Horizon OS keeps it alive):
 *  - listens for phones on TCP port 47820
 *  - advertises itself on Wi-Fi via mDNS so the phone can find it
 *  - also listens on Bluetooth (RFCOMM) for phones that aren't on the same Wi-Fi
 *  - decrypts incoming notifications into [FeedStore] and optionally pops them up
 */
class ReceiverService : Service() {

    @Volatile private var server: ServerSocket? = null
    @Volatile private var btServer: BluetoothServerSocket? = null
    @Volatile private var stopping = false
    private val clients = CopyOnWriteArrayList<Closeable>()
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Alerts.createChannels(this)
        goForeground()
        acquireWifiLock()
        if (ConfigStore.get(this).speak) Speaker.warmUp(this)
        Thread({ serve() }, "QN-server").start()
        Thread({ serveBluetooth() }, "QN-bt-server").start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService() call must be answered with startForeground().
        goForeground()
        if (intent?.action == ACTION_DROP_CLIENTS) dropClients()
        return START_STICKY
    }

    override fun onDestroy() {
        stopping = true
        unregisterNsd()
        try { server?.close() } catch (_: IOException) {}
        closeBtServer()
        dropClients()
        wifiLock?.let { if (it.isHeld) it.release() }
        Status.markListening(false)
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------

    private fun goForeground() {
        try {
            startForeground(
                Alerts.ID_SERVICE,
                Alerts.serviceNotification(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } catch (e: Exception) {
            // e.g. the system refused a start from the background; opening the app starts it again.
            Log.w(TAG, "Couldn't enter foreground", e)
            stopSelf()
        }
    }

    private fun serve() {
        val ss = ServerSocket()
        try {
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(Protocol.PORT))
            server = ss
            registerNsd(ss.localPort)
            Status.markListening(true)
            while (!ss.isClosed) {
                val socket = ss.accept()
                Thread({
                    val peer = socket.inetAddress?.hostAddress ?: "unknown"
                    try {
                        socket.tcpNoDelay = true
                        socket.keepAlive = true
                        socket.soTimeout = 10 * 60_000 // the phone pings every 20 s while it's awake
                        handleClient(socket, socket.getInputStream(), socket.getOutputStream(), peer, "")
                    } catch (e: IOException) {
                        Log.i(TAG, "Phone $peer: $e")
                        try { socket.close() } catch (_: IOException) {}
                    }
                }, "QN-client").start()
            }
        } catch (e: IOException) {
            if (!stopping) {
                Log.e(TAG, "Server stopped", e)
                Status.markListening(false, "Receiver error: ${e.message}. Try closing and reopening the app.")
            }
        } finally {
            try { ss.close() } catch (_: IOException) {}
        }
    }

    /**
     * Serves one phone, over TCP or Bluetooth. [socket] is closed when the phone goes away.
     * [via] is appended to the phone's name in the panel, e.g. " (Bluetooth)".
     */
    private fun handleClient(socket: Closeable, rawIn: InputStream, rawOut: OutputStream, peer: String, via: String) {
        var name = peer
        var accepted = false
        var peerLink: PhoneLink.Peer? = null
        try {
            val channel = SecureChannel(QuestPrefs.code(this))
            val input = DataInputStream(BufferedInputStream(rawIn))
            val out = DataOutputStream(BufferedOutputStream(rawOut))

            val hello = try {
                channel.readJson(input)
            } catch (e: GeneralSecurityException) {
                Status.showNote("A phone at $peer tried to connect with the wrong pairing code.")
                return
            }
            if (hello.optString("type") != Protocol.T_HELLO) return
            name = hello.optString("device", peer).ifBlank { peer } + via
            channel.writeJson(
                out,
                JSONObject().put("type", Protocol.T_WELCOME)
                    .put("name", "${Build.MANUFACTURER} ${Build.MODEL}")
                    .put("v", Protocol.VERSION)
            )
            val link = PhoneLink.Peer(name, hello.optInt("v", 1), channel, out)
            peerLink = link
            PhoneLink.add(link)
            clients.add(socket)
            accepted = true
            Status.phoneConnected(name)

            while (true) {
                val msg = channel.readJson(input)
                when (msg.optString("type")) {
                    Protocol.T_NOTIF -> {
                        val item = FeedStore.upsert(msg)
                        PhoneLink.own(item.key, link)
                        // "silent" = the thread changed because *you* replied; update without alerting.
                        if (!msg.optBoolean("silent")) Alerter.deliver(this, item)
                    }
                    Protocol.T_SUGGEST, Protocol.T_POLISHED, Protocol.T_REPLY_RESULT ->
                        PhoneLink.onPhoneMessage(this, msg)
                    Protocol.T_REMOVE -> {
                        val key = msg.optString("key")
                        FeedStore.remove(key)
                        Alerter.withdraw(this, key)
                    }
                    Protocol.T_PING -> channel.writeJson(out, Protocol.pong())
                }
            }
        } catch (e: Exception) {
            Log.i(TAG, "Phone $name disconnected: $e")
        } finally {
            try { socket.close() } catch (_: IOException) {}
            peerLink?.let { PhoneLink.remove(it) }
            if (accepted) {
                clients.remove(socket)
                Status.phoneDisconnected(name)
            }
        }
    }

    private fun dropClients() {
        for (s in clients) {
            try { s.close() } catch (_: IOException) {}
        }
    }

    // --- Bluetooth -------------------------------------------------------------------------

    private fun hasBtPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /**
     * Accepts phones over Bluetooth RFCOMM. The phone must be paired (bonded) with the headset in
     * Bluetooth settings first; the pairing code then encrypts the link exactly like over Wi-Fi.
     * Keeps retrying, so turning Bluetooth on or granting the permission later just works.
     */
    @SuppressLint("MissingPermission") // checked in hasBtPermission()
    private fun serveBluetooth() {
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        val uuid = UUID.fromString(Protocol.BT_UUID)
        while (!stopping) {
            if (!hasBtPermission() || !adapter.isEnabled) {
                Status.markBluetooth(false)
                sleepQuietly(5_000)
                continue
            }
            try {
                val ss = adapter.listenUsingRfcommWithServiceRecord(Protocol.BT_SERVICE_NAME, uuid)
                btServer = ss
                Status.markBluetooth(true)
                while (!stopping) {
                    val socket = ss.accept() // throws when Bluetooth is turned off or the server is closed
                    Thread({ handleBluetoothClient(socket) }, "QN-bt-client").start()
                }
            } catch (e: Exception) {
                if (!stopping) Log.i(TAG, "Bluetooth server restarting: $e")
            } finally {
                closeBtServer()
                Status.markBluetooth(false)
            }
            if (!stopping) sleepQuietly(3_000)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleBluetoothClient(socket: BluetoothSocket) {
        val peer = try { socket.remoteDevice?.name } catch (_: SecurityException) { null }
            ?: socket.remoteDevice?.address ?: "Bluetooth phone"
        try {
            handleClient(socket, socket.inputStream, socket.outputStream, peer, " (Bluetooth)")
        } catch (e: IOException) {
            Log.i(TAG, "Bluetooth phone $peer: $e")
            try { socket.close() } catch (_: IOException) {}
        }
    }

    private fun closeBtServer() {
        val ss = btServer ?: return
        btServer = null
        try { ss.close() } catch (_: IOException) {}
    }

    private fun sleepQuietly(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) {}
    }

    private fun registerNsd(port: Int) {
        try {
            val nsd = getSystemService(Context.NSD_SERVICE) as NsdManager
            val info = NsdServiceInfo().apply {
                serviceName = "HeadsUp Vr ${Build.MODEL}"
                serviceType = Protocol.SERVICE_TYPE
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Status.showNote(
                        "Auto-discovery isn't available (error $errorCode). " +
                            "Type this headset's IP address into the phone app instead."
                    )
                }
            }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdListener = listener
        } catch (e: Exception) {
            Log.w(TAG, "NSD registration failed", e)
        }
    }

    private fun unregisterNsd() {
        val listener = nsdListener ?: return
        nsdListener = null
        try {
            (getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(listener)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "QuestNotify").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't take Wi-Fi lock", e)
        }
    }

    companion object {
        private const val TAG = "ReceiverService"
        const val ACTION_DROP_CLIENTS = "com.turnertechsolutions.headsupvr.quest.DROP_CLIENTS"

        fun start(c: Context, action: String? = null) {
            c.startForegroundService(Intent(c, ReceiverService::class.java).setAction(action))
        }
    }
}

/** Starts the receiver when the headset boots, so you don't have to open the app first. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            ReceiverService.start(context)
        } catch (e: Exception) {
            Log.w("BootReceiver", "Couldn't start receiver at boot", e)
        }
    }
}

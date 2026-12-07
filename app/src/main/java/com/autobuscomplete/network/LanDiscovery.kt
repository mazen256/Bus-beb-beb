package com.autobuscomplete.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.autobuscomplete.model.DiscoveredRoom
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Dual Local Discovery Engine for Offline Wi-Fi & Android Mobile Hotspots:
 * 1. UDP Broadcast beacon/listener (port 45679) — reliable even on Android Mobile Hotspots.
 * 2. Android NSD (Network Service Discovery) `_autobus._tcp.` registration & discovery.
 * 3. Direct LAN/Hotspot IPv4 address detection for manual IP + Room Code fallback.
 */
class LanDiscovery(private val context: Context) {

    companion object {
        const val UDP_DISCOVERY_PORT = 45679
        const val NSD_SERVICE_TYPE = "_autobus._tcp."
        private const val BEACON_INTERVAL_MS = 1800L
        private const val ROOM_STALE_MS = 6500L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var broadcastJob: Job? = null
    private var listenJob: Job? = null
    private var udpSocket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val discoveredMap = ConcurrentHashMap<String, Pair<DiscoveredRoom, Long>>()

    fun getLocalIpAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val preferred = interfaces.filter { iface ->
                iface.isUp && !iface.isLoopback &&
                    (iface.name.startsWith("wlan") || iface.name.startsWith("ap") || iface.name.startsWith("swlan"))
            }
            val ordered = preferred + interfaces.filter { it.isUp && !it.isLoopback }
            for (iface in ordered) {
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
            "192.168.43.1"
        } catch (_: Exception) {
            "192.168.43.1"
        }
    }

    fun startHostBeacon(
        roomCodeProvider: () -> String,
        roomNameProvider: () -> String,
        hostNameProvider: () -> String,
        playerCountProvider: () -> Int,
        tcpPort: Int
    ) {
        stopHostBeacon()
        registerNsdService(roomNameProvider(), roomCodeProvider(), tcpPort)

        broadcastJob = scope.launch {
            val socket = DatagramSocket().apply { broadcast = true }
            try {
                while (isActive) {
                    val localIp = getLocalIpAddress()
                    val payload = JSONObject().apply {
                        put("app", "autobus_complete")
                        put("roomCode", roomCodeProvider())
                        put("roomName", roomNameProvider())
                        put("hostName", hostNameProvider())
                        put("hostIp", localIp)
                        put("port", tcpPort)
                        put("playerCount", playerCountProvider())
                    }.toString().toByteArray(Charsets.UTF_8)

                    val targets = listOf("255.255.255.255", computeSubnetBroadcast(localIp)).distinct()
                    for (ip in targets) {
                        runCatching {
                            val packet = DatagramPacket(
                                payload,
                                payload.size,
                                InetAddress.getByName(ip),
                                UDP_DISCOVERY_PORT
                            )
                            socket.send(packet)
                        }
                    }
                    delay(BEACON_INTERVAL_MS)
                }
            } finally {
                runCatching { socket.close() }
            }
        }
    }

    fun stopHostBeacon() {
        broadcastJob?.cancel()
        broadcastJob = null
        registrationListener?.let { listener ->
            runCatching { nsdManager?.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startClientDiscovery(onRoomsUpdated: (List<DiscoveredRoom>) -> Unit) {
        stopClientDiscovery()
        acquireMulticastLock()
        discoveredMap.clear()

        startNsdClientDiscovery(onRoomsUpdated)

        listenJob = scope.launch {
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                    soTimeout = 1500
                }
                udpSocket = sock
                val buffer = ByteArray(2048)

                while (isActive) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        sock.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
                        if (json.optString("app") != "autobus_complete") continue

                        val ip = packet.address.hostAddress ?: json.optString("hostIp")
                        val room = DiscoveredRoom(
                            roomCode = json.optString("roomCode"),
                            roomName = json.optString("roomName"),
                            hostName = json.optString("hostName"),
                            hostIp = ip,
                            port = json.optInt("port", LocalServer.DEFAULT_TCP_PORT),
                            playerCount = json.optInt("playerCount", 1)
                        )
                        discoveredMap[room.roomCode] = room to System.currentTimeMillis()
                    } catch (_: SocketTimeoutException) {
                        // Sweep stale rooms
                    }

                    val now = System.currentTimeMillis()
                    discoveredMap.entries.removeAll { now - it.value.second > ROOM_STALE_MS }
                    emitRooms(onRoomsUpdated)
                }
            } catch (_: Exception) {
                // Socket closed cleanly
            }
        }
    }

    fun stopClientDiscovery() {
        listenJob?.cancel()
        listenJob = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        discoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        releaseMulticastLock()
    }

    private fun emitRooms(onRoomsUpdated: (List<DiscoveredRoom>) -> Unit) {
        onRoomsUpdated(discoveredMap.values.map { it.first }.sortedBy { it.roomName })
    }

    private fun registerNsdService(roomName: String, roomCode: String, port: Int) {
        val manager = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Autobus-$roomCode-$roomName".take(40)
            serviceType = NSD_SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    @Suppress("DEPRECATION")
    private fun startNsdClientDiscovery(onRoomsUpdated: (List<DiscoveredRoom>) -> Unit) {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceName.startsWith("Autobus-")) return
                runCatching {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val hostIp = info.host?.hostAddress ?: return
                            val parts = info.serviceName.split("-", limit = 3)
                            val code = parts.getOrNull(1).orEmpty()
                            val name = parts.getOrNull(2).orEmpty().ifBlank { "غرفة أتوبيس" }
                            if (code.isNotBlank() && !discoveredMap.containsKey(code)) {
                                discoveredMap[code] = DiscoveredRoom(
                                    roomCode = code,
                                    roomName = name,
                                    hostName = "مضيف قريب",
                                    hostIp = hostIp,
                                    port = info.port,
                                    playerCount = 1
                                ) to System.currentTimeMillis()
                                emitRooms(onRoomsUpdated)
                            }
                        }
                    })
                }
            }
        }
        discoveryListener = listener
        runCatching { manager.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun computeSubnetBroadcast(ip: String): String {
        val parts = ip.split(".")
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.255" else "255.255.255.255"
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("autobus_complete_lock")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }
}

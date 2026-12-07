package com.autobuscomplete.network

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Lightweight TCP Socket client connecting to the Host's embedded LocalServer.
 */
class LocalClient(
    private val onMessage: (JSONObject) -> Unit,
    private val onDisconnected: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var connected = false

    fun connect(
        hostIp: String,
        port: Int = LocalServer.DEFAULT_TCP_PORT,
        onConnected: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        disconnect()
        scope.launch {
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(hostIp.trim(), port), 5000)
                sock.tcpNoDelay = true
                val r = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                val w = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                socket = sock
                writer = w
                connected = true
                onConnected()

                while (connected && !sock.isClosed) {
                    val line = r.readLine() ?: break
                    if (line.isBlank()) continue
                    val json = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    onMessage(json)
                }
                if (connected) {
                    connected = false
                    onDisconnected("انقطع الاتصال بغرفة المضيف")
                }
            } catch (_: Exception) {
                if (!connected) {
                    onFailed("تعذر الاتصال بـ $hostIp:$port — تأكد من الاتصال بنفس شبكة الواي فاي")
                } else {
                    connected = false
                    onDisconnected("انقطع الاتصال بالمضيف")
                }
            } finally {
                runCatching { socket?.close() }
                socket = null
                writer = null
            }
        }
    }

    fun send(jsonLine: String) {
        val w = writer ?: return
        scope.launch {
            try {
                synchronized(w) {
                    w.write(jsonLine)
                    w.newLine()
                    w.flush()
                }
            } catch (_: Exception) {
                connected = false
                onDisconnected("تعذر إرسال البيانات إلى المضيف")
            }
        }
    }

    fun disconnect() {
        connected = false
        runCatching { socket?.close() }
        socket = null
        writer = null
    }
}

package com.autobuscomplete.network

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Embedded TCP ServerSocket host for offline Wi-Fi / Mobile Hotspot multiplayer.
 * Supports dynamic unlimited concurrent clients (bounded only by the local Hotspot)
 * and handles abrupt disconnects gracefully without crashing the room.
 */
class LocalServer(
    private val port: Int = DEFAULT_TCP_PORT,
    private val onMessageReceived: (clientId: String, json: JSONObject) -> Unit,
    private val onClientDisconnected: (clientId: String) -> Unit
) {
    companion object {
        const val DEFAULT_TCP_PORT = 45678
    }

    private data class ClientSession(
        val id: String,
        val socket: Socket,
        val writer: BufferedWriter
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clients = ConcurrentHashMap<String, ClientSession>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var running = false

    fun start(): Int {
        stop()
        val ss = ServerSocket(port).apply {
            reuseAddress = true
        }
        serverSocket = ss
        running = true

        scope.launch {
            while (running && !ss.isClosed) {
                try {
                    val socket = ss.accept()
                    socket.tcpNoDelay = true
                    handleClientSocket(socket)
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }
        return ss.localPort
    }

    private fun handleClientSocket(socket: Socket) {
        val tempId = UUID.randomUUID().toString().take(8)
        scope.launch {
            var activeId = tempId
            try {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                val session = ClientSession(activeId, socket, writer)
                clients[activeId] = session

                while (running && !socket.isClosed) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val json = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    val declaredId = json.optString("playerId", "")
                    if (declaredId.isNotBlank() && declaredId != activeId) {
                        clients.remove(activeId)
                        activeId = declaredId
                        clients[activeId] = session.copy(id = activeId)
                    }
                    onMessageReceived(activeId, json)
                }
            } catch (_: Exception) {
                // Graceful client disconnect handling
            } finally {
                clients.remove(activeId)
                runCatching { socket.close() }
                onClientDisconnected(activeId)
            }
        }
    }

    fun sendTo(clientId: String, jsonLine: String) {
        val session = clients[clientId] ?: return
        scope.launch {
            try {
                synchronized(session.writer) {
                    session.writer.write(jsonLine)
                    session.writer.newLine()
                    session.writer.flush()
                }
            } catch (_: Exception) {
                clients.remove(clientId)
                runCatching { session.socket.close() }
                onClientDisconnected(clientId)
            }
        }
    }

    fun broadcast(jsonLine: String) {
        val snapshot = clients.values.toList()
        scope.launch {
            for (session in snapshot) {
                try {
                    synchronized(session.writer) {
                        session.writer.write(jsonLine)
                        session.writer.newLine()
                        session.writer.flush()
                    }
                } catch (_: Exception) {
                    clients.remove(session.id)
                    runCatching { session.socket.close() }
                    onClientDisconnected(session.id)
                }
            }
        }
    }

    fun stop() {
        running = false
        clients.values.forEach { runCatching { it.socket.close() } }
        clients.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}

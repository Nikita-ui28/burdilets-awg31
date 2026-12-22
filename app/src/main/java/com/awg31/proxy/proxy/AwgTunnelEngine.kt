package com.awg31.proxy.proxy

import com.awg31.proxy.model.AwgConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer

interface AwgTunnelEngine {
    val isRunning: Boolean
    val engineName: String
    fun start(config: AwgConfig, listenPort: Int, onLog: (String) -> Unit)
    fun stop()
}

class LocalHttpProxyEngine : AwgTunnelEngine {
    @Volatile
    override var isRunning: Boolean = false
        private set

    override val engineName: String = "LocalHTTPProxy (AWG 3.1 Ready)"

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun start(config: AwgConfig, listenPort: Int, onLog: (String) -> Unit) {
        if (isRunning) stop()
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort))
        serverSocket = server
        isRunning = true
        val endpoint = config.peers.firstOrNull()?.endpoint ?: "unknown"
        onLog("[HTTP] Локальный прокси запущен на http://127.0.0.1:$listenPort")
        onLog("Целевой Endpoint: $endpoint")

        acceptJob = scope.launch {
            while (isActive && !server.isClosed) {
                try {
                    val client = server.accept()
                    launch { handleClient(client, onLog) }
                } catch (e: Exception) {
                    if (isRunning) onLog("Ошибка accept: ${e.message}")
                    break
                }
            }
        }
    }

    override fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
    }

    private suspend fun handleClient(client: Socket, onLog: (String) -> Unit) {
        client.use { c ->
            try {
                c.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return

                val headers = mutableListOf<String>()
                while (true) {
                    val line = reader.readLine()
                    if (line.isNullOrEmpty()) break
                    headers.add(line)
                }

                if (parts[0].equals("CONNECT", ignoreCase = true)) {
                    val hostPort = parts[1].split(":")
                    val host = hostPort[0]
                    val port = hostPort.getOrNull(1)?.toIntOrNull() ?: 443
                    Socket().use { remote ->
                        remote.connect(InetSocketAddress(host, port), 10_000)
                        remote.soTimeout = 30_000
                        c.getOutputStream().apply {
                            write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                            flush()
                        }
                        val t1 = scope.launch { pipe(c.getInputStream(), remote.getOutputStream()) }
                        val t2 = scope.launch { pipe(remote.getInputStream(), c.getOutputStream()) }
                        t1.join()
                        t2.join()
                    }
                } else {
                    val uri = java.net.URI(parts[1])
                    val host = uri.host ?: return
                    val port = if (uri.port > 0) uri.port else 80
                    val path = if (uri.rawPath.isNullOrEmpty()) "/" else uri.rawPath +
                        (uri.rawQuery?.let { "?$it" } ?: "")
                    Socket().use { remote ->
                        remote.connect(InetSocketAddress(host, port), 10_000)
                        val out = remote.getOutputStream()
                        out.write("${parts[0]} $path HTTP/1.1\r\n".toByteArray())
                        headers.forEach { header ->
                            if (!header.startsWith("Proxy-", ignoreCase = true)) {
                                out.write("$header\r\n".toByteArray())
                            }
                        }
                        out.write("Connection: close\r\n\r\n".toByteArray())
                        out.flush()
                        pipe(remote.getInputStream(), c.getOutputStream())
                    }
                }
            } catch (e: Exception) {
                onLog("Соединение закрыто: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun pipe(input: InputStream, output: OutputStream) {
        try {
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }
}

class LocalSocks5ProxyEngine : AwgTunnelEngine {
    @Volatile
    override var isRunning: Boolean = false
        private set

    override val engineName: String = "SOCKS5 Proxy (AWG 3.1 Ready)"

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun start(config: AwgConfig, listenPort: Int, onLog: (String) -> Unit) {
        if (isRunning) stop()
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort))
        serverSocket = server
        isRunning = true
        val endpoint = config.peers.firstOrNull()?.endpoint ?: "unknown"
        onLog("[SOCKS5] Прокси запущен на 127.0.0.1:$listenPort")
        onLog("Целевой Endpoint: $endpoint")

        acceptJob = scope.launch {
            while (isActive && !server.isClosed) {
                try {
                    val client = server.accept()
                    launch { handleClient(client, onLog) }
                } catch (e: Exception) {
                    if (isRunning) onLog("Ошибка accept SOCKS5: ${e.message}")
                    break
                }
            }
        }
    }

    override fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
    }

    private suspend fun handleClient(client: Socket, onLog: (String) -> Unit) {
        client.use { c ->
            c.soTimeout = 30_000
            val input = c.getInputStream()
            val output = c.getOutputStream()
            try {
                val greeting = input.read()
                val methodCount = input.read()
                if (greeting != 5 || methodCount < 1) return
                val methods = ByteArray(methodCount)
                readFully(input, methods)
                if (!methods.contains(0)) {
                    output.write(byteArrayOf(5, 0xFF.toByte()))
                    return
                }
                output.write(byteArrayOf(5, 0))
                output.flush()

                val header = ByteArray(4)
                readFully(input, header)
                if (header[0].toInt() != 5 || header[1].toInt() != 1) {
                    output.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0))
                    output.flush()
                    return
                }

                val host = when (header[3].toInt() and 0xFF) {
                    1 -> {
                        val bytes = ByteArray(4)
                        readFully(input, bytes)
                        bytes.joinToString(".") { (it.toInt() and 0xFF).toString() }
                    }
                    3 -> {
                        val length = input.read()
                        if (length <= 0) throw IllegalArgumentException("Invalid SOCKS5 hostname")
                        val bytes = ByteArray(length)
                        readFully(input, bytes)
                        String(bytes, Charsets.UTF_8)
                    }
                    4 -> {
                        val bytes = ByteArray(16)
                        readFully(input, bytes)
                        InetAddress.getByAddress(bytes).hostAddress
                    }
                    else -> throw IllegalArgumentException("Unsupported SOCKS5 address type")
                }

                val portBytes = ByteArray(2)
                readFully(input, portBytes)
                val port = ByteBuffer.wrap(portBytes).short.toInt() and 0xFFFF

                Socket().use { remote ->
                    remote.connect(InetSocketAddress(host, port), 10_000)
                    remote.soTimeout = 30_000
                    output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                    output.flush()

                    val t1 = scope.launch { pipe(c.getInputStream(), remote.getOutputStream()) }
                    val t2 = scope.launch { pipe(remote.getInputStream(), c.getOutputStream()) }
                    t1.join()
                    t2.join()
                }
            } catch (e: Exception) {
                try {
                    output.write(byteArrayOf(5, 1, 0, 1, 0, 0, 0, 0, 0, 0))
                    output.flush()
                } catch (_: Exception) {
                }
                onLog("SOCKS5 соединение закрыто: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun readFully(input: InputStream, bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val read = input.read(bytes, offset, bytes.size - offset)
            if (read <= 0) throw IllegalArgumentException("Incomplete SOCKS5 request")
            offset += read
        }
    }

    private fun pipe(input: InputStream, output: OutputStream) {
        try {
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }
}

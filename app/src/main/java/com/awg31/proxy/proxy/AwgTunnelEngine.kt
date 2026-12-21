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

/**
 * Интерфейс движка туннеля AWG 3.1.
 * По умолчанию используется локальный HTTP CONNECT прокси ([LocalHttpProxyEngine]),
 * который также служит точкой подключения нативного AAR из amneziawg-go / gomobile.
 */
interface AwgTunnelEngine {
    val isRunning: Boolean
    val engineName: String
    fun start(config: AwgConfig, listenPort: Int, onLog: (String) -> Unit)
    fun stop()
}

/**
 * Локальный HTTP/HTTPS (CONNECT) прокси на 127.0.0.1:<port>.
 * ВНИМАНИЕ: для полноценного шифрованного AWG 3.1 туннеля в userspace
 * подключите скомпилированный AAR (amneziawg-go с поддержкой netstack + AWG 3.1)
 * в `app/libs/` и замените создание Socket() на вызов DialContext() из AAR.
 */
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

        val bindAddress = InetAddress.getByName("127.0.0.1")
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(bindAddress, listenPort))
        serverSocket = server
        isRunning = true

        val proto = config.detectProtocolVersion()
        val endpoint = config.peers.firstOrNull()?.endpoint ?: "unknown"
        onLog("[$proto] Локальный прокси запущен на http://127.0.0.1:$listenPort")
        onLog("Целевой Endpoint: $endpoint")

        acceptJob = scope.launch {
            while (isActive && !server.isClosed) {
                try {
                    val client = server.accept()
                    launch { handleClient(client, onLog) }
                } catch (e: Exception) {
                    if (isRunning) {
                        onLog("Ошибка accept: ${e.message}")
                    }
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

                val method = parts[0]
                val target = parts[1]

                // Читаем оставшиеся заголовки
                val headers = mutableListOf<String>()
                var line: String?
                while (true) {
                    line = reader.readLine()
                    if (line.isNullOrEmpty()) break
                    headers.add(line)
                }

                if (method.equals("CONNECT", ignoreCase = true)) {
                    val hostPort = target.split(":")
                    val host = hostPort[0]
                    val port = hostPort.getOrNull(1)?.toIntOrNull() ?: 443

                    Socket().use { remote ->
                        remote.connect(InetSocketAddress(host, port), 10_000)
                        remote.soTimeout = 30_000

                        val out = c.getOutputStream()
                        out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                        out.flush()

                        val t1 = scope.launch { pipe(c.getInputStream(), remote.getOutputStream()) }
                        val t2 = scope.launch { pipe(remote.getInputStream(), c.getOutputStream()) }
                        t1.join()
                        t2.join()
                    }
                } else {
                    val url = java.net.URI(target)
                    val host = url.host ?: return
                    val port = if (url.port > 0) url.port else 80
                    val path = if (url.rawPath.isNullOrEmpty()) "/" else url.rawPath +
                        (url.rawQuery?.let { "?$it" } ?: "")

                    Socket().use { remote ->
                        remote.connect(InetSocketAddress(host, port), 10_000)
                        val rOut = remote.getOutputStream()
                        rOut.write("$method $path HTTP/1.1\r\n".toByteArray())
                        headers.forEach { h ->
                            if (!h.startsWith("Proxy-", ignoreCase = true)) {
                                rOut.write("$h\r\n".toByteArray())
                            }
                        }
                        rOut.write("Connection: close\r\n\r\n".toByteArray())
                        rOut.flush()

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

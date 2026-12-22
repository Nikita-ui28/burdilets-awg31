package com.awg31.proxy.checker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

data class CheckItem(
    val name: String,
    val url: String,
    val ok: Boolean,
    val statusCode: Int?,
    val latencyMs: Long,
    val error: String? = null
)

data class YouTubeCheckResult(
    val proxyPort: Int,
    val items: List<CheckItem>
) {
    val allOk: Boolean get() = items.all { it.ok }
    val anyOk: Boolean get() = items.any { it.ok }

    fun toReport(): String = buildString {
        appendLine("Проверка YouTube через 127.0.0.1:$proxyPort:")
        items.forEach { item ->
            val icon = if (item.ok) "OK" else "FAIL"
            val code = item.statusCode?.toString() ?: "—"
            val detail = item.error?.let { " | $it" } ?: ""
            appendLine("[$icon] ${item.name} -> HTTP $code (${item.latencyMs} мс)$detail")
        }
        appendLine(
            when {
                allOk -> "Итог: YouTube полностью доступен."
                anyOk -> "Итог: Частичная доступность YouTube."
                else -> "Итог: YouTube недоступен через прокси."
            }
        )
    }.trim()
}

object YouTubeChecker {
    enum class ProxyType {
        HTTP,
        SOCKS5
    }

    private val targets = listOf(
        "YouTube 204" to "https://www.youtube.com/generate_204",
        "YouTube Web" to "https://www.youtube.com/",
        "YouTube Img CDN" to "https://i.ytimg.com/generate_204"
    )

    suspend fun checkThroughProxy(
        proxyPort: Int,
        proxyType: ProxyType = ProxyType.HTTP,
        timeoutMs: Int = 8_000
    ): YouTubeCheckResult =
        withContext(Dispatchers.IO) {
            val javaProxyType = if (proxyType == ProxyType.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
            val proxy = Proxy(javaProxyType, InetSocketAddress("127.0.0.1", proxyPort))
            val items = targets.map { (name, urlStr) ->
                val start = System.currentTimeMillis()
                try {
                    val conn = (URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14) AWG31Proxy/1.0")
                    }
                    val code = conn.responseCode
                    val latency = System.currentTimeMillis() - start
                    conn.disconnect()
                    val ok = code in 200..399
                    CheckItem(name, urlStr, ok, code, latency)
                } catch (e: Exception) {
                    val latency = System.currentTimeMillis() - start
                    CheckItem(name, urlStr, false, null, latency, e.message ?: e.javaClass.simpleName)
                }
            }
            YouTubeCheckResult(proxyPort, items)
        }
}

package com.rift.android.vpn

import android.os.SystemClock
import com.rift.android.data.AppRepository
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder

/**
 * Local loopback HTTP client for sing-box Clash API and warm unified-delay probing.
 */
internal class ClashApiClient {
    @Volatile var apiPort: Int = 0
    @Volatile var mixedPort: Int = 0
    @Volatile var apiSecret: String = ""
    @Volatile var proxyUser: String = ""
    @Volatile var proxyPass: String = ""

    fun configure(apiPort: Int, mixedPort: Int, apiSecret: String, proxyUser: String = "", proxyPass: String = "") {
        this.apiPort = apiPort
        this.mixedPort = mixedPort
        this.apiSecret = apiSecret
        this.proxyUser = proxyUser
        this.proxyPass = proxyPass
    }

    fun get(path: String, readTimeoutMs: Int = 3000): String? = runCatching {
        val port = apiPort
        if (port <= 0) return null
        val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer $apiSecret")
        }
        try {
            val ok = conn.responseCode in 200..299
            if (ok) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun put(path: String, jsonBody: String) = runCatching {
        val port = apiPort
        if (port <= 0) return@runCatching
        val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 1500
            readTimeout = 2000
            setRequestProperty("Authorization", "Bearer $apiSecret")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(jsonBody.toByteArray()) }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    fun measureProxyDelay(nodeTag: String): Int {
        if (apiPort <= 0 || apiSecret.isEmpty()) return 0
        val encodedTag = URLEncoder.encode(nodeTag, "UTF-8")
        val encodedUrl = URLEncoder.encode(AppRepository.PING_TEST_URL, "UTF-8")
        val timeout = AppRepository.PING_TIMEOUT_MS
        val raw = get("/proxies/$encodedTag/delay?url=$encodedUrl&timeout=$timeout", readTimeoutMs = timeout + 500)
            ?: return 0
        return runCatching { JSONObject(raw).optInt("delay", 0) }.getOrDefault(0)
    }

    /**
     * Unified-delay HTTP 204 test over local mixed proxy (127.0.0.1:mixedPort):
     * 1) Warmup request establishes proxy TCP + TLS + upstream keep-alive.
     * 2) Timed 2nd request on the same warm socket measures pure 1-RTT tunnel latency.
     */
    fun measureActiveUnifiedDelay(): Int {
        val port = mixedPort
        if (port <= 0) return 0
        val timeout = AppRepository.PING_TIMEOUT_MS
        val host = AppRepository.PING_TEST_HOST
        val url = AppRepository.PING_TEST_URL
        return runCatching {
            Socket().use { sock ->
                sock.soTimeout = timeout
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress("127.0.0.1", port), 1500)
                val out = sock.getOutputStream()
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))

                val authHeader = if (proxyUser.isNotEmpty() && proxyPass.isNotEmpty()) {
                    val b64 = android.util.Base64.encodeToString(
                        "$proxyUser:$proxyPass".toByteArray(Charsets.UTF_8),
                        android.util.Base64.NO_WRAP
                    )
                    "Proxy-Authorization: Basic $b64\r\n"
                } else ""

                val warmReq = "GET $url HTTP/1.1\r\nHost: $host\r\n${authHeader}Connection: keep-alive\r\n\r\n"
                out.write(warmReq.toByteArray(Charsets.US_ASCII))
                out.flush()
                val warmStatus = reader.readLine() ?: return@runCatching 0
                if (!warmStatus.startsWith("HTTP/1.")) return@runCatching 0
                while (true) {
                    val line = reader.readLine() ?: return@runCatching 0
                    if (line.isEmpty()) break
                }

                val timedReq = "GET $url HTTP/1.1\r\nHost: $host\r\n${authHeader}Connection: close\r\n\r\n"
                val start = SystemClock.elapsedRealtime()
                out.write(timedReq.toByteArray(Charsets.US_ASCII))
                out.flush()
                val status = reader.readLine() ?: return@runCatching 0
                val elapsed = (SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
                if (status.contains(" 204") || status.contains(" 200")) elapsed else 0
            }
        }.getOrDefault(0)
    }
}

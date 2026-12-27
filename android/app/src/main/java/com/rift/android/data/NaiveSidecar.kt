package com.rift.android.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Manages local klzgrad/naiveproxy (libnaive.so) sidecar tunnels for NaiveProxy profiles on Android.
 * Each naive profile gets a dedicated local SOCKS5 listener on 127.0.0.1:<port> that sing-box connects to.
 */
class NaiveSidecar(private val prefix: String) {
    private val lock = Any()
    private val processes = mutableListOf<Process>()
    private val configFiles = mutableListOf<File>()

    private companion object {
        val SAFE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
        val SAFE_HOST_REGEX = Regex("^[a-zA-Z0-9._:\\[\\]-]{1,253}$")
    }

    fun startForProfiles(
        context: Context,
        profiles: List<Profile>,
        onLog: ((String) -> Unit)? = null
    ): Map<String, Int> {
        stopAll()
        val naiveBin = File(context.applicationInfo.nativeLibraryDir, "libnaive.so")
        if (!naiveBin.exists()) return emptyMap()

        val result = linkedMapOf<String, Int>()
        val startedProcs = mutableListOf<Process>()
        val startedFiles = mutableListOf<File>()

        for (p in profiles) {
            val ob = runCatching { JSONObject(p.outboundJson) }.getOrNull() ?: continue
            if (!ob.optString("type").equals("naive", ignoreCase = true)) continue

            val safeId = p.id.replace(Regex("[^a-zA-Z0-9_-]"), "").take(64)
            if (safeId.isEmpty() || !SAFE_ID_REGEX.matches(safeId)) continue

            val server = ob.optString("server").trim()
            val port = ob.optInt("server_port", 443).coerceIn(1, 65535)
            if (server.isEmpty() || !SAFE_HOST_REGEX.matches(server) || server.startsWith("-")) continue

            val localPort = runCatching { ServerSocket(0).use { it.localPort } }.getOrNull() ?: continue
            val user = ob.optString("username")
            val pass = ob.optString("password")
            val quic = ob.optBoolean("quic", false)
            val scheme = if (quic) "quic" else "https"

            val rawSni = ob.optJSONObject("tls")?.optString("server_name")?.trim().orEmpty()
            val sni = if (rawSni.isNotEmpty() && SAFE_HOST_REGEX.matches(rawSni) && !rawSni.startsWith("-")) rawSni else ""
            val targetHost = if (sni.isNotEmpty() && !sni.equals(server, ignoreCase = true)) sni else server
            val hostBracketed = if (targetHost.contains(":") && !targetHost.startsWith("[")) "[$targetHost]" else targetHost

            val authPart = if (user.isNotEmpty() || pass.isNotEmpty()) {
                val u = URLEncoder.encode(user, "UTF-8").replace("+", "%20")
                val pw = URLEncoder.encode(pass, "UTF-8").replace("+", "%20")
                "$u:$pw@"
            } else {
                ""
            }
            val proxyUrl = "$scheme://$authPart$hostBracketed:$port"

            val cfg = JSONObject()
                .put("listen", "socks://127.0.0.1:$localPort")
                .put("proxy", proxyUrl)
                .put("padding", true)

            if (sni.isNotEmpty() && !sni.equals(server, ignoreCase = true)) {
                cfg.put("host-resolver-rules", "MAP $sni $server")
            }

            val extraHeaders = ob.optJSONObject("extra_headers")
            if (extraHeaders != null && extraHeaders.length() > 0) {
                val sb = StringBuilder()
                val keys = extraHeaders.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = extraHeaders.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append("\r\n")
                        sb.append(k).append(": ").append(v)
                    }
                }
                if (sb.isNotEmpty()) cfg.put("extra-headers", sb.toString())
            }

            val cfgFile = File(context.filesDir, "naive-$prefix-$safeId.json")
            runCatching { cfgFile.writeText(cfg.toString()) }.onFailure { continue }

            val pb = ProcessBuilder(naiveBin.absolutePath, cfgFile.absolutePath)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            val proc = runCatching { pb.start() }.getOrNull()
            if (proc == null) {
                runCatching { cfgFile.delete() }
                continue
            }

            Thread({
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> onLog?.invoke("[naive] $line") }
                    }
                }
            }, "rp-naive-$prefix-${p.id.take(6)}").apply {
                isDaemon = true
                start()
            }

            var ready = false
            for (i in 0 until 50) {
                if (!proc.isAlive) break
                val connected = runCatching {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", localPort), 100)
                        true
                    }
                }.getOrDefault(false)
                if (connected) {
                    ready = true
                    break
                }
                runCatching { Thread.sleep(50) }
            }

            if (ready) {
                startedProcs.add(proc)
                startedFiles.add(cfgFile)
                result[p.id] = localPort
            } else {
                runCatching { proc.destroyForcibly() }
                runCatching { cfgFile.delete() }
            }
        }

        synchronized(lock) {
            processes.addAll(startedProcs)
            configFiles.addAll(startedFiles)
        }
        return result
    }

    fun stopAll() {
        val procs: List<Process>
        val files: List<File>
        synchronized(lock) {
            procs = processes.toList()
            files = configFiles.toList()
            processes.clear()
            configFiles.clear()
        }
        for (proc in procs) {
            runCatching {
                proc.destroy()
                if (!proc.waitFor(300, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
        for (f in files) {
            runCatching { f.delete() }
        }
    }
}

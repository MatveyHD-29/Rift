package com.rift.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL

/**
 * Bounded on-disk GeoIP cache with SSRF / private-address filtering.
 */
internal class GeoIpStore(private val filesDir: File) {
    private val geoLock = Any()
    private val geoSem = Semaphore(3)
    private val geoFile = File(filesDir, "geoip-cache.json")
    private val homeGeoKey = "__home__"

    private val _geo = MutableStateFlow(loadGeo())
    val geo: StateFlow<Map<String, AppRepository.GeoInfo>> = _geo.asStateFlow()
    val homeGeo: AppRepository.GeoInfo? get() = _geo.value[homeGeoKey]
    @Volatile private var homeGeoFetchedAtMs: Long = 0L
    private val hostCheckedAtMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    suspend fun ensureHomeGeo() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (_geo.value.containsKey(homeGeoKey) && now - homeGeoFetchedAtMs < 5 * 60 * 1000L) return@withContext
        geoSem.withPermit {
            val t = System.currentTimeMillis()
            if (_geo.value.containsKey(homeGeoKey) && t - homeGeoFetchedAtMs < 5 * 60 * 1000L) return@withPermit
            val info = fetchGeoIpWhoIs("") ?: fetchGeoJs("") ?: return@withPermit
            synchronized(geoLock) {
                _geo.value = _geo.value + (homeGeoKey to info)
                homeGeoFetchedAtMs = System.currentTimeMillis()
            }
        }
    }

    suspend fun ensureGeo(host: String) = withContext(Dispatchers.IO) {
        val clean = host.trim().trim('[', ']')
        if (clean.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val cached = _geo.value[clean]
        val lastCheck = hostCheckedAtMs[clean] ?: 0L
        if (cached != null && cached.ip.isNotEmpty() && now - lastCheck < 5 * 60 * 1000L) return@withContext
        val addr = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return@withContext
        if (!isPublicGlobalAddress(addr)) return@withContext
        val ip = addr.hostAddress ?: return@withContext
        hostCheckedAtMs[clean] = now
        if (cached != null && cached.ip == ip) return@withContext
        geoSem.withPermit {
            val curCached = _geo.value[clean]
            if (curCached != null && curCached.ip == ip) return@withPermit
            val fetched = fetchGeoIpWhoIs(ip) ?: fetchGeoJs(ip) ?: return@withPermit
            val info = fetched.copy(ip = ip)
            val next = synchronized(geoLock) {
                val cur = _geo.value
                val base = if (cur.size >= 512) {
                    val home = cur[homeGeoKey]
                    val kept = cur.entries.filter { it.key != homeGeoKey }.takeLast(255)
                        .associate { it.key to it.value }
                    if (home != null) kept + (homeGeoKey to home) else kept
                } else cur
                (base + (clean to info)).also { _geo.value = it }
            }
            saveGeo(next)
        }
    }

    private fun fetchGeoIpWhoIs(ip: String): AppRepository.GeoInfo? = runCatching {
        val url = if (ip.isBlank()) "https://ipwho.is/?lang=ru" else "https://ipwho.is/$ip?lang=ru"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 3500; readTimeout = 3500
        }
        val body = try {
            if (conn.responseCode != 200) return null
            readLimitedUtf8(conn.inputStream, 16 * 1024)
        } finally {
            conn.disconnect()
        }
        val o = JSONObject(body)
        if (!o.optBoolean("success", false)) return null
        AppRepository.GeoInfo(
            country = o.optString("country"),
            countryCode = o.optString("country_code").uppercase(),
            city = o.optString("city"),
            lat = o.optDouble("latitude", 0.0),
            lon = o.optDouble("longitude", 0.0)
        )
    }.getOrNull()

    private fun fetchGeoJs(ip: String): AppRepository.GeoInfo? = runCatching {
        val url = if (ip.isBlank()) "https://get.geojs.io/v1/ip/geo.json" else "https://get.geojs.io/v1/ip/geo/$ip.json"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 3500; readTimeout = 3500
        }
        val body = try {
            if (conn.responseCode != 200) return null
            readLimitedUtf8(conn.inputStream, 16 * 1024)
        } finally {
            conn.disconnect()
        }
        val o = JSONObject(body)
        val code = o.optString("country_code").uppercase()
        if (code.isEmpty()) return null
        AppRepository.GeoInfo(
            country = o.optString("country"),
            countryCode = code,
            city = o.optString("city"),
            lat = o.optString("latitude").toDoubleOrNull() ?: 0.0,
            lon = o.optString("longitude").toDoubleOrNull() ?: 0.0
        )
    }.getOrNull()

    private fun loadGeo(): Map<String, AppRepository.GeoInfo> {
        if (!geoFile.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(geoFile.readText())
            val map = mutableMapOf<String, AppRepository.GeoInfo>()
            val it = root.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (k == homeGeoKey) continue
                val o = root.getJSONObject(k)
                map[k] = AppRepository.GeoInfo(o.optString("c"), o.optString("cc"), o.optString("city"), o.optDouble("lat"), o.optDouble("lon"), o.optString("ip", ""))
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun saveGeo(map: Map<String, AppRepository.GeoInfo>) = runCatching {
        val root = JSONObject()
        for ((k, v) in map) {
            if (k == homeGeoKey) continue
            root.put(k, JSONObject().put("c", v.country).put("cc", v.countryCode).put("city", v.city).put("lat", v.lat).put("lon", v.lon).put("ip", v.ip))
        }
        val tmp = File(filesDir, "geoip-cache.json.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(geoFile)) {
            tmp.copyTo(geoFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        fun isPublicGlobalAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isSiteLocalAddress ||
                addr.isLinkLocalAddress || addr.isMulticastAddress
            ) return false
            if (addr is Inet4Address) {
                val b = addr.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                val b2 = b[2].toInt() and 0xFF
                if (b0 == 100 && b1 in 64..127) return false // CGNAT 100.64.0.0/10
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return false // Benchmark/FakeIP 198.18.0.0/15
                if (b0 == 192 && b1 == 0 && b2 == 2) return false
                if (b0 == 198 && b1 == 51 && b2 == 100) return false
                if (b0 == 203 && b1 == 0 && b2 == 113) return false
                if (b0 == 255 && b1 == 255 && b2 == 255 && (b[3].toInt() and 0xFF) == 255) return false
            }
            return true
        }

        fun readLimitedUtf8(stream: InputStream, maxBytes: Int): String {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            stream.use { s ->
                while (true) {
                    val n = s.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) error("Ответ сервера превышает допустимый размер")
                    out.write(buf, 0, n)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}

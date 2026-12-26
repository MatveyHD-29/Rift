package com.rift.android.data

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.rift.android.vpn.ClashApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class AppRepository(private val context: Context) {

    companion object {
        const val PING_TEST_HOST = "cp.cloudflare.com"
        const val PING_TEST_PATH = "/generate_204"
        const val PING_TEST_URL = "http://$PING_TEST_HOST$PING_TEST_PATH"
        const val PING_TIMEOUT_MS = 5000
        @Volatile private var instance: AppRepository? = null
        fun getInstance(context: Context): AppRepository {
            return instance ?: synchronized(this) {
                instance ?: AppRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val stateLock = Any()
    private val saveExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "rp-state-io").apply { isDaemon = true }
    }
    private val pingSem = Semaphore(4)
    private val stateGen = AtomicLong(0L)
    private val probeLock = Any()
    private val probeScheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "rp-probe-idle").apply { isDaemon = true }
    }
    private var probeProcess: Process? = null
    private var probeClash: ClashApiClient? = null
    private var probeGen: Long = -1L
    private var probeIdleFuture: ScheduledFuture<*>? = null
    private val probeNaiveSidecar = NaiveSidecar("probe")
    private val stateFile = File(context.filesDir, "state.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _pings = MutableStateFlow<Map<String, String>>(emptyMap())
    val pings: StateFlow<Map<String, String>> = _pings.asStateFlow()

    data class GeoInfo(val country: String, val countryCode: String, val city: String, val lat: Double, val lon: Double, val ip: String = "")
    private val geoStore = GeoIpStore(context.filesDir)
    val geo: StateFlow<Map<String, GeoInfo>> get() = geoStore.geo
    val homeGeo: GeoInfo? get() = geoStore.homeGeo

    suspend fun ensureHomeGeo() = geoStore.ensureHomeGeo()
    suspend fun ensureGeo(host: String) = geoStore.ensureGeo(host)

    private fun validateRemoteUrl(urlStr: String): URL {
        val parsed = runCatching { URL(urlStr.trim()) }.getOrNull()
            ?: error("Нужна корректная ссылка HTTP/HTTPS")
        val scheme = parsed.protocol.lowercase()
        require(scheme == "https" || scheme == "http") { "Нужна корректная ссылка HTTP/HTTPS" }
        require(parsed.userInfo.isNullOrEmpty()) { "Некорректная ссылка" }
        val host = parsed.host.trim().trim('[', ']').lowercase()
        require(host.isNotEmpty() && host != "localhost" && !host.endsWith(".localhost")) {
            "Доступ к локальным и внутренним адресам запрещён"
        }
        val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            ?: error("Не удалось разрешить адрес источника")
        require(addrs.isNotEmpty() && addrs.all { GeoIpStore.isPublicGlobalAddress(it) }) {
            "Доступ к локальным и внутренним адресам запрещён"
        }
        return parsed
    }

    fun update(transform: (AppState) -> AppState) {
        val next = synchronized(stateLock) {
            val updated = transform(_state.value)
            _state.value = updated
            stateGen.incrementAndGet()
            updated
        }
        saveExecutor.execute {
            runCatching { save(next) }
        }
    }

    fun addProfilesFromText(text: String): Pair<Int, Int> {
        val (parsed, rejected) = ProfileParser.parseMany(text)
        if (parsed.isEmpty()) error("Поддерживаемые ссылки серверов не найдены")
        update { s ->
            val merged = s.profiles + parsed
            s.copy(
                profiles = merged,
                activeProfileId = s.activeProfileId.ifEmpty { merged.first().id }
            )
        }
        return parsed.size to rejected
    }

    fun renameProfile(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) error("Укажите название сервера")
        update { s ->
            s.copy(profiles = s.profiles.map { p ->
                if (p.id != id) p else {
                    val orig = p.originalName.ifEmpty { p.name }
                    p.copy(name = clean, originalName = orig, customName = clean != orig)
                }
            })
        }
    }

    fun resetProfileName(id: String) {
        update { s ->
            s.copy(profiles = s.profiles.map { p ->
                if (p.id != id || p.originalName.isEmpty()) p
                else p.copy(name = p.originalName, customName = false)
            })
        }
    }

    fun removeProfile(id: String) {
        update { s ->
            val next = s.profiles.filterNot { it.id == id }
            val nextActive = if (s.activeProfileId == id) next.firstOrNull()?.id ?: "" else s.activeProfileId
            s.copy(profiles = next, activeProfileId = nextActive)
        }
    }

    fun renameSubscription(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) error("Укажите название подписки")
        update { s ->
            s.copy(subscriptions = s.subscriptions.map { if (it.id == id) it.copy(name = clean) else it })
        }
    }

    fun removeSubscription(id: String) {
        update { s ->
            val nextProfiles = s.profiles.filterNot { it.source == id }
            val nextActive = if (nextProfiles.any { it.id == s.activeProfileId }) s.activeProfileId else nextProfiles.firstOrNull()?.id ?: ""
            s.copy(
                subscriptions = s.subscriptions.filterNot { it.id == id },
                profiles = nextProfiles,
                activeProfileId = nextActive
            )
        }
    }

    suspend fun addSubscription(name: String, url: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) { "Нужна корректная ссылка HTTP/HTTPS" }
        val hostName = runCatching { URL(cleanUrl).host }.getOrDefault("Подписка")
        val (parsed, usage, title) = fetchSubscriptionProfiles(cleanUrl)
        if (parsed.isEmpty()) error("В подписке не найдено поддерживаемых серверов")
        val resolvedName = name.trim().ifEmpty { title.ifEmpty { hostName } }
        val stamped = Subscription(name = resolvedName, url = cleanUrl, updated = Instant.now().toString(), usage = usage)
        val tagged = parsed.map { it.copy(source = stamped.id, originalName = it.name) }
        update { s ->
            val merged = s.profiles + tagged
            s.copy(
                subscriptions = s.subscriptions + stamped,
                profiles = merged,
                activeProfileId = s.activeProfileId.ifEmpty { merged.first().id }
            )
        }
        stamped.name to tagged.size
    }

    suspend fun refreshSubscription(subId: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val sub = _state.value.subscriptions.find { it.id == subId } ?: error("Подписка не найдена")
        val (parsed, usage, _) = fetchSubscriptionProfiles(sub.url)
        if (parsed.isEmpty()) error("В подписке не найдено поддерживаемых серверов")

        update { s ->
            if (s.subscriptions.none { it.id == subId }) return@update s
            val prevByExact = mutableMapOf<String, Profile>()
            val prevByOut = mutableMapOf<String, MutableList<Profile>>()
            for (p in s.profiles) {
                if (p.source == subId) {
                    val origKey = "${p.originalName.ifEmpty { p.name }}\n${p.outboundJson}"
                    prevByExact[origKey] = p
                    prevByOut.getOrPut(p.outboundJson) { mutableListOf() }.add(p)
                }
            }
            val used = mutableSetOf<String>()
            val mergedSub = parsed.map { fresh ->
                val exactKey = "${fresh.name}\n${fresh.outboundJson}"
                val prev = prevByExact[exactKey]?.takeIf { it.id !in used }
                    ?: prevByOut[fresh.outboundJson]?.firstOrNull { it.id !in used }
                if (prev != null) {
                    used.add(prev.id)
                    fresh.copy(
                        id = prev.id,
                        source = subId,
                        originalName = fresh.name,
                        name = if (prev.customName && prev.name.isNotBlank()) prev.name else fresh.name,
                        customName = prev.customName
                    )
                } else {
                    fresh.copy(source = subId, originalName = fresh.name)
                }
            }
            val nextProfiles = s.profiles.filterNot { it.source == subId } + mergedSub
            val nextActive = if (nextProfiles.any { it.id == s.activeProfileId }) s.activeProfileId else nextProfiles.firstOrNull()?.id ?: ""
            s.copy(
                profiles = nextProfiles,
                activeProfileId = nextActive,
                subscriptions = s.subscriptions.map {
                    if (it.id == subId) it.copy(updated = Instant.now().toString(), usage = usage) else it
                }
            )
        }
        sub.name to parsed.size
    }

    fun stopProbeCore() {
        synchronized(probeLock) {
            probeIdleFuture?.cancel(false)
            probeIdleFuture = null
            runCatching { probeProcess?.destroy() }
            runCatching { probeProcess?.destroyForcibly() }
            probeProcess = null
            probeClash = null
            probeGen = -1L
            probeNaiveSidecar.stopAll()
        }
    }

    private fun ensureProbeClash(): ClashApiClient? {
        val currentGen = stateGen.get()
        synchronized(probeLock) {
            val existingProc = probeProcess
            val existingApi = probeClash
            if (existingProc != null && existingProc.isAlive && existingApi != null && probeGen == currentGen) {
                probeIdleFuture?.cancel(false)
                probeIdleFuture = probeScheduler.schedule({ stopProbeCore() }, 30, TimeUnit.SECONDS)
                return existingApi
            }
            probeIdleFuture?.cancel(false)
            probeIdleFuture = null
            runCatching { existingProc?.destroy() }
            runCatching { existingProc?.destroyForcibly() }
            probeProcess = null
            probeClash = null

            val sbBin = File(context.applicationInfo.nativeLibraryDir, "libsingbox.so")
            if (!sbBin.exists()) return null

            val proxyPort = runCatching { ServerSocket(0).use { it.localPort } }.getOrNull() ?: return null
            val apiPort = runCatching { ServerSocket(0).use { it.localPort } }.getOrNull() ?: return null
            val apiSecret = UUID.randomUUID().toString().replace("-", "")
            val probeState = _state.value.copy(routing = RoutingState())
            val naiveLocalPorts = probeNaiveSidecar.startForProfiles(context, probeState.profiles)
            val (configJson, _) = SingBoxCompiler.compileSingBoxConfig(
                probeState, proxyPort, apiPort, apiSecret,
                cacheDbPath = "",
                useLocalDirectFallback = true,
                naiveLocalPorts = naiveLocalPorts
            )
            val cfgFile = File(context.filesDir, "sing-box-probe.json")
            cfgFile.writeText(configJson)

            val pb = ProcessBuilder(sbBin.absolutePath, "run", "-c", cfgFile.absolutePath)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            pb.environment()["GOGC"] = "50"
            pb.environment()["GOMEMLIMIT"] = "64MiB"
            val proc = runCatching { pb.start() }.getOrNull() ?: return null
            Thread({ runCatching { proc.inputStream.bufferedReader().use { it.readText() } } }, "rp-probe-drain").apply {
                isDaemon = true
                start()
            }
            val api = ClashApiClient().apply { configure(apiPort, proxyPort, apiSecret) }
            var ready = false
            for (i in 0 until 30) {
                if (!proc.isAlive) break
                if (api.get("/version", readTimeoutMs = 500) != null) {
                    ready = true
                    break
                }
                runCatching { Thread.sleep(100) }
            }
            if (!ready) {
                runCatching { proc.destroyForcibly() }
                probeNaiveSidecar.stopAll()
                return null
            }
            probeProcess = proc
            probeClash = api
            probeGen = currentGen
            probeIdleFuture = probeScheduler.schedule({ stopProbeCore() }, 30, TimeUnit.SECONDS)
            return api
        }
    }

    suspend fun pingProfile(profile: Profile): String = withContext(Dispatchers.IO) {
        pingSem.withPermit {
            _pings.value = _pings.value + (profile.id to "…")
            val vpnProbe = VpnProbeBridge.delegate
            val vpnConnected = vpnProbe?.isConnected() == true
            val isActive = profile.id == _state.value.activeProfileId

            val result = runCatching {
                val ms = if (vpnConnected) {
                    val activeMs = if (isActive) vpnProbe!!.measureActiveUnifiedDelay() else 0
                    if (activeMs > 0) activeMs else vpnProbe!!.measureProxyDelay("node-${profile.id}")
                } else {
                    ensureProbeClash()?.measureProxyDelay("node-${profile.id}") ?: 0
                }
                if (ms > 0) {
                    val rtt = measureServerRtt(profile)
                    val shown = if (rtt in 1 until ms) rtt else ms
                    "$shown мс"
                } else "недоступен"
            }.getOrDefault("недоступен")
            _pings.value = _pings.value + (profile.id to result)
            result
        }
    }

    private fun measureServerRtt(profile: Profile): Int {
        val host = profile.server.trim()
        val port = profile.serverPort
        if (host.isEmpty() || port <= 0) return 0
        val proto = profile.type.lowercase()
        if (proto == "hysteria2" || proto == "hysteria" || proto == "wireguard" || proto == "tuic") return 0
        var best = 0
        repeat(2) {
            val ms = runCatching {
                val start = System.nanoTime()
                java.net.Socket().use { sock ->
                    sock.connect(java.net.InetSocketAddress(host, port), 2000)
                }
                ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
            }.getOrDefault(0)
            if (ms > 0 && (best == 0 || ms < best)) best = ms
        }
        return best
    }

    fun exportBackupJson(): String = BackupCodec.exportBackupJson(_state.value)

    /**
     * Full one-tap import: accepts Rift schemaVersion 2 backup, legacy 2.5.8 backup,
     * or raw server links.
     */
    fun importFullContent(fileName: String, content: String): String {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) error("Файл пустой")

        if (trimmed.startsWith("{")) {
            val imported = BackupCodec.parseBackupJson(trimmed)
            update(imported.transform)
            val groupsCount = _state.value.routing.groups.size
            return "Импортировано: серверов ${imported.profilesCount}, подписок ${imported.subsCount}, групп правил $groupsCount"
        }

        val (added, _) = addProfilesFromText(trimmed)
        return "Импортировано серверов: $added"
    }

    private fun deviceHwid(): String {
        val hwidFile = File(context.filesDir, "device-hwid.txt")
        if (hwidFile.exists()) {
            val saved = runCatching { hwidFile.readText().trim() }.getOrDefault("")
            if (saved.length >= 16) return saved
        }
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val seed = if (androidId.isNotBlank()) "rift-$androidId" else java.util.UUID.randomUUID().toString()
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        runCatching { hwidFile.writeText(hash) }
        return hash
    }

    private fun isDummyProfile(p: Profile): Boolean {
        val host = p.server.trim().lowercase()
        return host == "0.0.0.0" ||
            host == "127.0.0.1" ||
            host == "google.com" ||
            p.name.contains("not supported", ignoreCase = true) ||
            p.name.contains("Обновите подписку", ignoreCase = true)
    }

    private suspend fun fetchSubscriptionProfiles(urlStr: String): Triple<List<Profile>, String, String> {
        val agents = listOf("Happ/2.5.0", "HiddifyNext/2.5.7", "v2rayNG/1.9.16", "Shadowrocket/2100")
        var fallback: Triple<List<Profile>, String, String>? = null
        var lastError: Throwable? = null
        for (ua in agents) {
            currentCoroutineContext().ensureActive()
            try {
                val (body, usage, title) = fetchUrl(urlStr, ua)
                val (parsed, _) = ProfileParser.parseMany(body)
                if (parsed.isNotEmpty()) {
                    val real = parsed.filterNot { isDummyProfile(it) }
                    if (real.isNotEmpty()) {
                        return Triple(real, usage, title)
                    }
                    if (fallback == null) fallback = Triple(parsed, usage, title)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        fallback?.let { return it }
        throw lastError ?: IllegalStateException("В подписке не найдено поддерживаемых серверов")
    }

    private fun decodeProfileTitle(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val decoded = if (trimmed.startsWith("base64:", ignoreCase = true)) {
            val b64 = trimmed.substring(7).trim()
            runCatching {
                String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault(trimmed)
        } else {
            trimmed
        }
        return decoded.replace("\r", "").replace("\n", " ").trim().take(80)
    }

    private fun fetchUrl(urlStr: String, userAgent: String = "HiddifyNext/2.5.7"): Triple<String, String, String> {
        val hwid = deviceHwid()
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android" }
        val osVer = Build.VERSION.RELEASE?.ifBlank { "14" } ?: "14"
        var current = urlStr
        for (redirect in 0..4) {
            val targetUrl = validateRemoteUrl(current)
            val conn = (targetUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("x-hwid", hwid)
                setRequestProperty("x-device-os", "Android")
                setRequestProperty("x-ver-os", osVer)
                setRequestProperty("x-device-model", model)
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrBlank()) error("Пустой редирект от сервера подписки")
                    current = URL(targetUrl, loc).toString()
                    continue
                }
                if (code !in 200..299) {
                    error("Сервер подписки вернул HTTP $code")
                }
                val body = GeoIpStore.readLimitedUtf8(conn.inputStream, 8 * 1024 * 1024)
                val usage = conn.getHeaderField("Subscription-Userinfo") ?: ""
                val title = decodeProfileTitle(conn.getHeaderField("Profile-Title"))
                return Triple(body, usage, title)
            } finally {
                conn.disconnect()
            }
        }
        error("Слишком много перенаправлений от сервера подписки")
    }

    private fun load(): AppState {
        if (!stateFile.exists()) return AppState()
        return runCatching {
            val root = JSONObject(stateFile.readText())
            val profiles = mutableListOf<Profile>()
            val pArr = root.optJSONArray("profiles") ?: JSONArray()
            for (i in 0 until pArr.length()) {
                val o = pArr.getJSONObject(i)
                profiles.add(
                    Profile(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        originalName = o.optString("originalName"),
                        customName = o.optBoolean("customName"),
                        source = o.optString("source"),
                        type = o.getString("type"),
                        server = o.getString("server"),
                        serverPort = o.getInt("serverPort"),
                        outboundJson = o.getString("outboundJson")
                    )
                )
            }
            val subs = mutableListOf<Subscription>()
            val sArr = root.optJSONArray("subscriptions") ?: JSONArray()
            for (i in 0 until sArr.length()) {
                val o = sArr.getJSONObject(i)
                subs.add(
                    Subscription(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        url = o.getString("url"),
                        updated = o.optString("updated"),
                        usage = o.optString("usage")
                    )
                )
            }
            val apps = mutableListOf<String>()
            val aArr = root.optJSONArray("selectedApps") ?: JSONArray()
            for (i in 0 until aArr.length()) {
                val pkg = aArr.optString(i)
                if (pkg.isNotBlank()) apps.add(pkg)
            }
            AppState(
                profiles = profiles,
                subscriptions = subs,
                activeProfileId = root.optString("activeProfileId"),
                fallbackProfileId = root.optString("fallbackProfileId"),
                mode = root.optString("mode", "rules").let { if (it == "proxy") "proxy" else "rules" },
                theme = root.optString("theme", "dark"),
                appIcon = root.optString("appIcon", "dark"),
                speedUnit = root.optString("speedUnit", "bytes").let { if (it == "bits") "bits" else "bytes" },
                textAnimation = root.optBoolean("textAnimation", true),
                secureDns = root.optString("secureDns", "auto").ifBlank { "auto" },
                utlsFingerprint = root.optString("utlsFingerprint", "chrome").lowercase().let {
                    if (it in setOf("chrome", "firefox", "safari", "off")) it else "chrome"
                },
                tlsFragment = root.optBoolean("tlsFragment", false),
                pingMode = root.optString("pingMode", "tcp").let { if (it == "urltest") "urltest" else "tcp" },
                subUpdateHours = root.optInt("subUpdateHours", 0),
                appFilterMode = root.optString("appFilterMode", "all"),
                selectedApps = apps,
                routing = if (root.has("routing")) BackupCodec.routingFromJson(root.optJSONObject("routing")) else RoutingState()
            )
        }.getOrDefault(AppState())
    }

    private fun save(s: AppState) {
        val root = JSONObject()
            .put("activeProfileId", s.activeProfileId)
            .put("fallbackProfileId", s.fallbackProfileId)
            .put("mode", s.mode)
            .put("theme", s.theme)
            .put("appIcon", s.appIcon)
            .put("speedUnit", s.speedUnit)
            .put("textAnimation", s.textAnimation)
            .put("secureDns", s.secureDns)
            .put("utlsFingerprint", s.utlsFingerprint)
            .put("tlsFragment", s.tlsFragment)
            .put("pingMode", s.pingMode)
            .put("subUpdateHours", s.subUpdateHours)
            .put("appFilterMode", s.appFilterMode)
            .put("selectedApps", JSONArray(s.selectedApps))
            .put("routing", BackupCodec.routingToJson(s.routing))
        val pArr = JSONArray()
        for (p in s.profiles) {
            pArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("originalName", p.originalName)
                    .put("customName", p.customName)
                    .put("source", p.source)
                    .put("type", p.type)
                    .put("server", p.server)
                    .put("serverPort", p.serverPort)
                    .put("outboundJson", p.outboundJson)
            )
        }
        val sArr = JSONArray()
        for (sub in s.subscriptions) {
            sArr.put(
                JSONObject()
                    .put("id", sub.id)
                    .put("name", sub.name)
                    .put("url", sub.url)
                    .put("updated", sub.updated)
                    .put("usage", sub.usage)
            )
        }
        root.put("profiles", pArr).put("subscriptions", sArr)
        val tmp = File(context.filesDir, "state.json.tmp")
        tmp.writeText(root.toString(2))
        if (!tmp.renameTo(stateFile)) {
            tmp.copyTo(stateFile, overwrite = true)
            tmp.delete()
        }
    }
}

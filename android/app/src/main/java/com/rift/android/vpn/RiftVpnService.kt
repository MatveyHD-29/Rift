package com.rift.android.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.rift.android.MainActivity
import com.rift.android.data.AppRepository
import com.rift.android.data.NaiveSidecar
import com.rift.android.data.SingBoxCompiler
import com.rift.android.data.RecordedDomainGroup
import com.rift.android.data.RecordedHost
import com.rift.android.data.RuntimeState
import com.rift.android.data.VpnProbeBridge
import com.rift.android.data.VpnProbeDelegate
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private val ANSI_COLOR_REGEX = Regex("\u001B\\[[0-9;]*m")

class RiftVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.rift.android.START"
        const val ACTION_STOP = "com.rift.android.STOP"
        const val ACTION_SWITCH_PROXY = "com.rift.android.SWITCH_PROXY"
        const val ACTION_CLEAR_DOMAINS = "com.rift.android.CLEAR_DOMAINS"
        const val ACTION_TOGGLE_DOMAIN_RECORD = "com.rift.android.TOGGLE_DOMAIN_RECORD"
        const val ACTION_RESTORE_NOTIFICATION = "com.rift.android.RESTORE_NOTIFICATION"
        const val EXTRA_NODE_TAG = "node_tag"
        const val EXTRA_RECORDING = "recording"
        private const val CHANNEL_ID = "rift_vpn"
        private const val NOTIF_ID = 1001

        private val _runtime = MutableStateFlow(RuntimeState())
        val runtime: StateFlow<RuntimeState> = _runtime.asStateFlow()
        private val uiVisible = AtomicBoolean(false)
        @Volatile private var activeInstance: RiftVpnService? = null
        @Volatile var activeProxyPort: Int = 0
            private set
        @Volatile var activeProxyUser: String = ""
            private set
        @Volatile var activeProxyPass: String = ""
            private set

        fun resolveSystemDirectDns(context: Context): String {
            runCatching {
                val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching
                val nets = buildList {
                    cm.activeNetwork?.let { add(it) }
                    @Suppress("DEPRECATION")
                    addAll(cm.allNetworks)
                }.distinct()
                for (net in nets) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                    val lp = cm.getLinkProperties(net) ?: continue
                    val v4 = lp.dnsServers
                        .filterIsInstance<java.net.Inet4Address>()
                        .mapNotNull { it.hostAddress }
                        .firstOrNull { !it.startsWith("127.") && !it.startsWith("10.10.10.") }
                    if (!v4.isNullOrBlank()) return v4
                }
            }
            return "77.88.8.8"
        }

        fun toggleOrRequestPermission(context: Context, onNeedPermission: (Intent) -> Unit) {
            val rt = runtime.value
            if (rt.connected || rt.connecting) {
                stop(context)
                return
            }
            if (VpnService.prepare(context) == null) {
                start(context)
            } else {
                val open = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("auto_connect", true)
                onNeedPermission(open)
            }
        }

        fun setUiVisible(visible: Boolean) {
            uiVisible.set(visible)
        }

        fun start(context: Context) {
            val intent = Intent(context, RiftVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            if (!_runtime.value.connected && !_runtime.value.connecting) return
            val intent = Intent(context, RiftVpnService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        fun switchProxy(context: Context, nodeTag: String) {
            if (!_runtime.value.connected) return
            val intent = Intent(context, RiftVpnService::class.java)
                .setAction(ACTION_SWITCH_PROXY)
                .putExtra(EXTRA_NODE_TAG, nodeTag)
            runCatching { context.startService(intent) }
        }

        fun clearRecordedDomains(context: Context) {
            val inst = activeInstance
            if (inst != null) {
                inst.clearDomainsInternal()
                return
            }
            _runtime.value = _runtime.value.copy(recordedDomains = emptyList())
            if (_runtime.value.connected) {
                val intent = Intent(context, RiftVpnService::class.java).setAction(ACTION_CLEAR_DOMAINS)
                runCatching { context.startService(intent) }
            }
        }

        fun measureProxyDelay(nodeTag: String): Int {
            return activeInstance?.measureDelayInternal(nodeTag) ?: 0
        }

        fun measureActiveUnifiedDelay(): Int {
            return activeInstance?.measureActiveUnifiedDelayInternal() ?: 0
        }

        fun setDomainRecording(context: Context, enabled: Boolean) {
            if (!_runtime.value.connected) return
            _runtime.value = _runtime.value.copy(recordingDomains = enabled)
            val inst = activeInstance
            if (inst != null) {
                inst.applyDomainRecording(enabled)
                return
            }
            val intent = Intent(context, RiftVpnService::class.java)
                .setAction(ACTION_TOGGLE_DOMAIN_RECORD)
                .putExtra(EXTRA_RECORDING, enabled)
            runCatching { context.startService(intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()
    private var tunInterface: ParcelFileDescriptor? = null
    private var coreProcess: Process? = null
    private val naiveSidecar = NaiveSidecar("vpn")
    private var logJob: Job? = null
    private var pollJob: Job? = null
    private var trafficJob: Job? = null
    private var recordJob: Job? = null
    private var startJob: Job? = null
    private var netReconnectJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val networkLock = Any()
    private val availableUnderlyingNetworks = linkedSetOf<Network>()
    @Volatile private var activeUnderlyingNetwork: Network? = null
    @Volatile private var underlyingNetworkLost = false
    @Volatile private var networkWatcherRegisteredAtMs = 0L
    @Volatile private var liveDownMbps = 0.0
    @Volatile private var liveUpMbps = 0.0
    @Volatile private var activeFallbackId: String = ""
    @Volatile private var totalDownBytes = 0L
    @Volatile private var totalUpBytes = 0L
    @Volatile private var tproxyStarted = false
    private val stopLock = Any()
    private val clashApi = ClashApiClient()
    private val domainRecorder = DomainRecorder()
    @Volatile private var lastNotifText = "Подключено"
    @Volatile private var recordingDomains = false
    private val logLines = ArrayDeque<String>(400)
    @Volatile private var routeLabels: Map<String, String> = emptyMap()

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        VpnProbeBridge.delegate = object : VpnProbeDelegate {
            override fun isConnected(): Boolean = runtime.value.connected
            override fun measureActiveUnifiedDelay(): Int = RiftVpnService.measureActiveUnifiedDelay()
            override fun measureProxyDelay(tag: String): Int = RiftVpnService.measureProxyDelay(tag)
        }
    }

    private suspend fun finishStopped(state: RuntimeState) {
        stopVpnInternal()
        withContext(NonCancellable + Dispatchers.Main) {
            _runtime.value = state
            notifyExternalUi()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                recordingDomains = false
                startJob?.cancel()
                startJob = null
                scope.launch {
                    val logsSnap = synchronized(logLines) { logLines.toList() }
                    val recSnap = domainRecorder.buildGroups()
                    finishStopped(RuntimeState(connected = false, connecting = false, logs = logsSnap, recordedDomains = recSnap))
                }
            }
            ACTION_SWITCH_PROXY -> {
                val tag = intent.getStringExtra(EXTRA_NODE_TAG) ?: return START_STICKY
                scope.launch { clashApi.put("/proxies/proxy", JSONObject().put("name", tag).toString()) }
            }
            ACTION_CLEAR_DOMAINS -> {
                clearDomainsInternal()
            }
            ACTION_TOGGLE_DOMAIN_RECORD -> {
                val enabled = intent.getBooleanExtra(EXTRA_RECORDING, false)
                applyDomainRecording(enabled)
                return START_STICKY
            }
            ACTION_RESTORE_NOTIFICATION -> {
                if (_runtime.value.connected || _runtime.value.connecting) {
                    val mgr = getSystemService(NotificationManager::class.java)
                    runCatching { mgr.notify(NOTIF_ID, buildNotification(lastNotifText)) }
                }
                return START_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Подключение…"))
                launchStartVpn()
            }
        }
        return START_NOT_STICKY
    }

    private fun launchStartVpn(isReconnect: Boolean = false) {
        startJob?.cancel()
        startJob = scope.launch { startVpn(isReconnect) }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
            VpnProbeBridge.delegate = null
        }
        startJob?.cancel()
        startJob = null
        stopVpnInternal()
        scope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        startJob?.cancel()
        startJob = null
        scope.launch {
            finishStopped(RuntimeState(connected = false, connecting = false))
        }
    }

    private fun notifyExternalUi() {
        runCatching { RiftWidgetProvider.updateAll(applicationContext) }
        runCatching { RiftTileService.requestUpdate(applicationContext) }
    }

    private suspend fun startVpn(isReconnect: Boolean = false) = startMutex.withLock {
        // On network handover reconnect, keep tunInterface open (make-before-break) so Android
        // cannot leak unencrypted packets onto the raw interface while sing-box restarts.
        stopVpnInternal(keepTun = isReconnect)
        if (!isReconnect) {
            domainRecorder.clear()
        }
        _runtime.value = RuntimeState(connecting = true)
        notifyExternalUi()
        try {
            withTimeout(20_000L) {
                val repo = AppRepository.getInstance(applicationContext)
                repo.stopProbeCore()
                val state = repo.state.value
                activeFallbackId = state.fallbackProfileId
                routeLabels = buildMap {
                    put("direct", "DIRECT")
                    put("proxy", "PROXY")
                    for (p in state.profiles) {
                        put("node-${p.id}", p.name)
                    }
                }
                val proxyPort = freePort()
                val apiPort = freePort()
                val apiSecret = UUID.randomUUID().toString().replace("-", "")
                val proxyUser = "rift-" + UUID.randomUUID().toString().replace("-", "").take(12)
                val proxyPass = UUID.randomUUID().toString().replace("-", "")
                clashApi.configure(apiPort, proxyPort, apiSecret, proxyUser, proxyPass)

                val cacheDbFile = File(filesDir, "cache.db")
                runCatching { cacheDbFile.delete() }
                val cacheDb = ""
                val naiveLocalPorts = withContext(Dispatchers.IO) {
                    naiveSidecar.startForProfiles(applicationContext, state.profiles) { line ->
                        synchronized(logLines) {
                            if (logLines.size >= 350) logLines.removeFirst()
                            logLines.addLast(line)
                        }
                    }
                }
                val directDnsIp = resolveSystemDirectDns(applicationContext)
                val compileWarnings = mutableListOf<String>()
                val (configJson, compiledLabels) = SingBoxCompiler.compileSingBoxConfig(
                    state, proxyPort, apiPort, apiSecret, cacheDb,
                    useLocalDirectFallback = false,
                    directDnsServer = directDnsIp,
                    naiveLocalPorts = naiveLocalPorts,
                    warningsOut = compileWarnings,
                    proxyUser = proxyUser,
                    proxyPass = proxyPass
                )
                if (compileWarnings.isNotEmpty()) {
                    synchronized(logLines) {
                        for (w in compileWarnings) {
                            android.util.Log.w("RiftVpnService", w)
                            if (logLines.size >= 350) logLines.removeFirst()
                            logLines.addLast(w)
                        }
                    }
                }
                routeLabels = compiledLabels
                val configFile = File(filesDir, "sing-box-config.json")
                configFile.writeText(configJson)

                val sbBin = File(applicationInfo.nativeLibraryDir, "libsingbox.so")
                if (!sbBin.exists()) error("Не найдено ядро libsingbox.so")

                val pb = ProcessBuilder(sbBin.absolutePath, "run", "-c", configFile.absolutePath)
                    .directory(filesDir)
                    .redirectErrorStream(true)
                pb.environment()["GOGC"] = "50"
                pb.environment()["GOMEMLIMIT"] = "96MiB"
                val proc = pb.start()
                coreProcess = proc

                logJob?.cancel()
                logJob = scope.launch {
                    runCatching {
                        proc.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { rawLine ->
                                val line = rawLine.replace(ANSI_COLOR_REGEX, "")
                                synchronized(logLines) {
                                    if (logLines.size >= 350) logLines.removeFirst()
                                    logLines.addLast(line)
                                }
                                if (recordingDomains) {
                                    domainRecorder.observeLogLine(line)
                                }
                            }
                        }
                    }
                }

                var ready = false
                for (i in 0 until 40) {
                    if (!proc.isAlive) break
                    if (clashApi.get("/version") != null) {
                        ready = true
                        break
                    }
                    delay(120)
                }
                if (!ready) {
                    val tail = synchronized(logLines) { logLines.takeLast(4).joinToString("\n") }
                    error("Ядро не запустилось: $tail")
                }

                val selectedProfileId = state.profiles.find { it.id == state.activeProfileId }?.id
                    ?: state.profiles.firstOrNull()?.id.orEmpty()
                if (selectedProfileId.isNotBlank()) {
                    var reachable = clashApi.measureProxyDelay("node-$selectedProfileId") > 0
                    if (!reachable && state.fallbackProfileId.isNotBlank() && state.fallbackProfileId != selectedProfileId &&
                        state.profiles.any { it.id == state.fallbackProfileId }
                    ) {
                        reachable = clashApi.measureProxyDelay("node-${state.fallbackProfileId}") > 0
                    }
                    if (!reachable) {
                        error("Сервер недоступен или заблокирован (нет ответа через туннель)")
                    }
                }

                val existingTun = if (isReconnect) tunInterface?.takeIf { it.fileDescriptor.valid() } else null
                val tun = if (existingTun != null) {
                    existingTun
                } else {
                    val builder = Builder()
                        .setSession("Rift")
                        .setMtu(1400)
                        .addAddress("10.10.10.2", 30)
                        .addRoute("0.0.0.0", 0)
                        .addAddress("fdfe:dcba:9876::1", 126)
                        .addRoute("::", 0)
                        .addDnsServer("10.10.10.1")

                    // Per-app split tunneling
                    when {
                        state.appFilterMode == "only" && state.selectedApps.isNotEmpty() -> {
                            var allowedCount = 0
                            for (pkg in state.selectedApps) {
                                if (pkg != packageName && runCatching { builder.addAllowedApplication(pkg) }.isSuccess) {
                                    allowedCount++
                                }
                            }
                            if (allowedCount == 0) {
                                runCatching { builder.addDisallowedApplication(packageName) }
                            }
                        }
                        state.appFilterMode == "bypass" && state.selectedApps.isNotEmpty() -> {
                            runCatching { builder.addDisallowedApplication(packageName) }
                            for (pkg in state.selectedApps) {
                                if (pkg != packageName) runCatching { builder.addDisallowedApplication(pkg) }
                            }
                        }
                        else -> {
                            runCatching { builder.addDisallowedApplication(packageName) }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        builder.setMetered(false)
                    }
                    val freshTun = builder.establish() ?: error("Не удалось создать VPN-интерфейс")
                    val prevTun = tunInterface
                    tunInterface = freshTun
                    if (prevTun != null && prevTun !== freshTun) {
                        runCatching { prevTun.close() }
                    }
                    freshTun
                }
                // Bind only to a real physical (non-VPN) network; cm.activeNetwork after establish()
                // returns the VPN itself and breaks both VPN and bypassed (DIRECT) apps.
                runCatching {
                    val cm = getSystemService(ConnectivityManager::class.java)
                    val physNet = cm?.allNetworks
                        ?.filter { net ->
                            val caps = cm.getNetworkCapabilities(net)
                            caps != null &&
                                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        }
                        ?.maxByOrNull { net ->
                            val caps = cm.getNetworkCapabilities(net)
                            val validatedBonus = if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) 10 else 0
                            validatedBonus + networkPriority(cm, net)
                        }
                    setUnderlyingNetworks(if (physNet != null) arrayOf(physNet) else null)
                }

                val tproxyConf = File(filesDir, "tproxy.yml")
                tproxyConf.writeText(
                    """
                    tunnel:
                      mtu: 1400
                    socks5:
                      port: $proxyPort
                      address: 127.0.0.1
                      username: $proxyUser
                      password: $proxyPass
                      udp: 'udp'
                    misc:
                      task-stack-size: 81920
                      connect-timeout: 15000
                      read-write-timeout: 120000
                      log-level: warn
                    """.trimIndent() + "\n"
                )
                TProxyService.TProxyStartService(tproxyConf.absolutePath, tun.fd)
                tproxyStarted = true
                activeProxyPort = proxyPort
                activeProxyUser = proxyUser
                activeProxyPass = proxyPass

                registerNetworkWatcher()
                val activeName = state.profiles.find { it.id == state.activeProfileId }?.name ?: "Rift"
                updateNotification("Подключено · $activeName")
                val started = System.currentTimeMillis()
                _runtime.value = RuntimeState(connected = true, connecting = false, startedAtMs = started, recordingDomains = recordingDomains)
                notifyExternalUi()
                startTrafficStream(started)
                startTelemetryPoll(started)
                if (recordingDomains) {
                    applyDomainRecording(true)
                }
            }
        } catch (e: TimeoutCancellationException) {
            finishStopped(RuntimeState(connected = false, connecting = false, error = "Превышено время ожидания подключения"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finishStopped(RuntimeState(connected = false, connecting = false, error = e.message ?: "Ошибка подключения"))
        }
    }

    private fun networkPriority(cm: ConnectivityManager, network: Network): Int {
        val caps = cm.getNetworkCapabilities(network) ?: return 0
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 3
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 2
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
            else -> 0
        }
    }

    private fun scheduleNetworkReconnect() {
        netReconnectJob?.cancel()
        netReconnectJob = scope.launch {
            delay(2000L)
            if (_runtime.value.connected) {
                // Launch on dedicated startJob so unregisterNetworkWatcher() cannot cancel it.
                launchStartVpn(isReconnect = true)
            }
        }
    }

    private fun registerNetworkWatcher() {
        unregisterNetworkWatcher()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        synchronized(networkLock) {
            availableUnderlyingNetworks.clear()
            activeUnderlyingNetwork = null
            underlyingNetworkLost = false
            networkWatcherRegisteredAtMs = System.currentTimeMillis()
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                var shouldReconnect = false
                var nextUnderlying: Network? = null
                synchronized(networkLock) {
                    availableUnderlyingNetworks.add(network)
                    val prev = activeUnderlyingNetwork
                    val inGraceWindow = System.currentTimeMillis() - networkWatcherRegisteredAtMs < 2500L
                    when {
                        prev == null && !underlyingNetworkLost -> {
                            // Initial discovery of the current underlying network after VPN start.
                            activeUnderlyingNetwork = network
                            nextUnderlying = network
                        }
                        prev == null && underlyingNetworkLost -> {
                            // Connectivity returned after the active underlying network was lost.
                            activeUnderlyingNetwork = network
                            underlyingNetworkLost = false
                            nextUnderlying = network
                            shouldReconnect = true
                        }
                        prev == network -> {
                            underlyingNetworkLost = false
                            netReconnectJob?.cancel()
                            nextUnderlying = network
                        }
                        inGraceWindow -> {
                            // Initial burst of multiple networks (e.g. Wi-Fi + standby Cellular):
                            // prefer higher-priority transport without triggering a reconnect.
                            if (networkPriority(cm, network) > networkPriority(cm, prev!!)) {
                                activeUnderlyingNetwork = network
                                nextUnderlying = network
                            }
                        }
                        else -> {
                            // Only switch when a higher-priority transport (e.g. Wi-Fi over Cellular)
                            // comes online, or when the previous network is already gone.
                            val prevStillUp = availableUnderlyingNetworks.contains(prev)
                            if (!prevStillUp || networkPriority(cm, network) > networkPriority(cm, prev!!)) {
                                activeUnderlyingNetwork = network
                                underlyingNetworkLost = false
                                nextUnderlying = network
                                shouldReconnect = true
                            }
                        }
                    }
                }
                if (nextUnderlying != null) {
                    runCatching { setUnderlyingNetworks(arrayOf(nextUnderlying)) }
                }
                if (shouldReconnect && _runtime.value.connected) {
                    scheduleNetworkReconnect()
                }
            }

            override fun onLost(network: Network) {
                var shouldReconnect = false
                var updateUnderlying = false
                var replacementNet: Network? = null
                synchronized(networkLock) {
                    availableUnderlyingNetworks.remove(network)
                    if (activeUnderlyingNetwork == network) {
                        val replacement = availableUnderlyingNetworks.maxByOrNull { networkPriority(cm, it) }
                        if (replacement != null) {
                            activeUnderlyingNetwork = replacement
                            underlyingNetworkLost = false
                            replacementNet = replacement
                            updateUnderlying = true
                            shouldReconnect = true
                        } else {
                            activeUnderlyingNetwork = null
                            underlyingNetworkLost = true
                            updateUnderlying = true
                            netReconnectJob?.cancel()
                        }
                    }
                }
                if (updateUnderlying) {
                    runCatching {
                        setUnderlyingNetworks(if (replacementNet != null) arrayOf(replacementNet) else null)
                    }
                }
                if (shouldReconnect && _runtime.value.connected) {
                    scheduleNetworkReconnect()
                }
            }
        }
        runCatching {
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        }
    }

    private fun unregisterNetworkWatcher() {
        netReconnectJob?.cancel()
        netReconnectJob = null
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        synchronized(networkLock) {
            availableUnderlyingNetworks.clear()
            activeUnderlyingNetwork = null
            underlyingNetworkLost = false
        }
    }

    private fun startTrafficStream(startedAtMs: Long) {
        trafficJob?.cancel()
        liveDownMbps = 0.0
        liveUpMbps = 0.0
        totalDownBytes = 0L
        totalUpBytes = 0L
        trafficJob = scope.launch {
            var backoffMs = 1500L
            while (isActive && coreProcess?.isAlive == true) {
                if (!uiVisible.get()) {
                    delay(1500)
                    continue
                }
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL("http://127.0.0.1:${clashApi.apiPort}/traffic").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2000
                        readTimeout = 2500
                        setRequestProperty("Authorization", "Bearer ${clashApi.apiSecret}")
                    }
                    if (conn.responseCode in 200..299) {
                        backoffMs = 1500L
                        conn.inputStream.bufferedReader().use { reader ->
                            while (isActive && uiVisible.get()) {
                                val line = reader.readLine() ?: break
                                if (line.isBlank()) continue
                                runCatching {
                                    val obj = JSONObject(line)
                                    val downBps = obj.optLong("down", 0L).coerceAtLeast(0L)
                                    val upBps = obj.optLong("up", 0L).coerceAtLeast(0L)
                                    totalDownBytes += downBps
                                    totalUpBytes += upBps
                                    liveDownMbps = (downBps * 8.0) / 1_000_000.0
                                    liveUpMbps = (upBps * 8.0) / 1_000_000.0
                                    _runtime.update { cur ->
                                        if (!cur.connected) cur else cur.copy(
                                            startedAtMs = startedAtMs,
                                            downBytes = maxOf(cur.downBytes, totalDownBytes),
                                            upBytes = maxOf(cur.upBytes, totalUpBytes),
                                            downMbps = liveDownMbps,
                                            upMbps = liveUpMbps
                                        )
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { conn?.disconnect() }
                }
                if (uiVisible.get()) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(6000L)
                }
            }
        }
    }

    private fun startTelemetryPoll(startedAtMs: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            var tick = 0
            var cachedActiveTag = ""
            var cachedActiveName = ""
            var cachedFallbackActive = false
            var consecutiveHealthFails = 0
            var lastHealthDownBytes = totalDownBytes
            var lastHealthCheckMs = System.currentTimeMillis()
            var lastAutoReconnectMs = 0L
            while (isActive) {
                val visible = uiVisible.get()
                delay(if (visible) 2500L else 20_000L)
                if (coreProcess?.isAlive != true) {
                    finishStopped(RuntimeState(connected = false, connecting = false, error = "Соединение с ядром потеряно"))
                    break
                }
                val now = System.currentTimeMillis()
                val checkIntervalMs = if (visible) 60_000L else 120_000L
                if (!underlyingNetworkLost && activeUnderlyingNetwork != null && now - lastHealthCheckMs >= checkIntervalMs) {
                    lastHealthCheckMs = now
                    val curDown = totalDownBytes
                    if (curDown > lastHealthDownBytes) {
                        // Traffic is actively flowing through the tunnel; no probe or reconnect needed.
                        lastHealthDownBytes = curDown
                        consecutiveHealthFails = 0
                    } else {
                        val delayMs = clashApi.measureProxyDelay("proxy")
                        if (delayMs > 0) {
                            consecutiveHealthFails = 0
                        } else {
                            consecutiveHealthFails++
                            if (consecutiveHealthFails >= 3 && now - lastAutoReconnectMs >= 120_000L) {
                                consecutiveHealthFails = 0
                                lastAutoReconnectMs = now
                                if (_runtime.value.connected) {
                                    launchStartVpn(isReconnect = true)
                                    break
                                }
                            }
                        }
                    }
                }
                if (!visible) {
                    continue
                }
                tick++
                if (activeFallbackId.isNotEmpty() && (tick == 1 || tick % 2 == 0)) {
                    clashApi.get("/proxies")?.let { pRaw ->
                        runCatching {
                            val proxies = JSONObject(pRaw).optJSONObject("proxies")
                            val proxyNow = proxies?.optJSONObject("proxy")?.optString("now").orEmpty()
                            val autoNow = proxies?.optJSONObject("proxy-auto")?.optString("now").orEmpty()
                            val resolved = if (proxyNow == "proxy-auto" && autoNow.isNotEmpty()) autoNow else proxyNow
                            cachedActiveTag = resolved
                            cachedActiveName = routeLabels[resolved] ?: ""
                            cachedFallbackActive = proxyNow == "proxy-auto" && autoNow == "node-$activeFallbackId"
                        }
                    }
                }
                val raw = clashApi.get("/connections")
                var down = totalDownBytes
                var up = totalUpBytes
                if (raw != null) {
                    runCatching {
                        val obj = JSONObject(raw)
                        down = maxOf(down, obj.optLong("downloadTotal", down))
                        up = maxOf(up, obj.optLong("uploadTotal", up))
                    }
                }
                val logsCopy = synchronized(logLines) { logLines.toList() }
                val grouped = if (domainRecorder.isNotEmpty()) domainRecorder.buildGroups() else emptyList()
                _runtime.update { cur ->
                    if (!cur.connected) cur else cur.copy(
                        connected = true,
                        connecting = false,
                        startedAtMs = startedAtMs,
                        downBytes = maxOf(cur.downBytes, down),
                        upBytes = maxOf(cur.upBytes, up),
                        downMbps = liveDownMbps,
                        upMbps = liveUpMbps,
                        activeNodeTag = cachedActiveTag,
                        activeNodeName = cachedActiveName,
                        fallbackActive = cachedFallbackActive,
                        logs = logsCopy,
                        recordedDomains = grouped,
                        recordingDomains = recordingDomains
                    )
                }
            }
        }
    }

    private fun clearDomainsInternal() {
        domainRecorder.clear()
        _runtime.update { it.copy(recordedDomains = emptyList()) }
    }

    private fun applyDomainRecording(enabled: Boolean) {
        recordingDomains = enabled
        recordJob?.cancel()
        recordJob = null
        _runtime.update { it.copy(recordingDomains = enabled) }
        if (!enabled) return
        recordJob = scope.launch {
            while (isActive && recordingDomains && coreProcess?.isAlive == true) {
                val raw = clashApi.get("/connections")
                if (raw != null && domainRecorder.observeConnectionsJson(raw, routeLabels)) {
                    val grouped = domainRecorder.buildGroups()
                    _runtime.update {
                        it.copy(
                            recordedDomains = grouped,
                            recordingDomains = true
                        )
                    }
                }
                delay(600L)
            }
        }
    }

    private fun stopVpnInternal(keepTun: Boolean = false) {
        synchronized(stopLock) {
            unregisterNetworkWatcher()
            recordJob?.cancel()
            recordJob = null
            recordingDomains = false
            domainRecorder.clearSeenConnections()
            trafficJob?.cancel()
            trafficJob = null
            pollJob?.cancel()
            pollJob = null
            logJob?.cancel()
            logJob = null
            liveDownMbps = 0.0
            liveUpMbps = 0.0
            totalDownBytes = 0L
            totalUpBytes = 0L
            if (tproxyStarted) {
                tproxyStarted = false
                runCatching { TProxyService.TProxyStopService() }
            }
            activeProxyPort = 0
            activeProxyUser = ""
            activeProxyPass = ""
            if (!keepTun) {
                runCatching { tunInterface?.close() }
                tunInterface = null
            }
            val proc = coreProcess
            coreProcess = null
            if (proc != null) {
                runCatching {
                    proc.destroy()
                    if (!proc.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                    }
                }
            }
            naiveSidecar.stopAll()
            runCatching { File(filesDir, "sing-box-config.json").delete() }
            runCatching { File(filesDir, "tproxy.yml").delete() }
        }
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun measureActiveUnifiedDelayInternal(): Int {
        if (coreProcess?.isAlive != true) return 0
        return clashApi.measureActiveUnifiedDelay()
    }

    private fun measureDelayInternal(nodeTag: String): Int {
        if (coreProcess?.isAlive != true) return 0
        return clashApi.measureProxyDelay(nodeTag)
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(status: String): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Rift VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, RiftVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val deleteIntent = PendingIntent.getService(
            this, 2, Intent(this, RiftVpnService::class.java).setAction(ACTION_RESTORE_NOTIFICATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        lastNotifText = status
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Rift")
            .setContentText(status)
            .setSmallIcon(com.rift.android.R.drawable.ic_qs_rift)
            .setContentIntent(openIntent)
            .setDeleteIntent(deleteIntent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .addAction(
                Notification.Action.Builder(null, "Отключить", stopIntent).build()
            )
            .setOngoing(true)
            .build()
    }

    private fun probeUdpDnsReachable(host: String, port: Int, timeoutMs: Int): Boolean {
        return runCatching {
            java.net.DatagramSocket().use { sock ->
                sock.soTimeout = timeoutMs
                val query = byteArrayOf(
                    0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                    0x02, 'y'.code.toByte(), 'a'.code.toByte(), 0x02, 'r'.code.toByte(), 'u'.code.toByte(), 0x00,
                    0x00, 0x01, 0x00, 0x01
                )
                val addr = java.net.InetAddress.getByName(host)
                sock.send(java.net.DatagramPacket(query, query.size, addr, port))
                val resp = ByteArray(512)
                val pkt = java.net.DatagramPacket(resp, resp.size)
                sock.receive(pkt)
                pkt.length >= 12
            }
        }.getOrDefault(false)
    }
}

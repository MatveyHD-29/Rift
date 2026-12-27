package com.rift.android.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.rift.android.data.*
import com.rift.android.vpn.RiftVpnService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

import com.rift.android.ui.components.*
import com.rift.android.ui.screens.*

@Composable
fun RiftApp(
    repository: AppRepository,
    onRequestConnect: () -> Unit,
    onRequestDisconnect: () -> Unit,
    onSwitchLiveProxy: (String) -> Unit,
    onChangeLauncherIcon: (String) -> Unit
) {
    val context = LocalContext.current
    val state by repository.state.collectAsState()
    val runtime by RiftVpnService.runtime.collectAsState()
    val pings by repository.pings.collectAsState()
    val geoMap by repository.geo.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var routingSubTab by rememberSaveable { mutableIntStateOf(0) }
    var logsSubTab by rememberSaveable { mutableIntStateOf(0) }
    var revealEpoch by remember { mutableIntStateOf(0) }
    var openAddServerTrigger by remember { mutableIntStateOf(0) }
    var openAddRuleGroupTrigger by remember { mutableIntStateOf(0) }
    var pendingReconnect by rememberSaveable { mutableStateOf(false) }
    var pendingBackupImport by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(tab, routingSubTab, logsSubTab) { revealEpoch++ }
    val p = rpPalette(state.theme == "dark")

    BackHandler(enabled = tab != 0) {
        when {
            tab == 2 && routingSubTab != 0 -> routingSubTab = 0
            tab == 3 && logsSubTab != 0 -> logsSubTab = 0
            else -> tab = 0
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "imported"
            name to content
        }.onSuccess { pair ->
            pendingBackupImport = pair
        }.onFailure { err ->
            scope.launch { snackbar.showSnackbar("Ошибка импорта: ${err.message}") }
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val json = repository.exportBackupJson()
            context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                ?: error("Не удалось записать файл")
        }.onSuccess {
            scope.launch { snackbar.showSnackbar("Полная резервная копия сохранена") }
        }.onFailure { err ->
            scope.launch { snackbar.showSnackbar("Ошибка экспорта: ${err.message}") }
        }
    }

    var availableUpdate by remember { mutableStateOf<Updater.UpdateInfo?>(null) }

    LaunchedEffect(Unit) {
        delay(3500)
        runCatching { Updater.check() }.getOrNull()?.let { info ->
            availableUpdate = info
            if (info.available) {
                snackbar.showSnackbar("Доступно обновление v${info.latestVersion} (Настройки → Обновить)")
            }
        }
    }

    LaunchedEffect(runtime.error) {
        if (runtime.error.isNotEmpty()) snackbar.showSnackbar(runtime.error)
    }

    LaunchedEffect(state.subUpdateHours, state.subscriptions.size) {
        SubscriptionRefreshWorker.schedule(
            context,
            if (state.subscriptions.isEmpty()) 0 else state.subUpdateHours
        )
    }

    LaunchedEffect(runtime.connected) {
        if (!runtime.connected) {
            pendingReconnect = false
            repository.ensureHomeGeo()
        }
    }

    LaunchedEffect(state.profiles.size) {
        if (state.profiles.isEmpty()) return@LaunchedEffect
        delay(1200)
        for (prof in repository.state.value.profiles) {
            launch { repository.ensureGeo(prof.server) }
        }
        val unpinged = repository.state.value.profiles.filter { it.id !in repository.pings.value }
        for (prof in unpinged) {
            launch { repository.pingProfile(prof) }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(runtime.connected, state.activeProfileId, isResumed) {
        if (!runtime.connected || !isResumed) return@LaunchedEffect
        while (true) {
            val active = repository.state.value.profiles.find { it.id == repository.state.value.activeProfileId }
                ?: repository.state.value.profiles.firstOrNull()
            if (active != null) repository.pingProfile(active)
            delay(30_000L)
        }
    }

    RiftTheme(darkTheme = p.isDark) {
        val dockHaptic = LocalHapticFeedback.current
        val inPreviewRoot = LocalInspectionMode.current
        val reducedRoot = !inPreviewRoot && RiftGlobeConfig.isReducedMotion(context)
        // 5 clean breathing tabs on phones (Configs lives as a crisp sub-tab in Routing with RiftConfigsIcon);
        // wide screens (>= 600dp) show all 6 rail items.
        val phoneNavItems = listOf(
            Triple("Главная", "Главная", 0),
            Triple("Серверы", "Серверы", 1),
            Triple("Маршруты", "Маршрутизация", 2),
            Triple("Логи", "Логи и домены", 3),
            Triple("Настройки", "Настройки", 4)
        )
        val wideNavItems = listOf(
            Triple("Главная", "Главная", 0),
            Triple("Серверы", "Серверы", 1),
            Triple("Маршруты", "Маршрутизация", 2),
            Triple("Логи", "Логи и домены", 3),
            Triple("Настройки", "Настройки", 4)
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(p.page)
        ) {
            val isWide = maxWidth >= 600.dp
            val activeTitle = when (tab) {
                0 -> "Главная"
                1 -> "Серверы"
                2 -> "Маршрутизация"
                3 -> "Логи и домены"
                else -> "Настройки"
            }
            val logoStyle = if (p.isDark) "dark" else "light"
            val canConnect = state.profiles.isNotEmpty() || runtime.connected
            val toggleConnect = {
                if (runtime.connected || runtime.connecting) {
                    onRequestDisconnect()
                } else if (state.profiles.isEmpty()) {
                    scope.launch { snackbar.showSnackbar("Сначала добавьте сервер, подписку или сделайте «Импорт»") }
                } else {
                    onRequestConnect()
                }
            }
            val pageContent: @Composable (Modifier) -> Unit = { mod ->
                Box(mod, contentAlignment = Alignment.TopCenter) {
                    val innerMod = if (isWide && tab != 0) Modifier.widthIn(max = 880.dp).fillMaxSize() else Modifier.fillMaxSize()
                    Box(innerMod) {
                        when (tab) {
                            0 -> HomeScreen(
                                p = p,
                                state = state,
                                runtime = runtime,
                                geoMap = geoMap,
                                pings = pings,
                                isWide = isWide,
                                repository = repository,
                                onToggleConnect = { toggleConnect() },
                                onSelectMode = { m ->
                                    val changed = state.mode != m
                                    repository.update { it.copy(mode = m) }
                                    if (changed && runtime.connected) onRequestConnect()
                                },
                                onOpenServers = { tab = 1 }
                            )
                            1 -> ServersScreen(
                                p = p,
                                state = state,
                                pings = pings,
                                geoMap = geoMap,
                                addTrigger = openAddServerTrigger,
                                repository = repository,
                                onSelectProfile = { prof ->
                                    val prev = state.profiles.find { it.id == state.activeProfileId }
                                    repository.update { it.copy(activeProfileId = prof.id) }
                                    if (runtime.connected) {
                                        if (prev?.type.equals("http", true) || prof.type.equals("http", true)) {
                                            onRequestConnect()
                                        } else {
                                            onSwitchLiveProxy("node-${prof.id}")
                                        }
                                    }
                                },
                                onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                            )
                            2 -> RoutingScreen(
                                p = p,
                                state = state,
                                subTab = routingSubTab,
                                onSubTabChange = { routingSubTab = it },
                                addGroupTrigger = openAddRuleGroupTrigger,
                                repository = repository,
                                onConfigChangedWhileConnected = { if (runtime.connected) pendingReconnect = true },
                                onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                            )
                            3 -> LogsScreen(
                                p = p,
                                state = state,
                                runtime = runtime,
                                subTab = logsSubTab,
                                onSubTabChange = { logsSubTab = it },
                                repository = repository,
                                onConfigChangedWhileConnected = { if (runtime.connected) pendingReconnect = true },
                                onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                            )
                            else -> SettingsScreen(
                                p = p,
                                state = state,
                                availableUpdate = availableUpdate,
                                onUpdateInfo = { availableUpdate = it },
                                repository = repository,
                                onImportFull = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                                onExportFull = { exportFileLauncher.launch("rift-backup.json") },
                                onChangeLauncherIcon = onChangeLauncherIcon,
                                onConfigChangedWhileConnected = { if (runtime.connected) pendingReconnect = true },
                                onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                            )
                        }
                    }
                }
            }

            CompositionLocalProvider(
                LocalRiftRevealEpoch provides revealEpoch,
                LocalRiftTextAnimEnabled provides state.textAnimation
            ) {
            if (isWide) {
                // Foldable / Tablet Desktop-like Shell (1:1 with Windows)
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(p.page)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    Column(
                        modifier = Modifier
                            .width(78.dp)
                            .fillMaxHeight()
                            .padding(start = 14.dp, top = 12.dp, bottom = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                            RiftLogo(style = logoStyle, size = 30.dp)
                        }

                        Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(30.dp),
                                color = p.card,
                                border = BorderStroke(1.dp, p.lineStrong),
                                shadowElevation = 8.dp
                            ) {
                                Column(
                                    modifier = Modifier.width(58.dp).padding(vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val powerRing = when {
                                        runtime.connecting -> p.warn
                                        runtime.connected -> p.ok
                                        else -> p.lineStrong
                                    }
                                    val powerTint = when {
                                        runtime.connecting -> p.warn
                                        runtime.connected -> p.ok
                                        else -> p.ink
                                    }
                                    val powerLabel = when {
                                        runtime.connecting -> "Подключение к VPN"
                                        runtime.connected -> "Отключить VPN"
                                        canConnect -> "Подключить VPN"
                                        else -> "Добавить сервер"
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .graphicsLayer { alpha = if (canConnect) 1f else 0.40f }
                                            .clip(CircleShape)
                                            .background(if (runtime.connected) p.elevated else Color.Transparent)
                                            .border(1.8.dp, powerRing, CircleShape)
                                            .semantics {
                                                contentDescription = powerLabel
                                                role = Role.Button
                                            }
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {
                                                    dockHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    if (canConnect) toggleConnect() else tab = 1
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        RiftPowerIcon(tint = powerTint, size = 18.dp)
                                    }

                                    Box(
                                        Modifier
                                            .width(24.dp)
                                            .height(1.dp)
                                            .background(p.lineStrong)
                                    )

                                    wideNavItems.forEach { (_, navTitle, idx) ->
                                        val active = tab == idx
                                        val tint by animateColorAsState(if (active) p.navActiveInk else p.secondary, tween(if (reducedRoot) 0 else 150), label = "wide_tint_$idx")
                                        val bg by animateColorAsState(if (active) p.navActiveBg else Color.Transparent, tween(if (reducedRoot) 0 else 150), label = "wide_bg_$idx")
                                        val borderC by animateColorAsState(if (active) p.navActiveBorder else Color.Transparent, tween(if (reducedRoot) 0 else 150), label = "wide_bdr_$idx")
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(CircleShape)
                                                .background(bg)
                                                .border(1.dp, borderC, CircleShape)
                                                .semantics {
                                                    contentDescription = navTitle
                                                    role = Role.Tab
                                                    selected = active
                                                }
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = {
                                                        if (tab != idx) {
                                                            dockHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            tab = idx
                                                        }
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            RiftNavIcon(idx = idx, tint = tint, size = 20.dp)
                                        }
                                    }
                                }
                            }
                        }

                        Surface(
                            onClick = {
                                val nextDark = !p.isDark
                                val nextIcon = if (nextDark) "dark" else "light"
                                repository.update { it.copy(theme = nextIcon, appIcon = nextIcon) }
                                onChangeLauncherIcon(nextIcon)
                            },
                            shape = CircleShape,
                            color = p.card,
                            border = BorderStroke(1.dp, p.lineStrong),
                            shadowElevation = 6.dp,
                            modifier = Modifier
                                .size(48.dp)
                                .semantics {
                                    contentDescription = if (p.isDark) "Светлая тема" else "Тёмная тема"
                                    role = Role.Button
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                RiftSunIcon(tint = p.secondary, size = 19.dp)
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(top = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            CipherRevealText(
                                text = activeTitle,
                                fontWeight = FontWeight.Bold,
                                fontSize = 22.sp,
                                color = p.ink,
                                durationMs = 260L,
                                animateOnMount = true
                            )
                            if (availableUpdate?.available == true) {
                                Surface(
                                    onClick = { tab = 4 },
                                    shape = RoundedCornerShape(RiftRadius.Pill),
                                    color = p.controlBg
                                ) {
                                    Text(
                                        text = "Доступна v${availableUpdate!!.latestVersion}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = p.controlFg,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        AnimatedVisibility(visible = pendingReconnect && runtime.connected) {
                            ReconnectBanner(
                                p = p,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                                onReconnect = {
                                    pendingReconnect = false
                                    onRequestConnect()
                                }
                            )
                        }
                        pageContent(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.page)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        RiftLogo(style = logoStyle, size = 26.dp)
                        CipherRevealText(
                            text = activeTitle,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = p.ink,
                            durationMs = 260L,
                            animateOnMount = true
                        )
                    }
                    if (availableUpdate?.available == true) {
                        Surface(
                            onClick = { tab = 4 },
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = p.controlBg
                        ) {
                            Text(
                                text = "v${availableUpdate!!.latestVersion}",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.controlFg,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = pendingReconnect && runtime.connected) {
                    ReconnectBanner(
                        p = p,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        onReconnect = {
                            pendingReconnect = false
                            onRequestConnect()
                        }
                    )
                }

                pageContent(Modifier.weight(1f).fillMaxWidth())

                // Floating Capsule Bottom Navigation Bar (icon-only, matching Windows)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.page)
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(RiftRadius.Pill),
                        color = p.card,
                        border = BorderStroke(1.dp, p.lineStrong),
                        shadowElevation = 10.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            phoneNavItems.forEach { (_, navTitle, idx) ->
                                val active = tab == idx || (idx == 2 && tab == 5)
                                val tint by animateColorAsState(
                                    targetValue = if (active) p.navActiveInk else p.muted,
                                    animationSpec = tween(if (reducedRoot) 0 else 150),
                                    label = "nav_tint_$idx"
                                )
                                val bg by animateColorAsState(
                                    targetValue = if (active) p.navActiveBg else Color.Transparent,
                                    animationSpec = tween(if (reducedRoot) 0 else 150),
                                    label = "nav_bg_$idx"
                                )
                                val borderColor by animateColorAsState(
                                    targetValue = if (active) p.navActiveBorder else Color.Transparent,
                                    animationSpec = tween(if (reducedRoot) 0 else 150),
                                    label = "nav_border_$idx"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp)
                                        .clip(RoundedCornerShape(RiftRadius.Pill))
                                        .background(bg)
                                        .border(1.dp, borderColor, RoundedCornerShape(RiftRadius.Pill))
                                        .semantics {
                                            contentDescription = navTitle
                                            role = Role.Tab
                                            selected = active
                                        }
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                if (tab != idx) {
                                                    dockHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    tab = idx
                                                }
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    RiftNavIcon(idx = idx, tint = tint, size = 21.dp)
                                }
                            }
                        }
                    }
                }
            }
            }
            }

            pendingBackupImport?.let { (fileName, fileContent) ->
                RpDialog(
                    p = p,
                    title = "Импортировать резервную копию?",
                    onDismiss = { pendingBackupImport = null },
                    confirmButton = {
                        PillBtn(p, "Импортировать", primary = true) {
                            pendingBackupImport = null
                            runCatching { repository.importFullContent(fileName, fileContent) }
                                .onSuccess { msg ->
                                    if (runtime.connected) pendingReconnect = true
                                    scope.launch { snackbar.showSnackbar(msg) }
                                }
                                .onFailure { err ->
                                    scope.launch { snackbar.showSnackbar("Ошибка импорта: ${err.message}") }
                                }
                        }
                    }
                ) {
                    Text(
                        text = "Файл «$fileName» заменит текущие серверы, подписки и правила маршрутизации. Продолжить?",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = p.secondary
                    )
                }
            }

            // Flat matte top-center toast
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp)
            ) { data ->
                val msg = data.visuals.message
                val isError = msg.startsWith("Ошибка", ignoreCase = true) ||
                    msg.startsWith("Ядро не запустилось", ignoreCase = true) ||
                    msg.contains("не удалось", ignoreCase = true) ||
                    msg.contains("Сначала", ignoreCase = true)
                val bgColor = when {
                    isError && p.isDark -> Color(0xFF2B1416)
                    isError -> Color(0xFFFEF2F2)
                    else -> p.elevated
                }
                val borderColor = if (isError) p.err.copy(alpha = 0.55f) else p.lineStrong
                val textColor = when {
                    isError && p.isDark -> Color(0xFFFECACA)
                    isError -> Color(0xFF991B1B)
                    else -> p.ink
                }
                val dotColor = if (isError) p.err else p.accent
                Surface(
                    onClick = { data.dismiss() },
                    modifier = Modifier.padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(RiftRadius.Pill),
                    color = bgColor,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                        Text(msg, color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 3)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReconnectBanner(
    p: RpPalette,
    modifier: Modifier = Modifier,
    onReconnect: () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RiftRadius.Card),
        color = p.warn.copy(alpha = if (p.isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, p.warn.copy(alpha = 0.42f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Настройки изменены — переподключите VPN",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = p.ink,
                modifier = Modifier.weight(1f)
            )
            PillBtn(p = p, text = "Переподключить", primary = true, onClick = onReconnect)
        }
    }
}

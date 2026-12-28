package com.rift.android.ui.screens

import android.net.Uri
import android.provider.Settings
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

import com.rift.android.ui.*
import com.rift.android.ui.components.*

@Composable
internal fun SettingsScreen(
    p: RpPalette,
    state: AppState,
    availableUpdate: Updater.UpdateInfo?,
    onUpdateInfo: (Updater.UpdateInfo) -> Unit,
    repository: AppRepository,
    onImportFull: () -> Unit,
    onExportFull: () -> Unit,
    onChangeLauncherIcon: (String) -> Unit,
    onConfigChangedWhileConnected: () -> Unit = {},
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updating by remember { mutableStateOf(false) }
    var updateModalVersion by remember { mutableStateOf<String?>(null) }
    var updateProgress by remember { mutableStateOf(Updater.DownloadProgress()) }
    var pendingApk by remember { mutableStateOf<java.io.File?>(null) }
    var pendingApkVersion by remember { mutableStateOf<String?>(null) }
    val reducedMotion = RiftGlobeConfig.isReducedMotion(context)
    var openSection by rememberSaveable { mutableStateOf("") }
    val privateDnsHostname = remember {
        runCatching {
            val mode = Settings.Global.getString(context.contentResolver, "private_dns_mode")
            if (mode.equals("hostname", ignoreCase = true)) {
                Settings.Global.getString(context.contentResolver, "private_dns_specifier").orEmpty()
            } else null
        }.getOrNull()
    }

    @Composable
    fun AccordionCard(
        key: String,
        title: String,
        subtitle: String,
        icon: @Composable (Color) -> Unit,
        content: @Composable ColumnScope.() -> Unit
    ) {
        val isOpen = openSection == key
        val chevronRot by animateFloatAsState(
            targetValue = if (isOpen) 180f else 0f,
            animationSpec = tween(if (reducedMotion) 0 else 180),
            label = "acc_chev_$key"
        )
        Surface(
            shape = RoundedCornerShape(RiftRadius.Panel),
            color = p.card,
            border = BorderStroke(1.dp, p.line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { openSection = if (isOpen) "" else key }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(RiftRadius.Small))
                            .background(if (isOpen) p.elevated else p.input)
                            .border(1.dp, p.line, RoundedCornerShape(RiftRadius.Small)),
                        contentAlignment = Alignment.Center
                    ) {
                        icon(if (isOpen) p.ink else p.muted)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CipherRevealText(text = title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.ink, durationMs = 220L)
                        CipherRevealText(text = subtitle, fontSize = 12.sp, color = p.secondary, durationMs = 240L, delayMs = 25L)
                    }
                    Icon(
                        Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = if (isOpen) p.ink else p.muted,
                        modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = chevronRot }
                    )
                }
                AnimatedVisibility(
                    visible = isOpen,
                    enter = expandVertically(tween(if (reducedMotion) 0 else 200)) + fadeIn(tween(if (reducedMotion) 0 else 150)),
                    exit = shrinkVertically(tween(if (reducedMotion) 0 else 180)) + fadeOut(tween(if (reducedMotion) 0 else 120))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.dp, Color.Transparent)
                    ) {
                        HorizontalDivider(color = p.lineSubtle)
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            content = content
                        )
                    }
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = LocalBottomBarPadding.current + 16.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(RiftRadius.Panel),
                color = p.card,
                border = BorderStroke(1.dp, p.line),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f).clickable { Updater.openGithub(context) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CipherRevealText(text = "Обновление", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = p.ink, durationMs = 200L)
                        CipherRevealText(
                            text = when {
                                updating -> "Проверка…"
                                availableUpdate?.available == true -> "Доступна версия v${availableUpdate.latestVersion}"
                                else -> "Текущая версия v${Updater.CURRENT_VERSION}"
                            },
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (availableUpdate?.available == true) p.accent else p.secondary,
                            durationMs = 240L,
                            delayMs = 25L
                        )
                        if (availableUpdate?.available == true) {
                            Text(
                                text = "Список изменений на GitHub →",
                                fontSize = 11.5.sp,
                                color = p.secondary
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            if (updating) return@Surface
                            scope.launch {
                                updating = true
                                try {
                                    // Always fetch releases/latest so multi-version jumps (e.g. v1.0.1.3 -> v1.0.1.5)
                                    // never download a stale cached release URL.
                                    val info = Updater.check()
                                    onUpdateInfo(info)
                                    if (info.available && info.downloadUrl.isNotEmpty()) {
                                        val existing = if (pendingApkVersion == info.latestVersion) {
                                            pendingApk?.takeIf { it.exists() }
                                        } else {
                                            pendingApk?.delete()
                                            pendingApk = null
                                            pendingApkVersion = null
                                            null
                                        }
                                        if (existing != null) {
                                            if (Updater.installApk(context, existing)) {
                                                updateModalVersion = null
                                            } else {
                                                updateModalVersion = info.latestVersion
                                                updateProgress = Updater.DownloadProgress(
                                                    stage = "permission",
                                                    percent = 100,
                                                    error = "Разрешите установку из этого источника и нажмите «Установить»"
                                                )
                                            }
                                            return@launch
                                        }
                                        updateModalVersion = info.latestVersion
                                        updateProgress = Updater.DownloadProgress(stage = "downloading", percent = 0)
                                        val apk = Updater.downloadAndVerify(context, info) { prog ->
                                            updateProgress = prog
                                        }
                                        pendingApk = apk
                                        pendingApkVersion = info.latestVersion
                                        if (Updater.installApk(context, apk)) {
                                            updateModalVersion = null
                                        } else {
                                            updateProgress = Updater.DownloadProgress(
                                                stage = "permission",
                                                downloaded = apk.length(),
                                                total = apk.length(),
                                                percent = 100,
                                                error = "Разрешите установку из этого источника и нажмите «Установить»"
                                            )
                                        }
                                    } else {
                                        onNotify("Установлена последняя версия v${info.currentVersion}")
                                    }
                                } catch (e: Exception) {
                                    if (updateModalVersion != null) {
                                        updateProgress = Updater.DownloadProgress(stage = "error", error = e.message ?: "Ошибка обновления")
                                    } else {
                                        onNotify("Ошибка: ${e.message}")
                                    }
                                } finally {
                                    updating = false
                                }
                            }
                        },
                        shape = RoundedCornerShape(RiftRadius.Control),
                        color = if (availableUpdate?.available == true) p.controlBg else p.elevated,
                        border = BorderStroke(1.dp, if (availableUpdate?.available == true) p.controlBg else p.lineStrong)
                    ) {
                        Text(
                            text = if (availableUpdate?.available == true) "Обновить" else "Проверить",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (availableUpdate?.available == true) p.controlFg else p.ink,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Accordion 1: Приложение и внешний вид
        item {
            val appSub = "${if (p.isDark) "Тёмная" else "Светлая"} · ${if (state.speedUnit == "bits") "Биты" else "Байты"}"
            AccordionCard(
                key = "app",
                title = "Приложение и внешний вид",
                subtitle = appSub,
                icon = { tint -> RiftSunIcon(tint = tint, size = 17.dp) }
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Тёмная тема", fontSize = 13.5.sp, color = p.ink)
                    Switch(
                        checked = p.isDark,
                        onCheckedChange = { dark ->
                            val nextIcon = if (dark) "dark" else "light"
                            repository.update { it.copy(theme = nextIcon, appIcon = nextIcon) }
                            onChangeLauncherIcon(nextIcon)
                        }
                    )
                }
                HorizontalDivider(color = p.lineSubtle)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Единицы скорости", fontSize = 13.5.sp, color = p.ink)
                    RiftSegmentedControl(
                        p = p,
                        options = listOf("bytes" to "Байты", "bits" to "Биты"),
                        selectedKey = state.speedUnit,
                        onSelect = { unitKey -> repository.update { it.copy(speedUnit = unitKey) } },
                        modifier = Modifier.width(156.dp)
                    )
                }
                HorizontalDivider(color = p.lineSubtle)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Анимация текста", fontSize = 13.5.sp, color = p.ink)
                    Switch(
                        checked = state.textAnimation,
                        onCheckedChange = { enabled ->
                            repository.update { it.copy(textAnimation = enabled) }
                            onNotify(if (enabled) "Анимация текста включена" else "Анимация текста отключена")
                        }
                    )
                }
                HorizontalDivider(color = p.lineSubtle)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Автообновление подписок", fontSize = 13.5.sp, color = p.ink, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    RiftDropdown(
                        p = p,
                        options = listOf(0 to "Выкл", 1 to "Каждые 1 ч", 3 to "Каждые 3 ч", 6 to "Каждые 6 ч", 12 to "Каждые 12 ч", 24 to "Каждые 24 ч"),
                        selected = state.subUpdateHours,
                        onSelect = { h ->
                            repository.update { it.copy(subUpdateHours = h) }
                            SubscriptionRefreshWorker.schedule(context, h)
                            onNotify(if (h == 0) "Автообновление выключено" else "Автообновление: каждые $h ч.")
                        },
                        modifier = Modifier.width(152.dp)
                    )
                }
            }
        }

        // Accordion 2: Сеть и TUN
        item {
            val netSub = "${if (state.mode == "proxy") "Всё через VPN" else "По правилам"} · ${state.pingMode.uppercase()}"
            AccordionCard(
                key = "net",
                title = "Сеть и TUN",
                subtitle = netSub,
                icon = { tint -> RiftHomeIcon(tint = tint, size = 17.dp) }
            ) {
                SettingInfoHeader(
                    p = p,
                    title = "Режим маршрутизации",
                    info = "«По правилам» направляет российские домены и выбранные приложения напрямую, а остальной трафик — через VPN. «Всё через VPN» пускает абсолютно весь трафик в туннель."
                )
                RiftSegmentedControl(
                    p = p,
                    options = listOf("rules" to "По правилам", "proxy" to "Всё через VPN"),
                    selectedKey = if (state.mode == "proxy") "proxy" else "rules",
                    onSelect = { m ->
                        repository.update { it.copy(mode = m) }
                        onConfigChangedWhileConnected()
                        onNotify("Режим: ${if (m == "proxy") "Всё через VPN" else "По правилам"}")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = p.lineSubtle)
                SettingInfoHeader(
                    p = p,
                    title = "Запасной сервер",
                    info = "Если основной сервер перестанет отвечать, Rift автоматически переключит трафик на запасной сервер без обрыва работы."
                )
                val fallbackCandidates = listOf("" to "Выключен") + state.profiles
                    .filter { it.id != state.activeProfileId }
                    .map { it.id to it.name }
                RiftDropdown(
                    p = p,
                    options = fallbackCandidates,
                    selected = if (fallbackCandidates.any { it.first == state.fallbackProfileId }) state.fallbackProfileId else "",
                    onSelect = { id ->
                        val label = fallbackCandidates.firstOrNull { it.first == id }?.second.orEmpty()
                        repository.update { it.copy(fallbackProfileId = id) }
                        onConfigChangedWhileConnected()
                        onNotify(if (id.isEmpty()) "Запасной сервер отключён" else "Запасной сервер: $label")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = p.lineSubtle)
                SettingInfoHeader(
                    p = p,
                    title = "Защищённый DNS (DoH / DoT)",
                    info = "Шифрует DNS-запросы через HTTPS или TLS, чтобы провайдер не видел, какие сайты вы открываете, и не мог подменить ответы."
                )
                val dnsOptions = listOf(
                    "auto" to "Авто (DoH)",
                    "cloudflare-doh" to "Cloudflare DoH",
                    "google-doh" to "Google DoH",
                    "quad9-doh" to "Quad9 DoH",
                    "adguard-doh" to "AdGuard DoH",
                    "cloudflare-dot" to "Cloudflare DoT",
                    "google-dot" to "Google DoT",
                    "udp" to "UDP (8.8.8.8)"
                )
                RiftDropdown(
                    p = p,
                    options = dnsOptions,
                    selected = state.secureDns,
                    onSelect = { key ->
                        val label = dnsOptions.firstOrNull { it.first == key }?.second ?: key
                        repository.update { it.copy(secureDns = key) }
                        onConfigChangedWhileConnected()
                        onNotify("DNS: $label")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (privateDnsHostname != null) {
                    Surface(
                        shape = RoundedCornerShape(RiftRadius.Small),
                        color = p.warn.copy(alpha = if (p.isDark) 0.14f else 0.10f),
                        border = BorderStroke(1.dp, p.warn.copy(alpha = 0.40f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val hostSuffix = if (privateDnsHostname.isNotBlank()) " ($privateDnsHostname)" else ""
                        Text(
                            text = "В системе включён Частный DNS$hostSuffix — он может обходить DNS-правила Rift и вызывать утечки. Для корректной маршрутизации переведите его в «Авто» или «Выкл» в настройках Android.",
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = p.ink,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }
                HorizontalDivider(color = p.lineSubtle)
                SettingInfoHeader(
                    p = p,
                    title = "TLS-отпечаток (uTLS)",
                    info = "Маскирует TLS-рукопожатие VPN под обычный браузер (Chrome, Firefox или Safari), снижая риск обнаружения системами DPI."
                )
                val utlsOptions = listOf(
                    "chrome" to "Chrome",
                    "firefox" to "Firefox",
                    "safari" to "Safari",
                    "off" to "Выкл"
                )
                RiftDropdown(
                    p = p,
                    options = utlsOptions,
                    selected = state.utlsFingerprint,
                    onSelect = { fpKey ->
                        val fpLabel = utlsOptions.firstOrNull { it.first == fpKey }?.second ?: fpKey
                        repository.update { it.copy(utlsFingerprint = fpKey) }
                        onConfigChangedWhileConnected()
                        onNotify("uTLS: $fpLabel")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.weight(1f)) {
                        SettingInfoHeader(
                            p = p,
                            title = "TLS Fragment",
                            info = "Разбивает первый TLS-пакет (ClientHello) на мелкие фрагменты для обхода фильтров DPI по SNI. Включайте, если сервер блокируется при подключении."
                        )
                    }
                    Switch(
                        checked = state.tlsFragment,
                        onCheckedChange = { enabled ->
                            repository.update { it.copy(tlsFragment = enabled) }
                            onConfigChangedWhileConnected()
                            onNotify(if (enabled) "TLS Fragment включён" else "TLS Fragment выключен")
                        }
                    )
                }
                HorizontalDivider(color = p.lineSubtle)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Метод замера пинга", fontSize = 13.5.sp, color = p.ink)
                        Text(
                            if (state.pingMode == "tcp") "Чистый 1-RTT TCPing до сервера" else "Warm HTTP 204 (unified-delay)",
                            fontSize = 11.5.sp,
                            color = p.muted
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    RiftSegmentedControl(
                        p = p,
                        options = listOf("tcp" to "TCP", "urltest" to "URL-test"),
                        selectedKey = state.pingMode,
                        onSelect = { mKey ->
                            repository.update { it.copy(pingMode = mKey) }
                            onNotify("Замер пинга: ${if (mKey == "tcp") "TCP" else "URL-test"}")
                        },
                        modifier = Modifier.width(164.dp)
                    )
                }
            }
        }

        // Accordion 4: Система и бэкап
        item {
            AccordionCard(
                key = "sys",
                title = "Система и бэкап",
                subtitle = "Резервная копия настроек и серверов",
                icon = { tint -> RiftShieldIcon(tint = tint, size = 17.dp) }
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillBtn(p, "Полный импорт", primary = true, modifier = Modifier.weight(1f), onClick = onImportFull)
                    PillBtn(p, "Полный экспорт", primary = false, modifier = Modifier.weight(1f), onClick = onExportFull)
                }
            }
        }
    }

    updateModalVersion?.let { ver ->
        val prog = updateProgress
        val canDismiss = prog.stage == "error" || prog.stage == "permission"
        val stageText = when (prog.stage) {
            "downloading" -> "Загрузка обновления"
            "verifying" -> "Проверка SHA-256"
            "installing" -> "Открытие установщика"
            "permission" -> "Требуется разрешение"
            else -> "Ошибка обновления"
        }
        val dotColor = when (prog.stage) {
            "installing" -> p.ok
            "error" -> p.err
            "permission" -> p.warn
            else -> p.accent
        }
        val fmtMb: (Long) -> String = { b -> String.format(java.util.Locale.US, "%.1f", b / (1024.0 * 1024.0)).replace('.', ',') }
        val bytesText = when {
            prog.total > 0L -> "${fmtMb(prog.downloaded)} / ${fmtMb(prog.total)} МБ"
            prog.downloaded > 0L -> "${fmtMb(prog.downloaded)} МБ"
            else -> "Подготовка"
        }

        androidx.compose.ui.window.Dialog(
            onDismissRequest = { if (canDismiss) updateModalVersion = null }
        ) {
            Surface(
                shape = RoundedCornerShape(RiftRadius.Panel),
                color = p.card,
                border = BorderStroke(1.dp, p.line),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Обновление Rift", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = p.ink)
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = p.elevated,
                            border = BorderStroke(1.dp, p.lineSubtle)
                        ) {
                            Text(
                                "v$ver",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                color = p.secondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(dotColor)
                        )
                        Text(stageText, fontSize = 13.sp, color = p.secondary)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(p.elevated)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((prog.percent / 100f).coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(dotColor)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(bytesText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = p.muted)
                        Text("${prog.percent}%", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = p.muted)
                    }

                    if (prog.error.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Control),
                            color = (if (prog.stage == "permission") p.warn else p.err).copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, (if (prog.stage == "permission") p.warn else p.err).copy(alpha = 0.28f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                prog.error,
                                fontSize = 12.5.sp,
                                color = if (prog.stage == "permission") p.warn else p.err,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    if (canDismiss) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                        ) {
                            PillBtn(p, "Закрыть") { updateModalVersion = null }
                            if (prog.stage == "permission" && pendingApk?.exists() == true) {
                                PillBtn(p, "Установить", primary = true) {
                                    val apk = pendingApk ?: return@PillBtn
                                    if (Updater.installApk(context, apk)) {
                                        updateModalVersion = null
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingInfoHeader(
    p: RpPalette,
    title: String,
    info: String
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, fontSize = 13.5.sp, color = p.ink)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = "Подробнее: $title"
                        role = Role.Button
                    }
                    .clickable { expanded = !expanded },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (expanded) p.elevated else p.input,
                    border = BorderStroke(1.dp, if (expanded) p.accent else p.lineStrong),
                    modifier = Modifier.size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "i",
                            fontSize = 11.5.sp,
                            lineHeight = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (expanded) p.ink else p.secondary,
                            style = androidx.compose.ui.text.TextStyle(
                                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)
                            )
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(160)) + fadeIn(tween(140)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(120))
        ) {
            Surface(
                shape = RoundedCornerShape(RiftRadius.Small),
                color = p.page,
                border = BorderStroke(1.dp, p.lineSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = info,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = p.secondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}

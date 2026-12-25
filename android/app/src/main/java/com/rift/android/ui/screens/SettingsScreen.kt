package com.rift.android.ui.screens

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
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updating by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(-1) }
    val reducedMotion = RiftGlobeConfig.isReducedMotion(context)
    var openSection by rememberSaveable { mutableStateOf("") }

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
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(RiftRadius.Small))
                            .background(if (isOpen) p.navActiveBg else p.panel),
                        contentAlignment = Alignment.Center
                    ) {
                        icon(if (isOpen) p.navActiveInk else p.secondary)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CipherRevealText(text = title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = p.ink, durationMs = 220L)
                        CipherRevealText(text = subtitle, fontSize = 11.5.sp, color = p.secondary, durationMs = 240L, delayMs = 25L)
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
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = LocalBottomBarPadding.current + 16.dp)
    ) {
        // Standalone top Update card (1:1 with AI Studio screenshot 3)
        item {
            Surface(
                shape = RoundedCornerShape(RiftRadius.Panel),
                color = p.card,
                border = BorderStroke(1.dp, p.line),
                modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f).clickable { Updater.openGithub(context) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CipherRevealText(text = "Обновление", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.ink, durationMs = 200L)
                        CipherRevealText(
                            text = when {
                                updating && downloadProgress in 0..100 -> "Скачивание… $downloadProgress%"
                                updating -> "Проверка…"
                                availableUpdate?.available == true -> "Доступна версия v${availableUpdate.latestVersion}"
                                else -> "Текущая версия v${Updater.CURRENT_VERSION}"
                            },
                            fontSize = 11.5.sp,
                            color = if (availableUpdate?.available == true) p.accent else p.secondary,
                            durationMs = 240L,
                            delayMs = 25L
                        )
                    }
                    Surface(
                        onClick = {
                            if (updating) return@Surface
                            scope.launch {
                                updating = true
                                downloadProgress = -1
                                try {
                                    val info = if (availableUpdate?.available == true) availableUpdate else Updater.check()
                                    onUpdateInfo(info)
                                    if (info.available && info.downloadUrl.isNotEmpty()) {
                                        onNotify("Открываю загрузку v${info.latestVersion}…")
                                        Updater.openUpdate(context, info.downloadUrl)
                                    } else {
                                        onNotify("Установлена последняя версия v${info.currentVersion}")
                                    }
                                } catch (e: Exception) {
                                    onNotify("Ошибка: ${e.message}")
                                } finally {
                                    updating = false
                                    downloadProgress = -1
                                }
                            }
                        },
                        shape = RoundedCornerShape(RiftRadius.Control),
                        color = if (availableUpdate?.available == true) p.navActiveBg else p.elevated,
                        border = BorderStroke(1.dp, if (availableUpdate?.available == true) p.navActiveBorder else p.lineStrong)
                    ) {
                        Text(
                            text = if (availableUpdate?.available == true) "Обновить" else "Проверить",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (availableUpdate?.available == true) p.navActiveInk else p.ink,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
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
                    Surface(shape = RoundedCornerShape(RiftRadius.Control), color = p.panel, border = BorderStroke(1.dp, p.line)) {
                        Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf("bytes" to "Байты", "bits" to "Биты").forEach { (unitKey, unitLabel) ->
                                val active = state.speedUnit == unitKey
                                Surface(
                                    onClick = { repository.update { it.copy(speedUnit = unitKey) } },
                                    shape = RoundedCornerShape(RiftRadius.Small),
                                    color = if (active) p.navActiveBg else Color.Transparent,
                                    border = if (active) BorderStroke(1.dp, p.navActiveBorder) else null
                                ) {
                                    Text(
                                        unitLabel,
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) p.navActiveInk else p.muted,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = p.lineSubtle)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Автообновление подписок", fontSize = 13.5.sp, color = p.ink)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Выкл", 1 to "1 ч", 3 to "3 ч", 6 to "6 ч", 12 to "12 ч", 24 to "24 ч").forEach { (h, label) ->
                            val sel = state.subUpdateHours == h
                            Surface(
                                onClick = {
                                    repository.update { it.copy(subUpdateHours = h) }
                                    SubscriptionRefreshWorker.schedule(context, h)
                                    onNotify(if (h == 0) "Автообновление выключено" else "Автообновление: каждые $h ч.")
                                },
                                shape = RoundedCornerShape(RiftRadius.Pill),
                                color = if (sel) p.navActiveBg else p.panel,
                                border = BorderStroke(1.dp, if (sel) p.navActiveBorder else p.line)
                            ) {
                                Text(label, fontSize = 12.sp, color = if (sel) p.navActiveInk else p.ink, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }
        }

        // Accordion 2: Сеть и TUN
        item {
            val netSub = "${if (state.mode == "proxy") "Всё через VPN" else "Системный VPN (TUN)"} · ${state.pingMode.uppercase()}"
            AccordionCard(
                key = "net",
                title = "Сеть и TUN",
                subtitle = netSub,
                icon = { tint -> RiftHomeIcon(tint = tint, size = 17.dp) }
            ) {
                Text("Режим маршрутизации", fontSize = 13.5.sp, color = p.ink)
                RiftSegmentedControl(
                    p = p,
                    options = listOf("rules" to "По правилам", "proxy" to "Всё через VPN"),
                    selectedKey = if (state.mode == "proxy") "proxy" else "rules",
                    onSelect = { m ->
                        repository.update { it.copy(mode = m) }
                        onNotify("Режим: ${if (m == "proxy") "Всё через VPN" else "По правилам"}")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = p.lineSubtle)
                Text("Запасной сервер (при сбое основного)", fontSize = 13.5.sp, color = p.ink)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val candidates = listOf("" to "Выключен") + state.profiles
                        .filter { it.id != state.activeProfileId }
                        .map { it.id to it.name }
                    candidates.forEach { (id, label) ->
                        val sel = state.fallbackProfileId == id
                        Surface(
                            onClick = {
                                repository.update { it.copy(fallbackProfileId = id) }
                                onNotify(if (id.isEmpty()) "Запасной сервер отключён" else "Запасной сервер: $label")
                            },
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = if (sel) p.navActiveBg else p.panel,
                            border = BorderStroke(1.dp, if (sel) p.navActiveBorder else p.line)
                        ) {
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (sel) p.navActiveInk else p.ink,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(color = p.lineSubtle)
                Text("Защищённый DNS (DoH / DoT)", fontSize = 13.5.sp, color = p.ink)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "auto" to "Авто (DoH)",
                        "cloudflare-doh" to "Cloudflare DoH",
                        "google-doh" to "Google DoH",
                        "quad9-doh" to "Quad9 DoH",
                        "adguard-doh" to "AdGuard DoH",
                        "cloudflare-dot" to "Cloudflare DoT",
                        "google-dot" to "Google DoT",
                        "udp" to "UDP (8.8.8.8)"
                    ).forEach { (key, label) ->
                        val sel = state.secureDns == key
                        Surface(
                            onClick = {
                                repository.update { it.copy(secureDns = key) }
                                onNotify("DNS: $label (переподключите VPN)")
                            },
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = if (sel) p.navActiveBg else p.panel,
                            border = BorderStroke(1.dp, if (sel) p.navActiveBorder else p.line)
                        ) {
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (sel) p.navActiveInk else p.ink,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(color = p.lineSubtle)
                Text("TLS-отпечаток (uTLS)", fontSize = 13.5.sp, color = p.ink)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "chrome" to "Chrome",
                        "firefox" to "Firefox",
                        "safari" to "Safari",
                        "off" to "Выкл"
                    ).forEach { (fpKey, fpLabel) ->
                        val sel = state.utlsFingerprint == fpKey
                        Surface(
                            onClick = {
                                repository.update { it.copy(utlsFingerprint = fpKey) }
                                onNotify("uTLS: $fpLabel (переподключите VPN)")
                            },
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = if (sel) p.navActiveBg else p.panel,
                            border = BorderStroke(1.dp, if (sel) p.navActiveBorder else p.line)
                        ) {
                            Text(
                                fpLabel,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (sel) p.navActiveInk else p.ink,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("TLS Fragment", fontSize = 13.5.sp, color = p.ink)
                        Text("Фрагментация ClientHello для обхода DPI", fontSize = 11.5.sp, color = p.muted)
                    }
                    Switch(
                        checked = state.tlsFragment,
                        onCheckedChange = { enabled ->
                            repository.update { it.copy(tlsFragment = enabled) }
                            onNotify(if (enabled) "TLS Fragment включён (переподключите VPN)" else "TLS Fragment выключен")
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
                    Surface(shape = RoundedCornerShape(RiftRadius.Control), color = p.panel, border = BorderStroke(1.dp, p.line)) {
                        Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf("tcp" to "TCP", "urltest" to "URL-test").forEach { (mKey, mLabel) ->
                                val active = state.pingMode == mKey
                                Surface(
                                    onClick = {
                                        repository.update { it.copy(pingMode = mKey) }
                                        onNotify("Замер пинга: $mLabel")
                                    },
                                    shape = RoundedCornerShape(RiftRadius.Small),
                                    color = if (active) p.navActiveBg else Color.Transparent,
                                    border = if (active) BorderStroke(1.dp, p.navActiveBorder) else null
                                ) {
                                    Text(
                                        mLabel,
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) p.navActiveInk else p.muted,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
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
}

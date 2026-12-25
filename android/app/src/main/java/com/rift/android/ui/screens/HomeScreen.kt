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
internal fun HomeScreen(
    p: RpPalette,
    state: AppState,
    runtime: RuntimeState,
    geoMap: Map<String, AppRepository.GeoInfo>,
    pings: Map<String, String>,
    isWide: Boolean,
    repository: AppRepository? = null,
    onToggleConnect: () -> Unit,
    onSelectMode: (String) -> Unit,
    onOpenServers: () -> Unit
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !inPreview && RiftGlobeConfig.isReducedMotion(context)

    val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
    LaunchedEffect(active?.server) {
        active?.server?.let { repository?.ensureGeo(it) }
    }
    val geo = active?.server?.let { geoMap[it] }
    val homeGeo = geoMap["__home__"]
    val activePingText = active?.id?.let { pings[it] }?.takeIf { it.isNotBlank() && it != "…" && it != "ошибка" } ?: ""

    val idleNodes = remember(state.profiles, geoMap, pings, active?.id) {
        val grouped = linkedMapOf<String, GlobeNode>()
        for (prof in state.profiles) {
            val g = geoMap[prof.server] ?: continue
            val code = g.countryCode.uppercase()
            val key = code.ifEmpty { "${(g.lat / 2).toInt()}_${(g.lon / 2).toInt()}" }
            val raw = pings[prof.id] ?: ""
            val ms = raw.substringBefore(" ").toIntOrNull() ?: 0
            val isSel = prof.id == active?.id
            val prev = grouped[key]
            val better = prev == null || (isSel && !prev.selected) || (!prev.selected && ms > 0 && (prev.pingMs <= 0 || ms < prev.pingMs))
            if (better) {
                grouped[key] = GlobeNode(
                    code = resolveNodeCountryCode(prof.name, code).ifEmpty { prof.name.take(3).uppercase() },
                    country = shortCountryName(g.country),
                    label = stripLeadingFlag(prof.name),
                    lat = g.lat,
                    lon = g.lon,
                    pingText = if (ms > 0) "$ms мс" else "",
                    pingMs = ms,
                    selected = isSel || (prev?.selected == true)
                )
            }
        }
        // Selected node first so its pill is always placed first and never hidden by a neighbor
        grouped.values.sortedByDescending { it.selected }
    }

    val secondaryNodes = remember(runtime.connected, state.mode, state.routing, state.profiles, geoMap, active?.id) {
        if (!runtime.connected || state.mode != "rules") emptyList()
        else {
            val seen = mutableSetOf(active?.id ?: "")
            buildList {
                for (grp in state.routing.groups) {
                    if (!grp.enabled) continue
                    val pol = grp.policy.trim()
                    if (pol.isEmpty() || pol.uppercase() in setOf("DIRECT", "PROXY", "REJECT", "REJECT-DROP")) continue
                    val target = state.profiles.find { it.id == pol || it.name == pol } ?: continue
                    if (!seen.add(target.id)) continue
                    val tg = geoMap[target.server] ?: continue
                    add(GlobeNode(tg.countryCode, tg.country, target.name, tg.lat, tg.lon))
                }
            }
        }
    }

    var powerTransitioning by remember { mutableStateOf(false) }
    val isTransitioning = runtime.connecting || powerTransitioning
    val isConnectedVisual = runtime.connected && !powerTransitioning

    val pulseTransition = rememberInfiniteTransition(label = "rift_power_pulse")
    val pulsePhase by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(RiftGlobeConfig.POWER_PULSE_MS, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rift_power_pulse_phase"
    )

    val displayGeo = if (runtime.connected) geo else homeGeo
    val coordLabel = if (displayGeo != null) {
        val ns = if (displayGeo.lat >= 0) "N" else "S"
        val ew = if (displayGeo.lon >= 0) "E" else "W"
        String.format(Locale.US, "%.2f° %s, %.2f° %s", abs(displayGeo.lat), ns, abs(displayGeo.lon), ew)
    } else ""

    val statusDotColor = when {
        isTransitioning -> p.warn
        runtime.connected -> p.ok
        else -> p.muted
    }
    val statusBadgeText = when {
        isTransitioning -> if (runtime.connected) "Отключение…" else "Подключение…"
        runtime.connected && runtime.fallbackActive -> {
            if (runtime.activeNodeName.isNotBlank()) "Запасной · ${runtime.activeNodeName}" else "Туннель активен · Запасной"
        }
        runtime.connected -> "Туннель активен"
        else -> {
            val hc = shortCountryName(homeGeo?.country ?: "")
            if (hc.isNotBlank()) "Отключено · $hc" else "Отключено"
        }
    }

    val stageCard: @Composable (Modifier) -> Unit = { mod ->
        Surface(
            modifier = mod,
            shape = RoundedCornerShape(RiftRadius.Panel),
            color = p.stage,
            border = BorderStroke(1.dp, p.line)
        ) {
            Box(Modifier.fillMaxSize()) {
                RealWorldGlobe(
                    connected = runtime.connected,
                    dark = p.isDark,
                    countryCode = resolveNodeCountryCode(active?.name ?: "", geo?.countryCode),
                    countryName = shortCountryName(geo?.country ?: ""),
                    targetLat = geo?.lat ?: 50.1,
                    targetLon = geo?.lon ?: 14.4,
                    homeCountryCode = homeGeo?.countryCode ?: "",
                    homeCountryName = shortCountryName(homeGeo?.country ?: ""),
                    homeLat = homeGeo?.lat ?: 55.75,
                    homeLon = homeGeo?.lon ?: 37.62,
                    activePingText = activePingText,
                    idleNodes = idleNodes,
                    secondaryNodes = secondaryNodes,
                    interactive = true,
                    modifier = Modifier.fillMaxSize()
                )

                // Top overlay Row: status pill (left, shrinks with ellipsis) + coords pill (right) — zero overlap on 360dp
                val animDotColor by animateColorAsState(statusDotColor, tween(if (reducedMotion) 0 else 220), label = "stage_dot")
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(animDotColor))
                                CipherRevealText(
                                    text = statusBadgeText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.ink,
                                    durationMs = 220L
                                )
                            }
                        }
                    }

                    if (coordLabel.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            CipherRevealText(
                                text = coordLabel,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.secondary,
                                tabularNums = true,
                                durationMs = 240L,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // Bottom full-width node capsule (1:1 with AI Studio mockup: DE  Frankfurt VLESS  Франкфурт, Германия · VLESS)
                val activeNodeCode = remember(active, geo) {
                    if (active == null) "" else resolveNodeCountryCode(active.name, geo?.countryCode)
                }
                val activeDisplayTitle = remember(active) {
                    if (active == null) "Выберите сервер"
                    else stripLeadingFlag(active.name).ifBlank { active.name }
                }
                val activeMetaText = remember(active, geo) {
                    if (active == null) ""
                    else {
                        val loc = buildList {
                            if (!geo?.city.isNullOrBlank()) add(geo!!.city)
                            val c = shortCountryName(geo?.country ?: "")
                            if (c.isNotBlank() && c != geo?.city) add(c)
                        }.joinToString(", ")
                        if (loc.isNotBlank()) "$loc · ${active.shortProto}" else active.shortProto
                    }
                }
                Surface(
                    onClick = onOpenServers,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp),
                    shape = RoundedCornerShape(RiftRadius.Pill),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        if (activeNodeCode.length == 2) {
                            Text(
                                text = activeNodeCode,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.secondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        CipherRevealText(
                            text = activeDisplayTitle,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.ink,
                            durationMs = 200L,
                            animateOnMount = false
                        )
                        if (activeMetaText.isNotBlank()) {
                            Text(
                                text = activeMetaText,
                                fontSize = 11.sp,
                                color = p.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    // Bottom 3-slot instrument row (1:1 with AI Studio mobile mockup):
    // [ ЗАГРУЗКА card (1fr) | 56dp Circular Power Button (64dp slot) | ВЫГРУЗКА card (1fr) ]
    val controlsPanel: @Composable (Modifier) -> Unit = { mod ->
        val powerInteraction = remember { MutableInteractionSource() }
        val powerPressed by powerInteraction.collectIsPressedAsState()
        val powerScale by animateFloatAsState(
            targetValue = if (powerPressed) 0.93f else 1f,
            animationSpec = tween(if (reducedMotion) 0 else 110),
            label = "rift_power_scale"
        )
        val ringColor by animateColorAsState(
            targetValue = when {
                isTransitioning -> p.warn
                isConnectedVisual -> p.ok
                else -> p.lineStrong
            },
            animationSpec = tween(if (reducedMotion) 0 else 200),
            label = "rift_ring_color"
        )
        val iconTint by animateColorAsState(
            targetValue = when {
                isTransitioning -> p.warn
                isConnectedVisual -> if (p.isDark) Color(0xFF4ADE80) else p.ok
                else -> p.ink
            },
            animationSpec = tween(if (reducedMotion) 0 else 200),
            label = "rift_power_icon_tint"
        )
        val triggerToggle = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (!reducedMotion) {
                powerTransitioning = true
                scope.launch {
                    delay(RiftGlobeConfig.POWER_TRANSITION_MS)
                    powerTransitioning = false
                }
            }
            onToggleConnect()
        }
        val (downNum, downUnit) = formatSpeedParts(runtime.downMbps, state.speedUnit)
        val (upNum, upUnit) = formatSpeedParts(runtime.upMbps, state.speedUnit)

        Row(
            modifier = mod.height(74.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: ЗАГРУЗКА (68dp, vertically centered with 72dp Power button)
            Surface(
                modifier = Modifier.weight(1f).height(68.dp),
                shape = RoundedCornerShape(RiftRadius.Card),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                ) {
                    CipherRevealText(
                        text = "ЗАГРУЗКА",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.45.sp,
                        color = p.muted,
                        durationMs = 380L
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("↓", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = p.ok)
                        RiftAnimatedNumberText(
                            text = downNum,
                            color = p.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(downUnit, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = p.muted, maxLines = 1)
                }
            }

            // Center: Larger 72dp Circular Power Button (aligned to the exact center of speed cards)
            Box(
                modifier = Modifier.width(76.dp).fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .graphicsLayer { scaleX = powerScale; scaleY = powerScale }
                        .drawBehind {
                            val baseR = size.minDimension * 0.5f
                            if (isTransitioning && !reducedMotion) {
                                val expand = pulsePhase * 10.dp.toPx()
                                val pulseAlpha = (1f - pulsePhase) * 0.65f
                                drawCircle(
                                    color = p.warn.copy(alpha = pulseAlpha),
                                    radius = baseR + expand,
                                    center = center,
                                    style = Stroke(width = 2.2.dp.toPx())
                                )
                            } else if (isConnectedVisual) {
                                drawCircle(
                                    color = p.ok.copy(alpha = 0.18f),
                                    radius = baseR - 3.5.dp.toPx(),
                                    center = center,
                                    style = Stroke(width = 3.5.dp.toPx())
                                )
                            }
                        }
                        .clip(CircleShape)
                        .background(p.card)
                        .border(2.2.dp, ringColor, CircleShape)
                        .clickable(
                            interactionSource = powerInteraction,
                            indication = null,
                            onClick = triggerToggle
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    RiftPowerIcon(tint = iconTint, size = 28.dp)
                }
            }

            // Right: ВЫГРУЗКА (68dp, vertically centered with 72dp Power button)
            Surface(
                modifier = Modifier.weight(1f).height(68.dp),
                shape = RoundedCornerShape(RiftRadius.Card),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                ) {
                    CipherRevealText(
                        text = "ВЫГРУЗКА",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.45.sp,
                        color = p.muted,
                        durationMs = 380L,
                        delayMs = 30L
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("↑", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = p.accent)
                        RiftAnimatedNumberText(
                            text = upNum,
                            color = p.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(upUnit, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = p.muted, maxLines = 1)
                }
            }
        }
    }

    if (isWide) {
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            stageCard(Modifier.weight(1f).fillMaxHeight())
            controlsPanel(Modifier.width(340.dp))
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 4.dp)
        ) {
            stageCard(Modifier.weight(0.74f).fillMaxWidth().heightIn(min = 240.dp))
            Box(
                modifier = Modifier.weight(0.26f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                controlsPanel(Modifier.fillMaxWidth())
            }
        }
    }
}

@Preview(name = "Home — Connected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF090B0F)
@Composable
fun HomeScreenConnectedPreview() {
    HomeScreenPreviewContent(connected = true)
}

@Preview(name = "Home — Disconnected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF090B0F)
@Composable
fun HomeScreenDisconnectedPreview() {
    HomeScreenPreviewContent(connected = false)
}

@Composable
private fun HomeScreenPreviewContent(connected: Boolean) {
    val p = rpPalette(true)
    val sampleProfile = Profile(
        id = "preview-de",
        name = "Frankfurt VLESS",
        type = "vless",
        server = "2.26.11.33",
        serverPort = 443,
        outboundJson = "{}"
    )
    val sampleState = AppState(
        profiles = listOf(sampleProfile),
        activeProfileId = sampleProfile.id,
        mode = "rules",
        theme = "dark"
    )
    val sampleRuntime = RuntimeState(
        connected = connected,
        startedAtMs = if (connected) System.currentTimeMillis() - 10_000L else 0L
    )
    val sampleGeo = mapOf(
        "2.26.11.33" to AppRepository.GeoInfo("Германия", "DE", "Frankfurt", 51.16, 10.45),
        "__home__" to AppRepository.GeoInfo("Россия", "RU", "Москва", 55.75, 37.62)
    )
    RiftTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize().background(p.page)) {
            HomeScreen(
                p = p,
                state = sampleState,
                runtime = sampleRuntime,
                geoMap = sampleGeo,
                pings = mapOf(sampleProfile.id to "116 мс"),
                isWide = false,
                repository = null,
                onToggleConnect = {},
                onSelectMode = {},
                onOpenServers = {}
            )
        }
    }
}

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
import androidx.compose.ui.platform.LocalClipboardManager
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
internal fun ServersScreen(
    p: RpPalette,
    state: AppState,
    pings: Map<String, String>,
    geoMap: Map<String, AppRepository.GeoInfo>,
    addTrigger: Int,
    repository: AppRepository,
    onSelectProfile: (Profile) -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = RiftGlobeConfig.isReducedMotion(context)
    val scope = rememberCoroutineScope()
    var showAddModal by remember { mutableStateOf(false) }
    var renameProfileTarget by remember { mutableStateOf<Profile?>(null) }
    var renameSubTarget by remember { mutableStateOf<Subscription?>(null) }
    var deleteProfileTarget by remember { mutableStateOf<Profile?>(null) }
    var deleteSubTarget by remember { mutableStateOf<Subscription?>(null) }
    var collapsedSubs by remember { mutableStateOf(setOf<String>()) }
    var refreshingSubs by remember { mutableStateOf(setOf<String>()) }
    var search by remember { mutableStateOf("") }

    var lastAddTrigger by remember { mutableIntStateOf(addTrigger) }
    LaunchedEffect(addTrigger) {
        if (addTrigger != lastAddTrigger) {
            lastAddTrigger = addTrigger
            showAddModal = true
        }
    }

    val query = search.trim().lowercase()
    fun matchesQuery(prof: Profile): Boolean {
        if (query.isEmpty()) return true
        val g = geoMap[prof.server]
        return prof.name.lowercase().contains(query) ||
            prof.server.lowercase().contains(query) ||
            prof.shortProto.lowercase().contains(query) ||
            (g?.country?.lowercase()?.contains(query) == true) ||
            (g?.city?.lowercase()?.contains(query) == true)
    }

    val locals = state.profiles.filter { it.source.isEmpty() && matchesQuery(it) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp + LocalBottomBarPadding.current)
        ) {
            if (state.profiles.isNotEmpty()) {
                item(key = "server-search") {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Поиск сервера…", fontSize = 13.sp) },
                        singleLine = true,
                        colors = rpFieldColors(p),
                        shape = RoundedCornerShape(RiftRadius.Control),
                        trailingIcon = if (search.isNotEmpty()) {
                            {
                                IconButton(onClick = { search = "" }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.Close, "Очистить поиск", tint = p.muted, modifier = Modifier.size(16.dp))
                                }
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                    )
                }
            }
            if (locals.isNotEmpty()) {
                item(key = "locals-header") {
                    CipherRevealText(
                        text = "Локальные (${locals.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.muted,
                        durationMs = 340L,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                    )
                }
                items(locals.indices.toList(), key = { locals[it].id }) { idx ->
                    val prof = locals[idx]
                    ServerRow(
                        p = p,
                        profile = prof,
                        geo = geoMap[prof.server],
                        selected = prof.id == state.activeProfileId,
                        ping = pings[prof.id] ?: "пинг",
                        cascadeDelayMs = (idx.coerceAtMost(8) * 30L),
                        onClick = { onSelectProfile(prof) },
                        onPing = { scope.launch { repository.pingProfile(prof) } },
                        onRename = { renameProfileTarget = prof },
                        onDelete = { deleteProfileTarget = prof }
                    )
                }
            }

            state.subscriptions.forEach { sub ->
                val subProfiles = state.profiles.filter { it.source == sub.id && matchesQuery(it) }
                if (query.isNotEmpty() && subProfiles.isEmpty()) return@forEach
                val isCollapsed = query.isEmpty() && sub.id in collapsedSubs
                val isRefreshing = sub.id in refreshingSubs
                item(key = "sub-head-${sub.id}") {
                    val chevronRot by animateFloatAsState(
                        targetValue = if (isCollapsed) -90f else 0f,
                        animationSpec = tween(if (reducedMotion) 0 else 180),
                        label = "sub_chev_${sub.id}"
                    )
                    Surface(
                        shape = RoundedCornerShape(RiftRadius.Card),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        val usageInfo = remember(sub.usage) { parseSubscriptionUsage(sub.usage) }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(0.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            collapsedSubs = if (isCollapsed) collapsedSubs - sub.id else collapsedSubs + sub.id
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.ArrowDropDown,
                                        contentDescription = if (isCollapsed) "Развернуть подписку" else "Свернуть подписку",
                                        modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = chevronRot },
                                        tint = p.secondary
                                    )
                                    CipherRevealText(
                                        text = "${sub.name} (${subProfiles.size})",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = p.ink,
                                        durationMs = 400L
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        collapsedSubs = collapsedSubs - sub.id
                                        scope.launch { subProfiles.forEach { launch { repository.pingProfile(it) } } }
                                    },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(Icons.Outlined.Bolt, "Пинговать серверы подписки", Modifier.size(16.dp), tint = p.muted)
                                }
                                IconButton(onClick = { renameSubTarget = sub }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.Edit, "Переименовать подписку", Modifier.size(15.dp), tint = p.muted)
                                }
                                IconButton(
                                    enabled = !isRefreshing,
                                    onClick = {
                                        if (sub.id in refreshingSubs) return@IconButton
                                        refreshingSubs = refreshingSubs + sub.id
                                        scope.launch {
                                            try {
                                                runCatching { repository.refreshSubscription(sub.id) }
                                                    .onSuccess { (n, c) -> onNotify("Подписка «$n» обновлена · серверов: $c") }
                                                    .onFailure { onNotify("Ошибка обновления: ${it.message}") }
                                            } finally {
                                                refreshingSubs = refreshingSubs - sub.id
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    if (isRefreshing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 1.8.dp,
                                            color = p.accent
                                        )
                                    } else {
                                        Icon(Icons.Outlined.Refresh, "Обновить подписку", Modifier.size(16.dp), tint = p.muted)
                                    }
                                }
                                IconButton(onClick = { deleteSubTarget = sub }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.Close, "Удалить подписку", Modifier.size(16.dp), tint = p.muted)
                                }
                            }
                            if (usageInfo != null) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = usageInfo.trafficText,
                                            fontSize = 11.5.sp,
                                            color = p.muted
                                        )
                                        if (usageInfo.expireText.isNotEmpty()) {
                                            Text(
                                                text = usageInfo.expireText,
                                                fontSize = 11.5.sp,
                                                color = when {
                                                    usageInfo.expired -> p.err
                                                    usageInfo.expiringSoon -> p.warn
                                                    else -> p.muted
                                                }
                                            )
                                        }
                                    }
                                    if (usageInfo.progress >= 0f) {
                                        val barColor = when {
                                            usageInfo.progress >= 0.95f -> p.err
                                            usageInfo.progress >= 0.80f -> p.warn
                                            else -> p.accent
                                        }
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(3.dp)
                                                .clip(CircleShape)
                                                .background(p.elevated)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(usageInfo.progress)
                                                    .fillMaxHeight()
                                                    .clip(CircleShape)
                                                    .background(barColor)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!isCollapsed) {
                    items(subProfiles.indices.toList(), key = { subProfiles[it].id }) { idx ->
                        val prof = subProfiles[idx]
                        ServerRow(
                            p = p,
                            profile = prof,
                            geo = geoMap[prof.server],
                            selected = prof.id == state.activeProfileId,
                            ping = pings[prof.id] ?: "пинг",
                            cascadeDelayMs = (idx.coerceAtMost(8) * 30L),
                            onClick = { onSelectProfile(prof) },
                            onPing = { scope.launch { repository.pingProfile(prof) } },
                            onRename = { renameProfileTarget = prof },
                            onDelete = { deleteProfileTarget = prof }
                        )
                    }
                }
            }

            if (query.isNotEmpty() && locals.isEmpty() && state.subscriptions.none { s -> state.profiles.any { it.source == s.id && matchesQuery(it) } }) {
                item {
                    Text(
                        "Ничего не найдено по запросу «$search».",
                        color = p.muted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 12.dp, start = 4.dp)
                    )
                }
            }
            if (state.profiles.isEmpty() && state.subscriptions.isEmpty()) {
                item {
                    Text(
                        "Нажмите «+» внизу, чтобы добавить сервер, подписку или JSON.",
                        color = p.muted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 16.dp, start = 4.dp)
                    )
                }
            }
        }

        // Unified floating bottom capsule matching LogsScreen: [ ⚡ Пинг | + ]
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp),
            shape = RoundedCornerShape(RiftRadius.Pill),
            color = p.card,
            border = BorderStroke(1.dp, p.lineStrong),
            shadowElevation = 10.dp
        ) {
            Row(
                modifier = Modifier.padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    onClick = {
                        if (state.profiles.isNotEmpty()) {
                            scope.launch { state.profiles.forEach { launch { repository.pingProfile(it) } } }
                        }
                    },
                    shape = RoundedCornerShape(RiftRadius.Pill),
                    color = Color.Transparent
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Outlined.Bolt, "Пинг всех", Modifier.size(16.dp), tint = p.ink)
                        Text("Пинг", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.ink)
                    }
                }
                Box(Modifier.width(1.dp).height(20.dp).background(p.lineSubtle))
                Surface(
                    onClick = { showAddModal = true },
                    shape = CircleShape,
                    color = p.controlBg,
                    border = BorderStroke(1.dp, p.controlBg),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Add, "Добавить", Modifier.size(18.dp), tint = p.controlFg)
                    }
                }
            }
        }
    }

    // Unified Smart Add Dialog (auto-detects subscription URL, proxy links, or sing-box JSON)
    if (showAddModal) {
        val clipboard = LocalClipboardManager.current
        var rawInput by remember { mutableStateOf("") }
        var subName by remember { mutableStateOf("") }
        var isSubmitting by remember { mutableStateOf(false) }
        val trimmed = rawInput.trim()
        val lines = remember(trimmed) { trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() } }
        val looksLikeJson = trimmed.startsWith("{") || trimmed.startsWith("[")
        val looksLikeSub = lines.size == 1 &&
            (lines[0].startsWith("http://", true) || lines[0].startsWith("https://", true)) &&
            !lines[0].contains("@")
        val detectLabel = when {
            trimmed.isEmpty() -> "Вставьте ссылку подписки, прокси или JSON"
            looksLikeJson -> "Распознано: JSON-конфиг sing-box"
            looksLikeSub -> "Распознано: Подписка (название подтянется с сервера)"
            else -> "Распознано: Серверы (${lines.size})"
        }

        RpDialog(
            p = p,
            title = "Добавить серверы",
            onDismiss = { if (!isSubmitting) showAddModal = false },
            confirmButton = {
                PillBtn(p, if (isSubmitting) "Загрузка…" else "Добавить", primary = true, enabled = !isSubmitting) {
                    if (isSubmitting) return@PillBtn
                    if (trimmed.isEmpty()) {
                        onNotify("Вставьте ссылку подписки, конфиг или JSON")
                        return@PillBtn
                    }
                    if (looksLikeSub) {
                        isSubmitting = true
                        scope.launch {
                            try {
                                runCatching { repository.addSubscription(subName, trimmed) }
                                    .onSuccess { (n, c) -> showAddModal = false; onNotify("Подписка «$n» добавлена · серверов: $c") }
                                    .onFailure { onNotify("Ошибка: ${it.message}") }
                            } finally {
                                isSubmitting = false
                            }
                        }
                    } else {
                        runCatching { repository.addProfilesFromText(trimmed) }
                            .onSuccess { (added, _) -> showAddModal = false; onNotify("Добавлено серверов: $added") }
                            .onFailure { onNotify(it.message ?: "Ошибка импорта") }
                    }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    onClick = {
                        val clip = clipboard.getText()?.text?.trim().orEmpty()
                        if (clip.isEmpty()) {
                            onNotify("Буфер обмена пуст")
                            return@Surface
                        }
                        rawInput = clip
                        val clipLines = clip.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        val clipIsSub = clipLines.size == 1 &&
                            (clipLines[0].startsWith("http://", true) || clipLines[0].startsWith("https://", true)) &&
                            !clipLines[0].contains("@")
                        onNotify(
                            when {
                                clip.startsWith("{") || clip.startsWith("[") -> "JSON-конфиг вставлен из буфера"
                                clipIsSub -> "Ссылка подписки вставлена из буфера"
                                else -> "Вставлено из буфера (${clipLines.size})"
                            }
                        )
                    },
                    shape = RoundedCornerShape(RiftRadius.Pill),
                    color = p.elevated,
                    border = BorderStroke(1.dp, p.lineStrong),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        Icon(Icons.Outlined.ContentPaste, null, Modifier.size(16.dp), tint = p.ink)
                        Text("Вставить из буфера обмена", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.ink)
                    }
                }

                OutlinedTextField(
                    value = rawInput,
                    onValueChange = { rawInput = it },
                    label = { Text("Подписка, naive+https://, vless:// или JSON") },
                    minLines = 4,
                    maxLines = 7,
                    colors = rpFieldColors(p),
                    shape = RoundedCornerShape(RiftRadius.Control),
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    shape = RoundedCornerShape(RiftRadius.Small),
                    color = p.elevated,
                    border = BorderStroke(1.dp, if (trimmed.isNotEmpty()) p.lineStrong else p.lineSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = detectLabel,
                        fontSize = 12.sp,
                        color = if (trimmed.isNotEmpty()) p.ink else p.muted,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }

                if (looksLikeSub) {
                    OutlinedTextField(
                        value = subName,
                        onValueChange = { subName = it },
                        label = { Text("Название (необязательно — с сервера)") },
                        singleLine = true,
                        colors = rpFieldColors(p),
                        shape = RoundedCornerShape(RiftRadius.Control),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    renameProfileTarget?.let { prof ->
        var text by remember(prof.id) { mutableStateOf(prof.name) }
        RpDialog(
            p = p,
            title = "Переименовать сервер",
            onDismiss = { renameProfileTarget = null },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    runCatching { repository.renameProfile(prof.id, text) }
                        .onSuccess { renameProfileTarget = null; onNotify("Сервер переименован") }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Название") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                if (prof.customName && prof.originalName.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Исходное: ${prof.originalName}", fontSize = 12.sp, color = p.muted, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            repository.resetProfileName(prof.id)
                            renameProfileTarget = null
                            onNotify("Название сброшено")
                        }) { Text("Сбросить", color = p.accent) }
                    }
                }
            }
        }
    }

    renameSubTarget?.let { sub ->
        var text by remember(sub.id) { mutableStateOf(sub.name) }
        RpDialog(
            p = p,
            title = "Переименовать подписку",
            onDismiss = { renameSubTarget = null },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    runCatching { repository.renameSubscription(sub.id, text) }
                        .onSuccess { renameSubTarget = null; onNotify("Подписка переименована") }
                }
            }
        ) {
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Название подписки") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        }
    }

    deleteProfileTarget?.let { prof ->
        RpDialog(
            p = p,
            title = "Удалить сервер?",
            onDismiss = { deleteProfileTarget = null },
            confirmButton = {
                PillBtn(p, "Удалить", primary = true) {
                    repository.removeProfile(prof.id)
                    deleteProfileTarget = null
                    onNotify("Сервер «${prof.name}» удалён")
                }
            }
        ) {
            Text(
                text = "Сервер «${prof.name}» будет удалён из списка.",
                fontSize = 13.sp,
                color = p.secondary
            )
        }
    }

    deleteSubTarget?.let { sub ->
        val subCount = state.profiles.count { it.source == sub.id }
        RpDialog(
            p = p,
            title = "Удалить подписку?",
            onDismiss = { deleteSubTarget = null },
            confirmButton = {
                PillBtn(p, "Удалить", primary = true) {
                    repository.removeSubscription(sub.id)
                    deleteSubTarget = null
                    onNotify("Подписка «${sub.name}» удалена")
                }
            }
        ) {
            Text(
                text = "Подписка «${sub.name}» и все её серверы ($subCount) будут удалены.",
                fontSize = 13.sp,
                color = p.secondary
            )
        }
    }
}

@Composable
private fun ServerRow(
    p: RpPalette,
    profile: Profile,
    geo: AppRepository.GeoInfo?,
    selected: Boolean,
    ping: String,
    cascadeDelayMs: Long = 0L,
    onClick: () -> Unit,
    onPing: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = RiftGlobeConfig.isReducedMotion(context)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 100),
        label = "server_row_scale"
    )
    val rawAddr = "${profile.server}:${profile.serverPort}"
    val cleanTitle = stripLeadingFlag(profile.name).ifBlank { profile.name }
    val nodeCode = resolveNodeCountryCode(profile.name, geo?.countryCode)
    val locText = buildList {
        val c = shortCountryName(geo?.country ?: "")
        if (c.isNotBlank()) add(c)
        if (!geo?.city.isNullOrBlank() && geo!!.city != geo.country) add(geo.city)
    }.joinToString(", ")
    val baseSubtitle = if (locText.isNotBlank()) {
        "${profile.shortProto} · $locText"
    } else if (cleanTitle.equals(rawAddr, true) || cleanTitle.equals(profile.server, true)) {
        "${profile.shortProto} · Порт ${profile.serverPort}"
    } else {
        "${profile.shortProto} · $rawAddr"
    }
    val subtitleLine = baseSubtitle

    Surface(
        shape = RoundedCornerShape(RiftRadius.Card),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(RiftRadius.Card))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        color = if (selected) p.elevated else p.card,
        border = BorderStroke(1.dp, if (selected) p.accent.copy(alpha = 0.60f) else p.line)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(p.input)
                    .border(
                        1.dp,
                        if (selected) p.accent.copy(alpha = 0.45f) else p.line,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (nodeCode.length == 2) nodeCode else "—",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = if (selected) p.ink else p.secondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CipherRevealText(
                    text = cleanTitle,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = p.ink,
                    durationMs = 220L,
                    delayMs = cascadeDelayMs
                )
                CipherRevealText(
                    text = subtitleLine,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = p.muted,
                    durationMs = 240L,
                    delayMs = cascadeDelayMs + 20L
                )
                if (profile.isInsecureTls) {
                    Surface(
                        shape = RoundedCornerShape(RiftRadius.Xs),
                        color = p.warn.copy(alpha = if (p.isDark) 0.18f else 0.14f),
                        border = BorderStroke(1.dp, p.warn.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "TLS off",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = p.warn,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            RiftPingBadge(ping = ping, p = p, onClick = onPing)
            IconButton(onClick = onRename, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Edit, "Переименовать сервер", Modifier.size(16.dp), tint = p.muted)
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Close, "Удалить сервер", Modifier.size(16.dp), tint = p.muted)
            }
        }
    }
}

private data class SubUsageInfo(
    val trafficText: String,
    val expireText: String,
    val progress: Float,
    val expired: Boolean,
    val expiringSoon: Boolean
)

private fun fmtSubBytes(bytes: Long): String {
    val tb = 1024.0 * 1024.0 * 1024.0 * 1024.0
    val gb = 1024.0 * 1024.0 * 1024.0
    val mb = 1024.0 * 1024.0
    return when {
        bytes >= tb -> String.format(java.util.Locale.US, "%.2f ТБ", bytes / tb).replace('.', ',')
        bytes >= gb -> String.format(java.util.Locale.US, "%.1f ГБ", bytes / gb).replace('.', ',')
        bytes >= mb -> "${(bytes / mb).toLong()} МБ"
        else -> "${(bytes / 1024L).coerceAtLeast(0L)} КБ"
    }
}

private fun parseSubscriptionUsage(raw: String): SubUsageInfo? {
    if (raw.isBlank()) return null
    val map = mutableMapOf<String, Long>()
    for (part in raw.split(';', ',', ' ')) {
        val eq = part.indexOf('=')
        if (eq <= 0) continue
        val k = part.substring(0, eq).trim().lowercase()
        val v = part.substring(eq + 1).trim().toDoubleOrNull()?.toLong() ?: continue
        if (v >= 0L) map[k] = v
    }
    val used = (map["upload"] ?: 0L) + (map["download"] ?: 0L)
    val total = map["total"] ?: 0L
    val expire = map["expire"] ?: 0L
    if (used == 0L && total == 0L && expire == 0L) return null

    val trafficText = when {
        total > 0L -> "${fmtSubBytes(used)} / ${fmtSubBytes(total)}"
        used > 0L -> "${fmtSubBytes(used)} · безлимит"
        else -> ""
    }
    val progress = if (total > 0L) (used.toFloat() / total.toFloat()).coerceIn(0f, 1f) else -1f

    var expireText = ""
    var expired = false
    var expiringSoon = false
    if (expire > 0L) {
        val expMs = expire * 1000L
        val dateStr = java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US).format(java.util.Date(expMs))
        val diffDays = ((expMs - System.currentTimeMillis() + 86_399_999L) / 86_400_000L).toInt()
        when {
            diffDays <= 0 -> {
                expireText = "Истекла $dateStr"
                expired = true
            }
            diffDays <= 3 -> {
                expireText = "До $dateStr ($diffDays дн.)"
                expiringSoon = true
            }
            else -> expireText = "До $dateStr"
        }
    }
    return SubUsageInfo(trafficText, expireText, progress, expired, expiringSoon)
}

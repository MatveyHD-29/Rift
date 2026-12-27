package com.rift.android.ui.screens

import android.content.Intent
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
import androidx.compose.ui.text.AnnotatedString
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
internal fun LogsScreen(
    p: RpPalette,
    state: AppState,
    runtime: RuntimeState,
    subTab: Int,
    onSubTabChange: (Int) -> Unit,
    repository: AppRepository,
    onConfigChangedWhileConnected: () -> Unit = {},
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var paused by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<RecordedDomainGroup>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var hideAdded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var showAddToGroup by remember { mutableStateOf(false) }

    val domainGroupMap = remember(state.routing) {
        val map = linkedMapOf<String, String>()
        for (g in state.routing.groups) {
            for (r in g.rules) {
                val v = r.value.trim().lowercase().trimStart('.')
                if (v.isNotEmpty() && (r.kind == "DOMAIN" || r.kind == "DOMAIN-SUFFIX" || r.kind == "DOMAIN-KEYWORD")) {
                    map.putIfAbsent(v, g.name)
                }
            }
        }
        map
    }
    fun findExistingGroup(domain: String): String? {
        val d = domain.lowercase()
        domainGroupMap[d]?.let { return it }
        for ((ruleVal, gName) in domainGroupMap) {
            if (d.endsWith(".$ruleVal")) return gName
        }
        return null
    }

    val rawDomains = if (paused) frozen else runtime.recordedDomains
    val visibleDomains = remember(rawDomains, hideAdded, search, domainGroupMap) {
        val q = search.trim().lowercase()
        rawDomains.filter { g ->
            val matchSearch = q.isEmpty() || g.baseDomain.contains(q, ignoreCase = true) ||
                g.hosts.any { it.host.contains(q, ignoreCase = true) }
            val matchAdded = !hideAdded || findExistingGroup(g.baseDomain) == null
            matchSearch && matchAdded
        }
    }

    Column(Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 16.dp, end = 16.dp)) {
        // Compact top bar: tabs + hide-added toggle
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillBtn(p, "Домены (${visibleDomains.size})", primary = subTab == 0) { onSubTabChange(0) }
            PillBtn(p, "Журнал", primary = subTab == 1) { onSubTabChange(1) }
            Spacer(Modifier.weight(1f))
            if (subTab == 0) {
                RpChip(
                    p = p,
                    text = if (hideAdded) "Новые" else "Скрыть доб.",
                    selected = hideAdded
                ) { hideAdded = !hideAdded }
            }
        }

        if (subTab == 0) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Поиск", fontSize = 13.sp) },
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
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            )

            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 72.dp)
                ) {
                    if (visibleDomains.isEmpty()) {
                        item {
                            Text(
                                if (rawDomains.isEmpty()) {
                                    if (!runtime.connected) "Подключите VPN и включите запись, чтобы отслеживать домены."
                                    else if (!runtime.recordingDomains) "Запись доменов выключена по умолчанию. Нажмите «Старт» внизу."
                                    else "Запись активна — откройте нужный сайт, и домены появятся здесь."
                                }
                                else if (hideAdded) "Все записанные домены уже добавлены в группы."
                                else "Ничего не найдено по запросу «$search».",
                                color = p.muted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 16.dp)
                            )
                        }
                    }
                    items(visibleDomains, key = { it.baseDomain }) { g ->
                        val checked = g.baseDomain in selected
                        val existingGroup = findExistingGroup(g.baseDomain)
                        var expandedSubs by remember(g.baseDomain) { mutableStateOf(false) }
                        val isCovered = existingGroup != null
                        val cardBg = when {
                            checked -> p.navActiveBg
                            isCovered -> p.ok.copy(alpha = if (p.isDark) 0.06f else 0.045f)
                            else -> p.stage
                        }
                        val cardBorder = when {
                            checked -> p.navActiveBorder
                            isCovered -> p.ok.copy(alpha = if (p.isDark) 0.28f else 0.30f)
                            else -> p.line
                        }
                        val toggleSelect = {
                            if (!paused) { frozen = runtime.recordedDomains; paused = true }
                            selected = if (checked) selected - g.baseDomain else selected + g.baseDomain
                        }
                        Surface(
                            onClick = toggleSelect,
                            shape = RoundedCornerShape(RiftRadius.Card),
                            color = cardBg,
                            border = BorderStroke(1.dp, cardBorder)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Clean 18dp Rift checkbox
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(RoundedCornerShape(RiftRadius.Xs))
                                            .background(if (checked) p.accent else p.input)
                                            .border(1.dp, if (checked) p.accent else p.lineStrong, RoundedCornerShape(RiftRadius.Xs)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (checked) {
                                            Icon(Icons.Outlined.Check, null, Modifier.size(13.dp), tint = Color.White)
                                        }
                                    }
                                    CipherRevealText(
                                        text = "*.${g.baseDomain}",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp,
                                        color = p.ink,
                                        durationMs = 220L,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (existingGroup != null) {
                                        Surface(
                                            shape = RoundedCornerShape(RiftRadius.Small),
                                            color = p.ok.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                existingGroup,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = p.ok,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "${g.lastRoute} · ${g.hits} зап.",
                                        fontSize = 11.5.sp,
                                        color = p.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (g.hosts.isNotEmpty()) {
                                        Surface(
                                            onClick = { expandedSubs = !expandedSubs },
                                            shape = RoundedCornerShape(RiftRadius.Control),
                                            color = p.card,
                                            border = BorderStroke(1.dp, p.lineStrong)
                                        ) {
                                            Text(
                                                text = "${if (expandedSubs) "▾" else "▸"} ${g.hosts.size} адр.",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = p.ink,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                                if (expandedSubs && g.hosts.isNotEmpty()) {
                                    Column(Modifier.padding(start = 24.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        g.hosts.take(12).forEach { h ->
                                            Text(
                                                "${h.host} (${h.hits})",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                color = p.secondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Floating bottom dock capsule (1:1 with AI Studio screenshot 4: [ ⏸ Пауза / ▶ Старт | 🗑 ] or [+ В группу])
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp),
                    shape = CircleShape,
                    color = p.elevated,
                    border = BorderStroke(1.dp, p.lineStrong),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier.height(44.dp).padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (selected.isNotEmpty()) {
                            Surface(
                                onClick = { showAddToGroup = true },
                                modifier = Modifier.height(36.dp),
                                shape = CircleShape,
                                color = p.navActiveBg,
                                border = BorderStroke(1.dp, p.navActiveBorder)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "+ В группу (${selected.size})",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.navActiveInk
                                    )
                                }
                            }
                            Box(Modifier.width(1.dp).height(18.dp).background(p.lineSubtle))
                            IconButton(onClick = { selected = emptySet() }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Outlined.Close, "Сбросить выбор", tint = p.secondary, modifier = Modifier.size(18.dp))
                            }
                        } else {
                            val isActiveRec = runtime.recordingDomains && !paused
                            Surface(
                                onClick = {
                                    if (!runtime.connected) {
                                        onNotify("Сначала подключите VPN")
                                    } else if (!runtime.recordingDomains) {
                                        paused = false
                                        frozen = emptyList()
                                        RiftVpnService.setDomainRecording(context, true)
                                        onNotify("Запись доменов включена")
                                    } else {
                                        if (!paused) {
                                            frozen = runtime.recordedDomains
                                            paused = true
                                        } else {
                                            paused = false
                                            frozen = emptyList()
                                        }
                                    }
                                },
                                modifier = Modifier.height(36.dp),
                                shape = CircleShape,
                                color = if (paused) p.warn.copy(alpha = 0.16f) else Color.Transparent
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isActiveRec) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = if (paused) p.warn else p.ink,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = when {
                                            !runtime.recordingDomains -> "Старт"
                                            paused -> "Продолжить"
                                            else -> "Пауза"
                                        },
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (paused) p.warn else p.ink
                                    )
                                }
                            }
                            Box(Modifier.width(1.dp).height(18.dp).background(p.lineSubtle))
                            IconButton(
                                onClick = {
                                    RiftVpnService.clearRecordedDomains(context)
                                    frozen = emptyList()
                                    selected = emptySet()
                                    onNotify("Список доменов очищен")
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, "Очистить список доменов", tint = p.secondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillBtn(p, "Копировать", enabled = runtime.logs.isNotEmpty()) {
                    clipboard.setText(AnnotatedString(runtime.logs.joinToString("\n")))
                    onNotify("Журнал скопирован в буфер обмена")
                }
                PillBtn(p, "Поделиться", enabled = runtime.logs.isNotEmpty()) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Rift Logs")
                        putExtra(Intent.EXTRA_TEXT, runtime.logs.joinToString("\n"))
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, "Экспорт журнала Rift"))
                    }.onFailure {
                        onNotify("Не удалось открыть меню отправки")
                    }
                }
            }
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp + LocalBottomBarPadding.current),
                shape = RoundedCornerShape(RiftRadius.Card),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                if (runtime.logs.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = "В журнале пока нет записей. Подключите VPN, чтобы увидеть события ядра.",
                            fontSize = 13.sp,
                            color = p.muted
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        items(runtime.logs.reversed()) { line ->
                            Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = p.ink, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            }
        }
    }

    if (showAddToGroup) {
        val existingGroups = state.routing.groups
        var targetName by remember { mutableStateOf(existingGroups.firstOrNull()?.name ?: "Банки") }
        var targetPolicy by remember { mutableStateOf(existingGroups.firstOrNull()?.policy ?: "DIRECT") }
        val policies = listOf("DIRECT", "PROXY", "REJECT") + state.profiles.map { it.name }
        RpDialog(
            p = p,
            title = "Добавить домены (${selected.size})",
            onDismiss = { showAddToGroup = false },
            confirmButton = {
                PillBtn(p, "Добавить", primary = true) {
                    val clean = targetName.trim()
                    if (clean.isEmpty()) return@PillBtn
                    val entries = selected.map { RuleEntry("DOMAIN-SUFFIX", it, targetPolicy) }
                    val icon = SingBoxCompiler.autoIconForName(clean)
                    repository.update { it.copy(routing = SingBoxCompiler.addRulesToGroup(it.routing, clean, targetPolicy, icon, entries)) }
                    onConfigChangedWhileConnected()
                    selected = emptySet()
                    showAddToGroup = false
                    onNotify("Домены добавлены в «$clean»")
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existingGroups.isNotEmpty()) {
                    Text("Существующие группы", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                    RiftDropdown(
                        p = p,
                        options = existingGroups.map { it.name to it.name },
                        selected = existingGroups.firstOrNull { it.name.equals(targetName, true) }?.name ?: existingGroups.first().name,
                        onSelect = { name ->
                            val g = existingGroups.firstOrNull { it.name == name }
                            if (g != null) {
                                targetName = g.name
                                targetPolicy = g.policy
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(value = targetName, onValueChange = { targetName = it }, label = { Text("Название группы") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                Text("Маршрут", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                RiftDropdown(
                    p = p,
                    options = policies.map { it to policyDisplayLabel(it) },
                    selected = targetPolicy,
                    onSelect = { targetPolicy = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

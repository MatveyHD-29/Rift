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
internal fun RoutingScreen(
    p: RpPalette,
    state: AppState,
    subTab: Int,
    onSubTabChange: (Int) -> Unit,
    addGroupTrigger: Int,
    repository: AppRepository,
    onNotify: (String) -> Unit
) {
    val groups = state.routing.groups
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var editingGroup by remember { mutableStateOf<RuleGroup?>(null) }
    var creatingNew by remember { mutableStateOf(false) }

    var lastAddGroupTrigger by remember { mutableIntStateOf(addGroupTrigger) }
    LaunchedEffect(addGroupTrigger) {
        if (addGroupTrigger != lastAddGroupTrigger) {
            lastAddGroupTrigger = addGroupTrigger
            creatingNew = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = 8.dp, start = 16.dp, end = 16.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillBtn(p, "Домены (${groups.size})", primary = subTab == 0) { onSubTabChange(0) }
                PillBtn(p, "Приложения (${state.selectedApps.size})", primary = subTab == 1) { onSubTabChange(1) }
            }

            if (subTab == 1) {
                AppsRoutingSection(p = p, state = state, repository = repository, onNotify = onNotify)
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 80.dp + LocalBottomBarPadding.current)
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Card),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                CipherRevealText("Весь остальной трафик", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = p.ink, durationMs = 240L)
                                RiftSegmentedControl(
                                    p = p,
                                    options = listOf("PROXY" to "Через VPN", "DIRECT" to "Напрямую"),
                                    selectedKey = if (state.routing.defaultPolicy.equals("DIRECT", ignoreCase = true)) "DIRECT" else "PROXY",
                                    onSelect = { pol ->
                                        repository.update { it.copy(routing = it.routing.copy(defaultPolicy = pol)) }
                                        onNotify(if (pol == "DIRECT") "Остальной трафик: напрямую" else "Остальной трафик: через VPN")
                                    }
                                )
                            }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CipherRevealText("Пресеты", fontSize = 12.sp, color = p.muted, durationMs = 220L)
                            listOf("ru" to "+ RU", "ai" to "+ AI", "ads" to "+ Реклама").forEach { (key, label) ->
                                Surface(
                                    onClick = {
                                        repository.update { it.copy(routing = SingBoxCompiler.applyPreset(it.routing, key)) }
                                        onNotify("Пресет «${label.removePrefix("+ ")}» добавлен")
                                    },
                                    shape = RoundedCornerShape(RiftRadius.Pill),
                                    color = p.card,
                                    border = BorderStroke(1.dp, p.line)
                                ) {
                                    CipherRevealText(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink, durationMs = 220L, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                                }
                            }
                        }
                    }
                    if (groups.isEmpty()) {
                        item {
                            Text(
                                "Групп правил пока нет. Нажмите «+» внизу справа.",
                                color = p.muted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                    items(groups.indices.toList(), key = { groups[it].id }) { idx ->
                        val g = groups[idx]
                        val isOpen = g.name in expanded
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Card),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Row(
                                        Modifier.weight(1f).clickable {
                                            expanded = if (isOpen) expanded - g.name else expanded + g.name
                                        },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        RuleGroupIcon(g.icon, 18.dp)
                                        Column {
                                            CipherRevealText(
                                                text = g.name,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 14.sp,
                                                color = p.ink,
                                                durationMs = 400L,
                                                delayMs = (idx.coerceAtMost(8) * 30L)
                                            )
                                            CipherRevealText(
                                                text = "${g.policy} · правил: ${g.rules.size}",
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = p.muted,
                                                durationMs = 420L,
                                                delayMs = (idx.coerceAtMost(8) * 30L) + 25L
                                            )
                                        }
                                    }
                                    IconButton(onClick = { editingGroup = g }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp), tint = p.muted)
                                    }
                                    IconButton(onClick = {
                                        repository.update { it.copy(routing = SingBoxCompiler.deleteGroup(it.routing, g.name)) }
                                        onNotify("Группа «${g.name}» удалена")
                                    }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Outlined.Close, null, Modifier.size(16.dp), tint = p.err)
                                    }
                                    Switch(
                                        checked = g.enabled,
                                        onCheckedChange = { checked ->
                                            repository.update { it.copy(routing = SingBoxCompiler.toggleGroup(it.routing, g.name, checked)) }
                                        }
                                    )
                                }
                                if (isOpen) {
                                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = p.line)
                                    if (g.rules.isEmpty()) {
                                        CipherRevealText("В группе пока нет правил", fontSize = 12.sp, color = p.muted, durationMs = 200L)
                                    } else {
                                        g.rules.forEachIndexed { rIdx, r ->
                                            CipherRevealText(
                                                text = "${r.kind}, ${r.value}",
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = p.ink,
                                                durationMs = 200L,
                                                delayMs = (rIdx.coerceAtMost(10) * 16L),
                                                modifier = Modifier.padding(vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        val defPol = if (state.routing.defaultPolicy.equals("DIRECT", ignoreCase = true)) "DIRECT" else "PROXY"
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Card),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    RuleGroupIcon("globe", 18.dp)
                                    CipherRevealText("Весь остальной трафик", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, durationMs = 400L)
                                }
                                Surface(shape = RoundedCornerShape(RiftRadius.Pill), color = p.panel, border = BorderStroke(1.dp, p.line)) {
                                    CipherRevealText(
                                        text = if (defPol == "PROXY") "VPN · PROXY" else "Напрямую",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = p.ink,
                                        durationMs = 220L,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Thumb-friendly bottom-right "+" FAB for adding a rule group
        if (subTab == 0) {
            Surface(
                onClick = { creatingNew = true },
                shape = CircleShape,
                color = p.controlBg,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 14.dp)
                    .size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Add, "Новая группа правил", Modifier.size(24.dp), tint = p.controlFg)
                }
            }
        }
    }

    val dialogTarget = if (creatingNew) RuleGroup("", "DIRECT", true, "globe", emptyList()) else editingGroup
    if (dialogTarget != null) {
        var gName by remember(dialogTarget) { mutableStateOf(dialogTarget.name) }
        var gPolicy by remember(dialogTarget) { mutableStateOf(dialogTarget.policy) }
        var gIcon by remember(dialogTarget) { mutableStateOf(dialogTarget.icon) }
        var gRules by remember(dialogTarget) {
            mutableStateOf(dialogTarget.rules.joinToString("\n") { "${it.kind},${it.value}" })
        }
        val policies = listOf("DIRECT", "PROXY", "REJECT") + state.profiles.map { it.name }
        var iconMenuOpen by remember { mutableStateOf(false) }

        RpDialog(
            p = p,
            title = if (creatingNew) "Новая группа правил" else "Изменить группу",
            onDismiss = { creatingNew = false; editingGroup = null },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    val cleanName = gName.trim()
                    if (cleanName.isEmpty()) return@PillBtn
                    val entries = gRules.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
                        val parts = line.split(",").map { it.trim() }
                        if (parts.size == 1) RuleEntry("DOMAIN-SUFFIX", parts[0], gPolicy)
                        else RuleEntry(parts[0].uppercase(), parts[1], gPolicy, parts.drop(2).joinToString(","))
                    }
                    val updated = RuleGroup(cleanName, gPolicy, dialogTarget.enabled, gIcon, entries, dialogTarget.id)
                    repository.update { it.copy(routing = SingBoxCompiler.saveGroup(it.routing, dialogTarget.name, updated)) }
                    creatingNew = false
                    editingGroup = null
                    onNotify("Группа «$cleanName» сохранена")
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = gName,
                    onValueChange = { gName = it },
                    label = { Text("Название") },
                    singleLine = true,
                    colors = rpFieldColors(p),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Маршрут", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                RiftDropdown(
                    p = p,
                    options = policies.map { it to it },
                    selected = gPolicy,
                    onSelect = { gPolicy = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Иконка", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                Box {
                    val currentIconLabel = GROUP_ICON_LIST.find { it.first == gIcon }?.second ?: "Общее"
                    Surface(
                        onClick = { iconMenuOpen = true },
                        shape = RoundedCornerShape(14.dp),
                        color = p.panel,
                        border = BorderStroke(1.dp, p.lineStrong),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RuleGroupIcon(gIcon, 20.dp)
                            Text(currentIconLabel, fontSize = 13.sp, color = p.ink, modifier = Modifier.weight(1f))
                            Icon(Icons.Outlined.ExpandMore, null, tint = p.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                    DropdownMenu(
                        expanded = iconMenuOpen,
                        onDismissRequest = { iconMenuOpen = false },
                        containerColor = p.page
                    ) {
                        GROUP_ICON_LIST.forEach { (icKey, icLabel) ->
                            DropdownMenuItem(
                                text = { Text(icLabel, fontSize = 13.sp, color = p.ink) },
                                leadingIcon = { RuleGroupIcon(icKey, 18.dp) },
                                onClick = {
                                    gIcon = icKey
                                    iconMenuOpen = false
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = gRules,
                    onValueChange = { gRules = it },
                    label = { Text("Домены (по одному на строку)") },
                    minLines = 4,
                    maxLines = 6,
                    colors = rpFieldColors(p),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private data class InstalledAppItem(val label: String, val pkg: String, val icon: ImageBitmap?)

private object InstalledAppsCache {
    @Volatile var items: List<InstalledAppItem>? = null
}

@Composable
private fun AppsRoutingSection(
    p: RpPalette,
    state: AppState,
    repository: AppRepository,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf(InstalledAppsCache.items ?: emptyList()) }

    LaunchedEffect(Unit) {
        if (InstalledAppsCache.items != null) return@LaunchedEffect
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pm = context.packageManager
            val mainIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            val seen = mutableSetOf<String>()
            pm.queryIntentActivities(mainIntent, 0)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName || !seen.add(pkg)) return@mapNotNull null
                    val label = ri.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
                    val bmp = runCatching { ri.loadIcon(pm).toBitmap(72, 72).asImageBitmap() }.getOrNull()
                    InstalledAppItem(label, pkg, bmp)
                }
                .sortedBy { it.label.lowercase() }
        }
        InstalledAppsCache.items = loaded
        installed = loaded
    }

    val filtered = remember(installed, search, state.selectedApps) {
        val q = search.trim().lowercase()
        val selectedSet = state.selectedApps.toSet()
        installed
            .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
            .sortedWith(compareByDescending<InstalledAppItem> { it.pkg in selectedSet }.thenBy { it.label.lowercase() })
    }

    val effectiveMode = if (state.appFilterMode == "only") "only" else "bypass"
    val modeHint = if (effectiveMode == "only") {
        "Только включённые ниже приложения идут через VPN, остальные — напрямую."
    } else {
        "Включённые ниже приложения идут напрямую (мимо VPN, например банки). Остальные — через VPN."
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("bypass" to "Мимо VPN (DIRECT)", "only" to "Только выбранные (VPN)").forEach { (key, label) ->
                val sel = effectiveMode == key
                Surface(
                    onClick = {
                        repository.update { it.copy(appFilterMode = key) }
                        onNotify("Режим приложений: $label (переподключите VPN)")
                    },
                    shape = RoundedCornerShape(30.dp),
                    color = if (sel) p.controlBg else p.panel,
                    border = BorderStroke(1.2.dp, if (sel) p.controlBg else p.lineStrong),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 11.5.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium, color = if (sel) p.controlFg else p.ink, maxLines = 1)
                    }
                }
            }
        }

        Text(modeHint, fontSize = 12.sp, color = p.ink.copy(alpha = 0.8f))

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Поиск приложения…", fontSize = 13.sp) },
            singleLine = true,
            colors = rpFieldColors(p),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 16.dp + LocalBottomBarPadding.current)) {
            items(filtered, key = { it.pkg }) { app ->
                val checked = app.pkg in state.selectedApps
                val toggle = {
                    repository.update { s ->
                        val next = if (checked) s.selectedApps - app.pkg else s.selectedApps + app.pkg
                        val nextMode = if (s.appFilterMode == "all" && !checked) "bypass" else s.appFilterMode
                        s.copy(selectedApps = next, appFilterMode = nextMode)
                    }
                }
                Surface(
                    onClick = toggle,
                    shape = RoundedCornerShape(RiftRadius.Card),
                    color = if (checked) p.navActiveBg else p.card,
                    border = BorderStroke(1.dp, if (checked) p.navActiveBorder else p.line)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon,
                                contentDescription = app.label,
                                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                            )
                        } else {
                            Box(
                                Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(p.panel),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Outlined.Apps, null, Modifier.size(18.dp), tint = p.muted)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            CipherRevealText(
                                text = app.label,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = p.ink,
                                durationMs = 200L
                            )
                            CipherRevealText(
                                text = if (checked) (if (state.appFilterMode == "only") "Через VPN" else "Напрямую · DIRECT") else app.pkg,
                                fontSize = 11.sp,
                                color = if (checked) p.accent else p.muted,
                                durationMs = 200L
                            )
                        }
                        Switch(checked = checked, onCheckedChange = { toggle() })
                    }
                }
            }
        }
    }
}

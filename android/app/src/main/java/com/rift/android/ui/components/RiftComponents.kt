package com.rift.android.ui.components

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
import androidx.compose.foundation.verticalScroll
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

internal val LocalTopBarPadding = compositionLocalOf { 0.dp }
internal val LocalBottomBarPadding = compositionLocalOf { 0.dp }

/**
 * Flat matte Rift button (zero glass, zero blur, zero specular gradients).
 */
@Composable
internal fun PillBtn(
    p: RpPalette,
    text: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(RiftRadius.Pill)
    Surface(
        onClick = {
            if (!enabled) return@Surface
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        modifier = modifier.graphicsLayer { alpha = if (enabled) 1f else 0.5f },
        shape = shape,
        color = if (primary) p.controlBg else p.card,
        border = BorderStroke(1.dp, if (primary) p.controlBg else p.lineStrong)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            CipherRevealText(
                text = text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (primary) p.controlFg else p.ink,
                durationMs = 200L
            )
        }
    }
}

@Composable
internal fun RpDialog(
    p: RpPalette,
    title: String,
    onDismiss: () -> Unit,
    confirmButton: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .imePadding(),
            shape = RoundedCornerShape(RiftRadius.Panel),
            color = p.card,
            border = BorderStroke(1.dp, p.lineStrong),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        title,
                        fontWeight = FontWeight.Medium,
                        fontSize = 16.sp,
                        color = p.ink,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Закрыть", tint = p.secondary, modifier = Modifier.size(18.dp))
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    content()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PillBtn(p, "Отмена", primary = false, onClick = onDismiss)
                    confirmButton()
                }
            }
        }
    }
}

internal fun policyDisplayLabel(policy: String): String = when (policy.trim().uppercase()) {
    "DIRECT" -> "Напрямую (DIRECT)"
    "PROXY" -> "Через VPN (PROXY)"
    "REJECT" -> "Блокировать (REJECT)"
    "REJECT-DROP" -> "Блокировать (REJECT)"
    else -> policy
}

@Composable
internal fun RpChip(p: RpPalette, text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(RiftRadius.Pill),
        color = if (selected) p.elevated else p.card,
        border = BorderStroke(1.dp, if (selected) p.lineStrong else p.line)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) p.ink else p.secondary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@Composable
internal fun <T> RiftDropdown(
    p: RpPalette,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second
        ?: options.firstOrNull()?.second.orEmpty()
    val chevRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(150),
        label = "rift_dd_chev"
    )
    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(RiftRadius.Pill),
            color = p.elevated,
            border = BorderStroke(1.dp, if (expanded) p.accent else p.lineStrong),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = selectedLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = p.secondary,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevRot }
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = p.card,
            shape = RoundedCornerShape(RiftRadius.Card),
            border = BorderStroke(1.dp, p.lineStrong)
        ) {
            options.forEach { (key, label) ->
                val isSelected = key == selected
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) p.ink else p.secondary,
                                modifier = Modifier.weight(1f)
                            )
                            if (isSelected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = p.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        if (key != selected) onSelect(key)
                    }
                )
            }
        }
    }
}

@Composable
internal fun rpFieldColors(p: RpPalette) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = p.ink,
    unfocusedTextColor = p.ink,
    cursorColor = p.accent,
    focusedBorderColor = p.accent,
    unfocusedBorderColor = p.lineStrong,
    focusedLabelColor = p.accent,
    unfocusedLabelColor = p.ink.copy(alpha = 0.7f),
    focusedPlaceholderColor = p.muted,
    unfocusedPlaceholderColor = p.muted,
    focusedContainerColor = p.input,
    unfocusedContainerColor = p.input
)

@Composable
internal fun RiftNavIcon(idx: Int, tint: Color, size: Dp = 20.dp) {
    when (idx) {
        0 -> RiftHomeIcon(tint = tint, size = size)
        1 -> RiftServersIcon(tint = tint, size = size)
        2 -> RiftRoutingIcon(tint = tint, size = size)
        3 -> RiftLogsIcon(tint = tint, size = size)
        4 -> RiftSettingsIcon(tint = tint, size = size)
        else -> RiftConfigsIcon(tint = tint, size = size)
    }
}

internal fun formatSpeedParts(mbps: Double, unit: String): Pair<String, String> {
    return if (unit == "bits") {
        if (mbps <= 0.001) "0" to "Кбит/с"
        else if (mbps < 1.0) "${(mbps * 1000).toInt()}" to "Кбит/с"
        else String.format(Locale.US, "%.1f", mbps) to "Мбит/с"
    } else {
        val mbytes = mbps / 8.0
        if (mbytes <= 0.0005) "0" to "КБ/с"
        else if (mbytes < 1.0) "${(mbytes * 1024).toInt()}" to "КБ/с"
        else String.format(Locale.US, "%.1f", mbytes) to "МБ/с"
    }
}

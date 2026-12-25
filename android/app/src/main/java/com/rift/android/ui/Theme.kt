package com.rift.android.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Rift unslop Neutral Graphite surface & ink tokens synced 1:1 with windows/ui/styles.css
val RpDarkPage = Color(0xFF141415)        // --ground-page
val RpDarkStage = Color(0xFF161618)       // --ground-stage
val RpDarkPanel = Color(0xFF19191B)       // --surface-panel
val RpDarkCard = Color(0xFF19191B)        // --surface-card
val RpDarkElevated = Color(0xFF232325)    // --surface-elevated
val RpDarkInput = Color(0xFF141415)       // --surface-input
val RpDarkHover = Color(0xFF232325)       // --surface-hover
val RpDarkLineSubtle = Color(0x14EDEDED)  // --line-rail   (rgba(237,237,237,0.08))
val RpDarkLine = Color(0x14EDEDED)        // --line-card   (rgba(237,237,237,0.08))
val RpDarkLineStrong = Color(0x1FEDEDED)  // --line-control(rgba(237,237,237,0.12))
val RpDarkInk = Color(0xFFEDEDED)         // --ink-primary
val RpDarkInkStrong = Color(0xFFEDEDED)   // --ink-strong
val RpDarkSecondary = Color(0xFFA1A1A6)   // --ink-secondary
val RpDarkMuted = Color(0xFF85858B)       // --ink-muted
val RpDarkAccent = Color(0xFF3B82F6)      // --accent-dot

val RpLightPage = Color(0xFFFAFAFA)       // --ground-page
val RpLightStage = Color(0xFFF4F4F5)      // --ground-stage
val RpLightPanel = Color(0xFFF4F4F5)      // --surface-panel
val RpLightCard = Color(0xFFFFFFFF)       // --surface-card
val RpLightElevated = Color(0xFFF4F4F5)   // --surface-elevated
val RpLightInput = Color(0xFFFFFFFF)      // --surface-input
val RpLightHover = Color(0xFFF4F4F5)      // --surface-hover
val RpLightLineSubtle = Color(0x14171717) // --line-subtle (rgba(23,23,23,0.08))
val RpLightLine = Color(0x14171717)       // --line-card   (rgba(23,23,23,0.08))
val RpLightLineStrong = Color(0x1F171717) // --line-control(rgba(23,23,23,0.12))
val RpLightInk = Color(0xFF171717)        // --ink-primary
val RpLightInkStrong = Color(0xFF171717)  // --ink-strong
val RpLightSecondary = Color(0xFF525252)  // --ink-secondary
val RpLightMuted = Color(0xFF737373)      // --ink-muted
val RpLightAccent = Color(0xFF2563EB)     // --accent-dot

// Semantic state colors toned to sit inside Graphite ramp
val RpOk = Color(0xFF16A34A)              // --ok (light)
val RpOkDark = Color(0xFF4CC38A)          // --ok (dark)
val RpWarn = Color(0xFFD97706)            // --warn (light)
val RpWarnDark = Color(0xFFE5A93C)        // --warn (dark)
val RpErr = Color(0xFFDC2626)             // --error (light)
val RpErrDark = Color(0xFFE5484D)         // --error (dark)

// Big-radius & capsule Rift scale
object RiftRadius {
    val Panel = 24.dp   // --radius-panel
    val Card = 18.dp    // --radius-card
    val Control = 14.dp // --radius-control (inputs/fields)
    val Small = 10.dp   // --radius-sm
    val Xs = 8.dp       // --radius-xs
    val Pill = 999.dp   // --radius-pill (capsules, buttons, nav dock)
}

data class RpPalette(
    val isDark: Boolean,
    val page: Color,
    val stage: Color,
    val panel: Color,
    val card: Color,
    val elevated: Color,
    val input: Color,
    val hover: Color,
    val lineSubtle: Color,
    val line: Color,
    val lineStrong: Color,
    val ink: Color,
    val inkStrong: Color,
    val secondary: Color,
    val muted: Color,
    val controlBg: Color,
    val controlFg: Color,
    val accent: Color,
    val ok: Color,
    val warn: Color,
    val err: Color,
    val navActiveBg: Color,
    val navActiveBorder: Color,
    val navActiveInk: Color
)

fun rpPalette(dark: Boolean): RpPalette = if (dark) {
    RpPalette(
        isDark = true,
        page = RpDarkPage,
        stage = RpDarkStage,
        panel = RpDarkPanel,
        card = RpDarkCard,
        elevated = RpDarkElevated,
        input = RpDarkInput,
        hover = RpDarkHover,
        lineSubtle = RpDarkLineSubtle,
        line = RpDarkLine,
        lineStrong = RpDarkLineStrong,
        ink = RpDarkInk,
        inkStrong = RpDarkInkStrong,
        secondary = RpDarkSecondary,
        muted = RpDarkMuted,
        controlBg = Color(0xFFEDEDED),
        controlFg = Color(0xFF141415),
        accent = RpDarkAccent,
        ok = RpOkDark,
        warn = RpWarnDark,
        err = RpErrDark,
        navActiveBg = Color(0xFF232325),
        navActiveBorder = Color(0x1AEDEDED),
        navActiveInk = Color(0xFFEDEDED)
    )
} else {
    RpPalette(
        isDark = false,
        page = RpLightPage,
        stage = RpLightStage,
        panel = RpLightPanel,
        card = RpLightCard,
        elevated = RpLightElevated,
        input = RpLightInput,
        hover = RpLightHover,
        lineSubtle = RpLightLineSubtle,
        line = RpLightLine,
        lineStrong = RpLightLineStrong,
        ink = RpLightInk,
        inkStrong = RpLightInkStrong,
        secondary = RpLightSecondary,
        muted = RpLightMuted,
        controlBg = Color(0xFF171717),
        controlFg = Color(0xFFFAFAFA),
        accent = RpLightAccent,
        ok = RpOk,
        warn = RpWarn,
        err = RpErr,
        navActiveBg = Color(0xFFFFFFFF),
        navActiveBorder = Color(0x1A171717),
        navActiveInk = Color(0xFF171717)
    )
}

fun countryCodeToFlagEmoji(code: String): String {
    val clean = code.trim().uppercase()
    if (clean.length != 2 || !clean[0].isLetter() || !clean[1].isLetter()) return ""
    val first = 0x1F1E6 + (clean[0].code - 'A'.code)
    val second = 0x1F1E6 + (clean[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

/**
 * Flat matte Rift segmented control (no blur, no glass gradients, crisp 1dp border).
 */
@Composable
fun RiftSegmentedControl(
    p: RpPalette,
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    icons: Map<String, androidx.compose.ui.graphics.vector.ImageVector> = emptyMap()
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val reducedMotion = !inPreview && RiftGlobeConfig.isReducedMotion(context)
    val selectedIndex = options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(RiftRadius.Pill),
        color = p.input,
        border = BorderStroke(1.dp, p.line)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val count = options.size.coerceAtLeast(1)
            val segWidth = maxWidth / count
            val indicatorOffset by animateDpAsState(
                targetValue = segWidth * selectedIndex,
                animationSpec = tween(if (reducedMotion) 0 else 180),
                label = "rift_seg_offset"
            )
            val itemShape = RoundedCornerShape(RiftRadius.Pill)
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(itemShape)
                    .background(p.elevated)
                    .border(1.dp, p.lineStrong, itemShape)
            )
            Row(Modifier.fillMaxSize()) {
                options.forEach { (key, title) ->
                    val isSelected = key == selectedKey ||
                        (selectedIndex == 0 && key == options.first().first && options.none { it.first == selectedKey })
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) p.ink else p.muted,
                        animationSpec = tween(if (reducedMotion) 0 else 140),
                        label = "rift_seg_text"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(itemShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    if (!isSelected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(key)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val icon = icons[key]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (icon != null) {
                                Icon(icon, null, Modifier.size(14.dp), tint = textColor)
                            }
                            Text(
                                text = title,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = textColor,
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

private val DarkScheme = darkColorScheme(
    primary = RpDarkAccent,
    onPrimary = Color.White,
    background = RpDarkPage,
    onBackground = RpDarkInk,
    surface = RpDarkCard,
    onSurface = RpDarkInk,
    surfaceVariant = RpDarkPanel,
    onSurfaceVariant = RpDarkMuted,
    outline = RpDarkLine,
    error = RpErrDark
)

private val LightScheme = lightColorScheme(
    primary = RpLightAccent,
    onPrimary = Color.White,
    background = RpLightPage,
    onBackground = RpLightInk,
    surface = RpLightCard,
    onSurface = RpLightInk,
    surfaceVariant = RpLightPanel,
    onSurfaceVariant = RpLightMuted,
    outline = RpLightLine,
    error = RpErr
)

@Composable
fun RiftTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val bgColor = if (darkTheme) RpDarkPage else RpLightPage
            @Suppress("DEPRECATION")
            window.statusBarColor = bgColor.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = bgColor.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        content = content
    )
}

package com.maisonchahyn.pc

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Palette(val bg: Color, val card: Color, val text: Color, val sub: Color, val fill: Color, val line: Color, val dark: Boolean)

val LightPalette = Palette(Color(0xFFF2F2F7), Color.White, Color(0xFF000000), Color(0xFF6C6C70), Color(0xFFE5E5EA), Color(0x1F3C3C43), false)
val DarkPalette = Palette(Color.Black, Color(0xFF1C1C1E), Color.White, Color(0xFF98989F), Color(0xFF2C2C2E), Color(0x40545458), true)
val LocalPalette = staticCompositionLocalOf { LightPalette }
val pal @Composable get() = LocalPalette.current

val Blue = Color(0xFF0A84FF)
val Green = Color(0xFF30B158)
val Orange = Color(0xFFFF9500)
val Red = Color(0xFFFF3B30)
val Purple = Color(0xFFAF52DE)
val Indigo = Color(0xFF5856D6)
val Teal = Color(0xFF30A5C7)
val Gray = Color(0xFF8E8E93)

@Composable
fun PcTheme(content: @Composable () -> Unit) {
    val p = if (isSystemInDarkTheme()) DarkPalette else LightPalette
    val scheme = if (p.dark) darkColorScheme(primary = Blue, background = p.bg, surface = p.card, surfaceContainerHigh = p.fill, onSurface = p.text)
    else lightColorScheme(primary = Blue, background = p.bg, surface = p.card, surfaceContainerHigh = p.card, onSurface = p.text)
    CompositionLocalProvider(LocalPalette provides p) { MaterialTheme(scheme, content = content) }
}

@Composable
fun T(
    text: String, size: Int = 17, color: Color = pal.text, weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, align: TextAlign? = null,
) = Text(text, modifier, color, size.sp, fontWeight = weight, maxLines = lines, overflow = TextOverflow.Ellipsis,
    textAlign = align, lineHeight = (size * 1.28f).sp, letterSpacing = if (size > 24) (-0.5).sp else (-0.2).sp)

@Composable
fun Title(text: String, trailing: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    T(text, 32, weight = FontWeight.Bold, modifier = Modifier.weight(1f), lines = 1)
    trailing()
}

@Composable
fun Header(text: String) = T(text, 14, pal.sub, FontWeight.Medium, Modifier.padding(start = 16.dp, top = 22.dp, bottom = 7.dp))

@Composable
fun Footer(text: String) = T(text, 13, pal.sub, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp))

@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(pal.card), content = content)

@Composable
fun Line(start: Dp = 60.dp) = Box(Modifier.fillMaxWidth().padding(start = start).height(0.7.dp).background(pal.line))

@Composable
fun Badge(icon: ImageVector, color: Color, size: Dp = 31.dp) = Box(
    Modifier.size(size).clip(RoundedCornerShape(size * 0.27f)).background(color), Alignment.Center,
) { Icon(icon, null, Modifier.size(size * 0.62f), Color.White) }

@Composable
fun Row_(
    title: String, icon: ImageVector? = null, color: Color = Blue, sub: String? = null, value: String? = null,
    titleColor: Color = pal.text, chevron: Boolean = false, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {},
) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) { Badge(icon, color); Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
        T(title, color = titleColor, lines = 1)
        if (sub != null) T(sub, 13, pal.sub, lines = 2)
    }
    if (value != null) T(value, 16, pal.sub, modifier = Modifier.padding(start = 10.dp), lines = 1)
    trailing()
    if (chevron) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = pal.sub.copy(alpha = .6f))
}

@Composable
fun Toggle(on: Boolean, change: (Boolean) -> Unit) = Switch(on, change, colors = SwitchDefaults.colors(
    checkedTrackColor = Green, checkedThumbColor = Color.White, uncheckedTrackColor = pal.fill,
    uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent, checkedBorderColor = Color.Transparent))

/** Petit rétrécissement au toucher, avec vibration. */
@Composable
fun Press(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) .95f else 1f, label = "press")
    val haptic = LocalHapticFeedback.current
    Box(modifier.scale(s).clickable(source, null) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
        Alignment.Center, content = content)
}

@Composable
fun BigButton(text: String, color: Color = Blue, textColor: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) =
    Press({ if (enabled) onClick() }, Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (enabled) color else pal.fill).heightIn(min = 52.dp), Alignment.Center) {
            T(text, 17, if (enabled) textColor else pal.sub, FontWeight.SemiBold)
        }
    }

@Composable
fun Ring(value: Float, color: Color, size: Dp, content: @Composable () -> Unit) {
    val v by animateFloatAsState(value.coerceIn(0f, 1f), label = "ring")
    val track = pal.fill
    Box(Modifier.size(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width * .1f
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(track, 0f, 360f, false, Offset(w / 2, w / 2), s, style = Stroke(w))
            if (v > 0) drawArc(color, -90f, 360 * v, false, Offset(w / 2, w / 2), s, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

@Composable
fun Bar(value: Float, color: Color) {
    val v by animateFloatAsState(value.coerceIn(0f, 1f), label = "bar")
    Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(pal.fill)) {
        Box(Modifier.fillMaxWidth(v).fillMaxHeight().clip(CircleShape).background(color))
    }
}

/** Sélecteur segmenté façon iOS. */
@Composable
fun Segments(items: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.fill).padding(3.dp),
) {
    items.forEachIndexed { i, s ->
        val bg by animateColorAsState(if (i == selected) (if (pal.dark) Color(0xFF636366) else Color.White) else Color.Transparent, label = "seg")
        Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(bg).clickable { onSelect(i) }.padding(vertical = 9.dp), Alignment.Center) {
            T(s, 14, weight = if (i == selected) FontWeight.SemiBold else FontWeight.Medium, lines = 1)
        }
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, danger: Boolean = true, close: () -> Unit, go: () -> Unit) = AlertDialog(
    onDismissRequest = close, shape = RoundedCornerShape(26.dp), containerColor = if (pal.dark) pal.fill else pal.card,
    title = { T(title, 20, weight = FontWeight.SemiBold) }, text = { T(text, 15, pal.sub) },
    confirmButton = { TextButton({ close(); go() }) { T(action, 17, if (danger) Red else Blue, FontWeight.SemiBold) } },
    dismissButton = { TextButton(close) { T("Annuler", 17, Blue) } })

@Composable
fun Empty(text: String) = T(text, 15, pal.sub, modifier = Modifier.fillMaxWidth().padding(28.dp), align = TextAlign.Center)

fun size(b: Long): String = when {
    b >= 1L shl 40 -> "%.1f To".format(b / 1099511627776.0)
    b >= 1L shl 30 -> "%.1f Go".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f Mo".format(b / 1048576.0)
    b >= 1024 -> "${b / 1024} Ko"
    else -> "$b o"
}

fun duration(s: Long): String = when {
    s >= 86400 -> "${s / 86400} j ${s % 86400 / 3600} h"
    s >= 3600 -> "${s / 3600} h ${"%02d".format(s % 3600 / 60)}"
    else -> "${s / 60} min"
}

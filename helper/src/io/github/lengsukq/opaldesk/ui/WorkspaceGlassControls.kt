package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Insets share the parent glass. Never re-sample the wallpaper for each scrolling row. */
@Composable
internal fun Modifier.workspaceGlass(shape: Shape = OpalShapes.control, selected: Boolean = false): Modifier {
    val colors = LocalOpalColors.current
    val solid = LocalDesktopChromeAppearance.current.glass <= 0
    val dark = colors.isDark
    val tint = if (selected) colors.accentBlue else colors.accentCyan
    val fill = remember(colors, solid, selected) {
        val top = Color.White.copy(alpha = if (dark) .09f else .76f)
        val bottom = tint.copy(alpha = when {
            selected -> if (dark) .25f else .17f
            dark -> .04f
            else -> .06f
        })
        val base = if (solid) colors.bgElevated else Color.Transparent
        Brush.linearGradient(listOf(
            (if (selected) tint.copy(alpha = .10f).compositeOver(top) else top).compositeOver(base),
            bottom.compositeOver(if (dark) base else Color.White.copy(alpha = .44f).compositeOver(base)),
        ))
    }
    return clip(shape).background(fill).border(.8.dp, OpalPalette.LiquidGlassRim, shape)
}

/** Short control labels can wrap at large font scales rather than hiding the action verb. */
@Composable
internal fun WorkspaceAction(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = false, enabled: Boolean = true, danger: Boolean = false,
) {
    val shape = OpalShapes.capsule
    val accent = if (danger) OpalPalette.AccentDanger else OpalPalette.AccentBlue
    val prominent = primary && enabled
    val surface = if (prominent) {
        val shades = remember(accent) {
            val top = hostReadableAccent(accent, Color.White)
            Brush.linearGradient(listOf(top, lerp(top, Color.Black, .22f)))
        }
        modifier.clip(shape).background(shades).border(.9.dp, OpalPalette.LiquidGlassRim, shape)
    } else modifier.workspaceGlass(shape)
    val ink = when {
        !enabled -> OpalPalette.TextSecondary
        prominent -> Color.White
        danger -> OpalPalette.AccentDanger
        else -> OpalPalette.TextPrimary
    }
    Box(surface.semantics { role = Role.Button }.desktopMotionClick(enabled, onClick)
        .heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center) {
        OpalText(label, color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun WorkspaceCheck() {
    val accent = OpalPalette.AccentBlue
    val fill = remember(accent) { hostReadableAccent(accent, Color.White) }
    Canvas(Modifier.size(20.dp)) {
        drawCircle(fill)
        val mid = Offset(size.width * .43f, size.height * .66f)
        val stroke = 1.8.dp.toPx()
        drawLine(Color.White, Offset(size.width * .25f, size.height * .49f), mid, stroke, StrokeCap.Round)
        drawLine(Color.White, mid, Offset(size.width * .75f, size.height * .34f), stroke, StrokeCap.Round)
    }
}

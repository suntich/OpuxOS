package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastDockPreferences
import io.github.lengsukq.opaldesk.window.CastHandlePainter
import io.github.lengsukq.opaldesk.window.CastHandleStyle
import kotlin.math.roundToInt

@Composable
internal fun CastHandleSettings(preferences: CastDockPreferences) {
    var saved by remember(preferences) { mutableStateOf(preferences.handleStyle) }
    var draft by remember(saved) { mutableStateOf<CastHandleStyle?>(null) }
    fun save(style: CastHandleStyle) {
        saved = style.bounded()
        preferences.handleStyle = saved
    }
    val preview = draft ?: saved
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OpalText(packStringResource(R.string.cast_handle_title), fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(
            Color(0xFF275487), Color(0xFF176E82), Color(0xFF504779),
        )), RoundedCornerShape(18.dp)).padding(vertical = 6.dp)) {
            for (id in listOf(R.string.cast_handle_live, R.string.cast_handle_idle)) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    CastHandleVisual(preview, modifier = Modifier.size((CastHandleStyle.DIAMETER.last + 12).dp),
                        idle = { if (id == R.string.cast_handle_idle) 1f else 0f })
                    OpalText(packStringResource(id), fontSize = 12.sp, color = Color.White)
                }
            }
        }
        OpalText(packStringResource(R.string.cast_handle_hint), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        @Composable
        fun slider(id: Int, range: IntRange, suffix: String, get: (CastHandleStyle) -> Int, change: (Int) -> CastHandleStyle) {
            val label = packStringResource(id)
            val amount = get(preview).toString() + suffix
            OpalText("$label  ·  $amount", fontSize = 13.sp, color = OpalPalette.TextSecondary)
            OpalGlassSlider(
                value = get(saved).toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(),
                onDraft = { value -> draft = value?.let { change(it.roundToInt()) } },
                onCommit = { save(change(it.roundToInt())) },
                modifier = Modifier.fillMaxWidth().height(48.dp).semantics {
                    contentDescription = label
                    stateDescription = amount
                },
            )
        }
        slider(R.string.cast_handle_size, CastHandleStyle.DIAMETER, " dp", { it.diameterDp }) { saved.copy(diameterDp = it) }
        slider(R.string.cast_handle_fill, CastHandleStyle.FILL, "%", { it.idleFillTransparency }) { saved.copy(idleFillTransparency = it) }
        slider(R.string.cast_handle_rim, CastHandleStyle.RIM, "%", { it.idleRimTransparency }) { saved.copy(idleRimTransparency = it) }
        OpalButton(label = packStringResource(R.string.cast_handle_reset), onClick = { save(CastHandleStyle()) },
            filled = false, modifier = Modifier.align(Alignment.End).height(48.dp))
    }
}

@Composable
internal fun CastHandleVisual(
    style: CastHandleStyle,
    edge: CastDockEdge? = null,
    highlight: Boolean = false,
    mic: Boolean = false,
    camera: Boolean = false,
    modifier: Modifier = Modifier,
    idle: () -> Float,
) {
    val density = LocalDensity.current.density
    val dark = OpalPalette.isDark
    val ink = OpalPalette.TextPrimary.toArgb()
    val accent = OpalPalette.AccentBlue.toArgb()
    val micTint = OpalPalette.AccentEmerald
    val cameraTint = OpalPalette.AccentCyan
    val painter = remember(density, dark, ink, accent) { CastHandlePainter(density, dark, ink, accent) }
    Canvas(modifier.size(style.targetDp.dp)) {
        painter.draw(drawContext.canvas.nativeCanvas, size.width, size.height, style, edge, idle(), highlight)
        if (mic || camera) {
            val y = painter.centerY + style.diameterDp.dp.toPx() * .16f
            if (mic) drawCircle(micTint, 2.dp.toPx(), Offset(painter.centerX - 3.dp.toPx(), y))
            if (camera) drawCircle(cameraTint, 2.dp.toPx(), Offset(painter.centerX + 3.dp.toPx(), y))
        }
    }
}

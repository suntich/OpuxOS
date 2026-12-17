package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.bar.BarIconPreferences
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.bar.DockActionIcon
import io.github.lengsukq.opaldesk.bar.TopActionIcon
import io.github.lengsukq.opaldesk.bar.rememberDockIcons
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.OnlineWallpaperFile
import io.github.lengsukq.opaldesk.prefs.WallpaperStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.WorkspaceSlotAppearance
import io.github.lengsukq.opaldesk.prefs.WorkspaceWallpaper
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.resolveSlotWallpaperSpec

/** This is a static-size sample desktop, never an app task or a second live workspace. */
@Composable
internal fun SlotDesktopAppearancePreview(appearance: WorkspaceSlotAppearance, short: Boolean) {
    val wallpaper by AppPrefs.wallpaperPresetFlow.collectAsState()
    val spec = resolveSlotWallpaperSpec(appearance.wallpaper, wallpaper, OpalPalette.isDark)
    val sharedIcons = rememberDockIcons(useSlotOverride = false)
    val icons = appearance.barIcons?.let(::BarIconPreferences) ?: sharedIcons
    val frame = RoundedCornerShape(19.dp)
    // Use the built-in sample for shared wallpaper. Never surface an unrelated private image in setup.
    val wallpaperPath = OnlineWallpaperFile.path(LocalContext.current, appearance.onlineWallpaperId)
        .takeIf { appearance.wallpaper == WorkspaceWallpaper.ONLINE }
    val thumbnail by produceState<ImageBitmap?>(null, wallpaperPath) {
        value = wallpaperPath?.let { withContext(Dispatchers.IO) { WallpaperStorage.loadCachedWallpaper(it) } }
    }
    val tint = OpalPalette.TextPrimary
    val glass = OpalPalette.GlassHeaderFocused.copy(alpha = if (OpalPalette.isDark) .61f else .63f)
    Box(Modifier.fillMaxWidth().height(if (short) 108.dp else 148.dp).clip(frame).background(Brush.linearGradient(spec.stops))
        .border(1.dp, OpalPalette.BorderSubtle, frame).clearAndSetSemantics { }) {
        if (appearance.wallpaper != WorkspaceWallpaper.SOLID) {
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width * .28f, size.height * .24f)
                drawCircle(Brush.radialGradient(listOf(spec.glowA, Color.Transparent), center, size.width * .55f),
                    radius = size.width * .55f, center = center)
            }
        }
        thumbnail?.takeIf { wallpaperPath != null }?.let {
            Image(it, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        Row(Modifier.fillMaxWidth().background(glass).padding(horizontal = 9.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OpalText(stringResource(R.string.window_chrome_preview), fontSize = 9.sp, color = OpalPalette.TextSecondary)
            Spacer(Modifier.weight(1f))
            for (id in listOf("search", "notification", "control")) {
                TopActionIcon(id, icons.style(BarKind.TOP, id), tint, 12.dp)
            }
        }
        ExampleWindow(appearance.windowChrome == WindowChromeStyle.MINIMAL, Modifier.align(Alignment.Center)
            .fillMaxWidth(.56f).height(if (short) 61.dp else 80.dp))
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).background(glass, RoundedCornerShape(7.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            for (id in listOf("apps", "shelf", "settings")) DockActionIcon(id, icons, tint, 13.dp)
        }
    }
}

@Composable
private fun ExampleWindow(minimal: Boolean, modifier: Modifier) {
    val surface = OpalPalette.WindowCanvasBg
    val header = OpalPalette.GlassHeaderFocused
    val rim = OpalPalette.BorderSubtle
    val grip = OpalPalette.TextSecondary
    val shape = RoundedCornerShape(7.dp)
    val headerFraction = if (minimal) .22f * COMPACT_WINDOW_HEADER_DP /
        io.github.lengsukq.opaldesk.protocol.CompositorGeometry.HEADER_HEIGHT_DP else .22f
    BoxWithConstraints(modifier.clip(shape).border(1.dp, rim, shape).background(surface)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (minimal) {
                drawRoundRect(grip, Offset(w * .44f, h * headerFraction / 2f - 1.dp.toPx()), Size(w * .12f, 2.dp.toPx()), CornerRadius(2.dp.toPx()))
                drawLine(grip, Offset(w * .93f, h * .90f), Offset(w * .96f, h * .84f), 1.dp.toPx())
            } else {
                drawRect(header, size = Size(w, h * headerFraction))
                listOf(Color(0xFFFF605C), Color(0xFFFFBD44), Color(0xFF00CA4E)).forEachIndexed { i, color ->
                    drawCircle(color, 2.dp.toPx(), Offset(w * (.085f + i * .052f), h * .12f))
                }
            }
            repeat(2) { i ->
                drawRoundRect(rim, Offset(w * .08f, h * (.53f + i * .14f)), Size(w * (.74f - i * .13f), h * .07f),
                    CornerRadius(2.dp.toPx()))
            }
        }
        Row(Modifier.padding(start = 9.dp, end = 8.dp, top = maxHeight * (headerFraction + .05f)), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OpalGlyphIcon(ChromeGlyph.FILE_SHELF, grip, 9.dp)
            OpalText(stringResource(R.string.window_chrome_preview_window), fontSize = 9.sp, color = grip, maxLines = 1)
        }
    }
}

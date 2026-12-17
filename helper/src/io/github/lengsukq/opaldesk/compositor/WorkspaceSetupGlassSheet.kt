package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.bar.BarActionIcon
import io.github.lengsukq.opaldesk.bar.BarIconStyle
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.WorkspaceSlotAppearance
import io.github.lengsukq.opaldesk.prefs.WorkspaceWallpaper
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

@Composable
internal fun WorkspaceSetupGlassSheet(
    slotName: String, appearance: WorkspaceSlotAppearance, saving: Boolean, onPreview: (WorkspaceSlotAppearance) -> Unit,
    onOpenOnline: () -> Unit, onSkip: () -> Unit, onApply: () -> Unit,
) {
    SetupAtmosphere(appearance.wallpaper) {
        val short = maxHeight < 460.dp
        val wide = maxWidth >= 700.dp || (short && maxWidth >= 600.dp)
        val safeMargin = if (short || maxWidth < 375.dp) 12.dp else 20.dp
        Column(Modifier.padding(safeMargin).widthIn(max = if (wide) 776.dp else 552.dp).fillMaxWidth()
            .setupGlass(RoundedCornerShape(32.dp), elevation = 22.dp, isSheet = true)
            .padding(horizontal = if (maxWidth < 375.dp) 15.dp else 22.dp, vertical = if (short) 13.dp else 18.dp)) {
            val hero: @Composable () -> Unit = {
                SetupHeading(slotName)
                SlotDesktopAppearancePreview(appearance, short = short)
            }
            val controls: @Composable () -> Unit = {
                SetupIconSets(appearance.barIcons, !saving) { onPreview(appearance.copy(barIcons = it)) }
                SetupWindowStyles(appearance.windowChrome ?: WindowChromeStyle.STANDARD, !saving) {
                    onPreview(appearance.copy(windowChrome = it))
                }
                SetupWallpapers(appearance.wallpaper, !saving, onOpenOnline) {
                    onPreview(appearance.copy(wallpaper = it, onlineWallpaperId = null))
                }
            }
            val spacing = Arrangement.spacedBy(if (short) 8.dp else 12.dp)
            Column(Modifier.weight(1f, fill = false).desktopVerticalScroll(rememberScrollState()), verticalArrangement = spacing) {
                if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(.90f), verticalArrangement = spacing) { hero() }
                    Column(Modifier.weight(1.10f), verticalArrangement = spacing) { controls() }
                } else {
                    hero()
                    controls()
                }
            }
            Spacer(Modifier.height(10.dp))
            SetupActions(!saving, onSkip, onApply)
        }
    }
}

@Composable
private fun SetupAtmosphere(wallpaper: WorkspaceWallpaper?, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    val isDark = OpalPalette.isDark
    val spec = resolveSlotWallpaperSpec(wallpaper, 0, isDark)
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val backdrop = remember(spec, viewport, origin) {
        OpalGlassBackdropState(gradientStops = spec.stops, glowA = spec.glowA, glowB = spec.glowB,
            glowC = spec.glowC, rootSize = viewport, rootOriginInRoot = origin, active = viewport != IntSize.Zero)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.linearGradient(spec.stops))
        .onGloballyPositioned { viewport = it.size; origin = it.positionInRoot() }
        .pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val lower = Offset(size.width * .77f, size.height * .78f)
            val upper = Offset(size.width * .23f, size.height * .23f)
            val radius = size.maxDimension * .67f
            drawCircle(Brush.radialGradient(listOf(spec.glowA, Color.Transparent), upper, radius), radius, upper)
            drawCircle(Brush.radialGradient(listOf(spec.glowB, Color.Transparent), lower, radius), radius, lower)
        }
        CompositionLocalProvider(LocalOpalGlassBackdrop provides backdrop) { content() }
    }
}

@Composable
private fun Modifier.setupGlass(shape: Shape, selected: Boolean = false, elevation: androidx.compose.ui.unit.Dp = 0.dp,
    isSheet: Boolean = false): Modifier {
    val dark = OpalPalette.isDark
    val glass = LocalDesktopChromeAppearance.current.glass > 0
    val neutral = if (dark) Color(0xFF172132) else Color(0xFFF1F5FB)
    val tint = OpalPalette.AccentCyan
    val fill = when {
        !glass -> SolidColor(if (selected) OpalPalette.ChipActiveFill else OpalPalette.GlassPopover)
        isSheet -> Brush.verticalGradient(listOf(neutral.copy(alpha = .69f), neutral.copy(alpha = .77f)))
        selected -> Brush.verticalGradient(listOf(tint.copy(alpha = if (dark) .26f else .20f),
            neutral.copy(alpha = if (dark) .33f else .12f)))
        else -> Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) .11f else .45f),
            neutral.copy(alpha = if (dark) .28f else .12f)))
    }
    return liquidGlassSurface(shape, fill, rim = OpalPalette.LiquidGlassRim, elevation = elevation,
        borderWidth = if (isSheet) .9.dp else .65.dp,
        effectAlphaScale = if (!glass) 0f else if (isSheet) .84f else .43f)
}

@Composable
private fun SetupHeading(slotName: String) {
    val shape = RoundedCornerShape(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(25.dp).setupGlass(shape), contentAlignment = Alignment.Center) {
                OpalGlyphIcon(ChromeGlyph.HOME_DESKTOP, OpalPalette.TextSecondary, 14.dp)
            }
            OpalText(slotName, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OpalPalette.TextSecondary)
        }
        Spacer(Modifier.height(2.dp))
        OpalText(stringResource(R.string.window_chrome_setup_title), fontSize = 21.sp, fontWeight = FontWeight.Bold)
        OpalText(stringResource(R.string.window_chrome_setup_subtitle), fontSize = 11.sp, color = OpalPalette.TextSecondary,
            lineHeight = 15.sp)
    }
}

@Composable
private fun SetupIconSets(selected: BarIconStyle?, enabled: Boolean, onSelect: (BarIconStyle?) -> Unit) {
    val usual = listOf(null to stringResource(R.string.window_chrome_shared_icons),
        BarIconStyle.ROUND to stringResource(R.string.window_chrome_round_icons),
        BarIconStyle.DUO to stringResource(R.string.window_chrome_duo_icons))
    val options = if (selected == BarIconStyle.CLASSIC) usual +
        (BarIconStyle.CLASSIC to stringResource(R.string.window_chrome_classic_icons)) else usual
    SetupOptionGroup(stringResource(R.string.window_chrome_icon_theme), selected, options, enabled, onSelect) { choice ->
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val tint = OpalPalette.TextPrimary
            BarActionIcon(ChromeGlyph.NOTIFICATIONS, choice ?: BarIconStyle.CLASSIC, tint, 15.dp)
            BarActionIcon(ChromeGlyph.SETTINGS, choice ?: BarIconStyle.CLASSIC, tint, 15.dp)
        }
    }
}

@Composable
private fun SetupWindowStyles(selected: WindowChromeStyle, enabled: Boolean, onSelect: (WindowChromeStyle) -> Unit) {
    SetupOptionGroup(stringResource(R.string.window_chrome_style), selected,
        listOf(WindowChromeStyle.STANDARD to stringResource(R.string.window_chrome_standard),
            WindowChromeStyle.MINIMAL to stringResource(R.string.window_chrome_minimal)), enabled, onSelect) { mode ->
        val stroke = OpalPalette.TextSecondary
        Canvas(Modifier.width(48.dp).height(15.dp)) {
            drawRoundRect(stroke.copy(alpha = .15f), cornerRadius = CornerRadius(4.dp.toPx()))
            if (mode == WindowChromeStyle.MINIMAL) {
                drawRoundRect(stroke, Offset(size.width * .33f, size.height * .24f),
                    Size(size.width * .34f, 1.5.dp.toPx()), CornerRadius(1.dp.toPx()))
                drawLine(stroke, Offset(size.width * .82f, size.height * .8f), Offset(size.width * .9f, size.height * .6f),
                    1.dp.toPx(), StrokeCap.Round)
            } else {
                listOf(Color(0xFFFF605C), Color(0xFFFFBD44), Color(0xFF00CA4E)).forEachIndexed { i, color ->
                    drawCircle(color, 1.65.dp.toPx(), Offset(size.width * (.15f + .12f * i), size.height * .37f))
                }
            }
        }
    }
}

@Composable
private fun SetupWallpapers(selected: WorkspaceWallpaper?, enabled: Boolean, onBrowse: () -> Unit,
    onSelect: (WorkspaceWallpaper?) -> Unit) {
    SetupOptionGroup(stringResource(R.string.window_chrome_wallpaper), selected,
        listOf(null to stringResource(R.string.window_chrome_shared_wallpaper),
            WorkspaceWallpaper.GLACIER to stringResource(R.string.window_chrome_glacier),
            WorkspaceWallpaper.SOLID to stringResource(R.string.window_chrome_solid)), enabled, onSelect,
        trailingHeader = {
            val text = stringResource(if (selected == WorkspaceWallpaper.ONLINE) R.string.window_chrome_online_selected
                else R.string.window_chrome_browse_online)
            Row(Modifier.clickable(enabled, role = Role.Button, onClick = onBrowse).heightIn(min = 38.dp)
                .padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                OpalText(text, color = OpalPalette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }) { wallpaper ->
        val spec = resolveSlotWallpaperSpec(wallpaper, 0, OpalPalette.isDark)
        Box(Modifier.width(36.dp).height(15.dp).background(Brush.linearGradient(spec.stops), RoundedCornerShape(5.dp)))
    }
}

@Composable
private fun <T> SetupOptionGroup(
    title: String, selected: T, options: List<Pair<T, String>>, enabled: Boolean, onSelect: (T) -> Unit,
    trailingHeader: (@Composable () -> Unit)? = null, picture: @Composable (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            OpalText(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = OpalPalette.TextPrimary)
            trailingHeader?.invoke()
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (value, label) ->
                val active = value == selected
                Box(Modifier.weight(1f).heightIn(min = 56.dp).setupGlass(RoundedCornerShape(16.dp), active)
                    .selectable(active, enabled, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(horizontal = 3.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    if (active) SetupSelectionMark(Modifier.align(Alignment.TopEnd).padding(end = 1.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.clearAndSetSemantics { }) { picture(value) }
                        OpalText(label, fontSize = 11.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            lineHeight = 13.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupSelectionMark(modifier: Modifier) {
    val ink = OpalPalette.TextPrimary
    Canvas(modifier.size(10.dp).background(ink.copy(alpha = .12f), CircleShape)) {
        val mid = Offset(size.width * .44f, size.height * .66f)
        val stroke = 1.dp.toPx()
        drawLine(ink, Offset(size.width * .24f, size.height * .49f), mid, stroke, StrokeCap.Round)
        drawLine(ink, mid, Offset(size.width * .77f, size.height * .30f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun SetupActions(enabled: Boolean, onSkip: () -> Unit, onApply: () -> Unit) {
    val dark = OpalPalette.isDark
    val primaryFill = if (dark) Color(0xFFBCE9F2) else Color(0xFF1C4454)
    val primaryInk = if (dark) Color(0xFF0C2631) else Color.White
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.heightIn(min = 48.dp).clickable(enabled, role = Role.Button, onClick = onSkip)
            .padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
            OpalText(stringResource(R.string.window_chrome_skip), fontSize = 12.sp, color = OpalPalette.TextSecondary,
                fontWeight = FontWeight.Medium)
        }
        Box(Modifier.heightIn(min = 48.dp).widthIn(min = 91.dp)
            .liquidGlassSurface(CircleShape, fill = SolidColor(primaryFill), rim = OpalPalette.LiquidGlassRim,
                borderWidth = .65.dp, elevation = 6.dp, effectAlphaScale = .25f)
            .clickable(enabled, role = Role.Button, onClick = onApply).padding(horizontal = 15.dp),
            contentAlignment = Alignment.Center) {
            OpalText(stringResource(R.string.window_chrome_apply), fontSize = 14.sp, color = primaryInk, fontWeight = FontWeight.SemiBold)
        }
    }
}

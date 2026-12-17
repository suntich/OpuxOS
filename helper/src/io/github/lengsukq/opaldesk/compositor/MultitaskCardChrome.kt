package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*

/** Main apps keep the entire input surface; only preview tiles and toolbar icons own drags. */
@Composable
internal fun MultitaskCardChrome(
    ui: WorkspaceUiState, layout: MultitaskLayout, window: CompositorWindow, title: String, secondary: Boolean,
) {
    val id = window.windowId
    val state = ui.multitask
    val drag = state.drag
    val slot = layout.slots[id] ?: return
    val target = drag?.target == id
    val source = drag?.source == id
    if (!secondary) {
        if (layout.slots.size > 1 || target || source) {
            Box(Modifier.fillMaxSize().paneFeedback(layout, slot,
                focused = layout.mainIds.size > 1 && layout.split == null && window.focused,
                emphasized = false, target = target, source = source))
        }
        return
    }
    fun activate() {
        val target = BridgeClient.sceneFlow.value.windows.firstOrNull {
            it.windowId == id && it.appKey == window.appKey && !it.isMinimized
        } ?: return
        if (!ui.multitaskRequested || state.interacting || state.launchInProgress) return
        ui.dexSettingsFocused = false
        WorkspaceWindowActions.focus(ui, target)
    }
    val label = stringResource(R.string.multitask_activate, title)
    val earlier = stringResource(R.string.multitask_earlier)
    val later = stringResource(R.string.multitask_later)
    val index = layout.order.indexOf(id)
    fun move(delta: Int): Boolean {
        if (state.order != layout.order || index < layout.mainIds.size || index + delta !in layout.mainIds.size until layout.order.size) return false
        state.order = state.order.toMutableList().apply { removeAt(index); add(index + delta, id) }
        return true
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val emphasized = drag == null && (hovered || focused || pressed)
    Box(Modifier.fillMaxSize().then(rememberMultitaskSource(ui, layout, window))
        .pointerHoverIcon(PointerIcon.Hand)
        .paneFeedback(layout, slot, false, emphasized, target, source)
        .semantics {
            contentDescription = label
            customActions = buildList {
                if (index > layout.mainIds.size) add(CustomAccessibilityAction(earlier) { move(-1) })
                if (index < layout.order.lastIndex) add(CustomAccessibilityAction(later) { move(1) })
            }
        }.clickable(interactionSource = interaction, indication = null, onClickLabel = label, onClick = ::activate)) {
        PreviewIdentity(slot, window)
    }
}

/** The viewport is never scaled or cropped to fit a badge. Use existing letterboxing first;
 * leave dense, edge-to-edge thumbnails untouched when a badge would obscure details. */
internal data class MultitaskPreviewMark(val iconDp: Float, val alignment: Alignment) {
    companion object {
        const val INSET = 4
        const val RIM = 2

        fun resolve(width: Int, height: Int, sourceW: Int, sourceH: Int, density: Float): MultitaskPreviewMark? {
            val short = minOf(width, height) / density
            if (short < 60f || !short.isFinite() || sourceW <= 0 || sourceH <= 0) return null
            val icon = (short * .16f).coerceIn(14f, 23f)
            val space = (icon + 2 * (RIM + INSET)) * density
            val (w, h) = MultitaskLayoutPolicy.contentFit(sourceW, sourceH, width, height)
            val placement = when {
                (height - h) / 2 >= space -> Alignment.BottomCenter
                (width - w) / 2 >= space -> Alignment.CenterStart
                short >= 92f -> Alignment.BottomStart
                else -> return null
            }
            return MultitaskPreviewMark(icon, placement)
        }
    }
}

@Composable
private fun BoxScope.PreviewIdentity(slot: WindowRect, window: CompositorWindow) {
    // Passive previews already have their own fallback icon or sleep indicator.
    if (!window.isLive || !window.taskVerified) return
    val density = LocalDensity.current.density
    val mark = remember(slot, window.contentWidth, window.contentHeight, density) {
        MultitaskPreviewMark.resolve(slot.width, slot.height, window.contentWidth, window.contentHeight, density)
    } ?: return
    val shape = RoundedCornerShape((mark.iconDp * .25f + MultitaskPreviewMark.RIM).dp)
    val fill = if (LocalDesktopChromeAppearance.current.glass > 0) OpalPalette.GlassSurface
        else OpalPalette.BgElevated
    Box(Modifier.align(mark.alignment).padding(MultitaskPreviewMark.INSET.dp)
        .background(fill, shape).border(.75.dp, OpalPalette.BorderSubtle, shape)
        .padding(MultitaskPreviewMark.RIM.dp)) {
        MultitaskIcon(window.pkg, window.userId, window.profileType, mark.iconDp.dp)
    }
}

/** All seams are painted once, including the bottom of custom multi-row main panes.
 * Feedback is draw-only: no clipping of the application or changes in pointer coordinates. */
@Composable
private fun Modifier.paneFeedback(
    layout: MultitaskLayout, slot: WindowRect, focused: Boolean, emphasized: Boolean,
    target: Boolean, source: Boolean,
): Modifier {
    val tint = OpalPalette.AccentBlue
    val seam = OpalPalette.BorderSubtle
    val motion = LocalDesktopChromeAppearance.current
    val reveal = animateFloatAsState(if (emphasized || target || source) 1f else 0f,
        DesktopMotionStyle.FOCUS.spec(motion), label = "multitaskPane")
    return drawBehind {
        val edge = .6.dp.toPx().coerceAtLeast(1f)
        if (slot.right < layout.toolbar.right) {
            drawRect(seam, Offset(size.width - edge, 0f), Size(edge, size.height))
        }
        if (slot.bottom < layout.canvasBottom && slot.bottom != layout.toolbar.top) {
            drawRect(seam, Offset(0f, size.height - edge), Size(size.width, edge))
        }
        if (focused) {
            val length = minOf(size.width * .25f, 48.dp.toPx())
            drawRoundRect(tint, Offset((size.width - length) / 2f, 0f), Size(length, 2.dp.toPx()),
                CornerRadius(1.dp.toPx()))
        }
        val amount = reveal.value
        if (amount > 0f) {
            val color = if (source) Color.Black else tint
            drawRect(color.copy(alpha = amount * if (target || source) .13f else .045f))
            val stroke = if (target) 2.5.dp.toPx() else 1.5.dp.toPx()
            val radius = CornerRadius(minOf(12.dp.toPx(), size.minDimension * .10f))
            val box = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f))
            drawRoundRect(tint.copy(alpha = amount), Offset(stroke / 2, stroke / 2), box, radius, style = Stroke(stroke))
        }
    }
}

@Composable
internal fun MultitaskIcon(pkg: String, userId: Int, profile: String, size: Dp) {
    val icon = rememberCatalogAppIcon(pkg, userId, profile)
    if (icon != null) DesktopStyledAppIcon(bitmap = icon, preserveProfileBadge = userId > 0,
        contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size * .25f)))
    else OpalGlyphIcon(ChromeGlyph.APPS_GRID, tint = OpalPalette.TextSecondary, size = size)
}

@Composable
internal fun MultitaskButton(glyph: ChromeGlyph, label: String, size: Dp = MultitaskToolbar.TILE_DP.dp, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(OpalShapes.control).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = label }
        .desktopMotionClick(onClick = onClick), contentAlignment = Alignment.Center) {
        OpalGlyphIcon(glyph, tint = if (glyph == ChromeGlyph.CLOSE) OpalPalette.AccentDanger else OpalPalette.TextPrimary,
            size = MultitaskToolbar.GLYPH_DP.dp)
    }
}

/** Finger-following glass badge. Never reads a bitmap or remeasures the app on MOVE. */
@Composable
internal fun MultitaskDragBadge(ui: WorkspaceUiState, layout: MultitaskLayout, windows: Map<Int, CompositorWindow>) {
    val drag = ui.multitask.drag?.takeIf { it.layout == layout }
    var last by remember(layout) { mutableStateOf<MultitaskDrag?>(null) }
    val progress = remember(layout) { Animatable(0f) }
    val appearance = LocalDesktopChromeAppearance.current
    val motionEnabled = appearance.speed > 0
    SideEffect { if (drag != null) last = drag }
    LaunchedEffect(drag, layout, motionEnabled) {
        val previous = last
        if (drag == null && previous != null) {
            if (!previous.committed && motionEnabled) {
                progress.snapTo(0f)
                progress.animateTo(1f, DesktopMotionStyle.RELEASE.spec(appearance))
            }
            last = null
        }
    }
    val item = drag ?: last?.takeUnless { it.committed || !motionEnabled } ?: return
    val app = item.app
    val window = windows[item.source]
    if (app == null && window == null) return
    val target = item.target
    val closing = item.closeHovered
    val hint = when {
        target == null -> if (item.close == null) R.string.multitask_drag else R.string.multitask_drag_window
        app != null -> R.string.multitask_launch_drop
        layout.isMain(target) || layout.isMain(item.source) -> R.string.multitask_swap
        else -> R.string.multitask_move
    }
    val tone = if (target == null) OpalPalette.TextPrimary else OpalPalette.AccentBlue
    Row(
        Modifier.graphicsLayer {
            val p = if (drag == null) progress.value else 0f
            val lift = if (closing) 72.dp else 52.dp
            val origin = item.badgeOrigin(size.width, size.height, lift.toPx(), p)
            translationX = origin.x
            translationY = origin.y
            scaleX = 1f - p * .14f
            scaleY = scaleX
            alpha = 1f - p
        }.desktopMenuGlass(OpalShapes.capsule, elevation = 12.dp, overWindow = true)
            .padding(start = 8.dp, end = if (closing) 8.dp else 14.dp, top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (app != null) MultitaskIcon(app.pkg, app.userId, app.profileType, 30.dp)
        else if (window != null) MultitaskIcon(window.pkg, window.userId, window.profileType, 30.dp)
        if (!closing) OpalText(stringResource(hint), color = tone, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

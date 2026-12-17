package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.bar.BarComponentId
import io.github.lengsukq.opaldesk.bar.BarIconPreferences
import io.github.lengsukq.opaldesk.bar.DockActionIcon
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.bar.TopBarAppearance
import io.github.lengsukq.opaldesk.bar.TopBarBattery
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.ui.*

/** Reserve full-size controls and at least one shortcut. A narrow split can scroll either row. */
internal data class MultitaskToolbar(
    val twoRows: Boolean, val presetOnTop: Boolean, val extraControls: Boolean,
    val scrollControls: Boolean, val scrollAll: Boolean,
    val fullControls: Boolean, val showStatus: Boolean, val showLayoutName: Boolean,
) {
    companion object {
        const val TILE_DP = 44
        const val CONTROL_DP = 40
        const val GLYPH_DP = 20
        const val ICON_DP = 26
        const val PAGE_DP = 56
        // Leave room for a clock with seconds next to an external battery percentage and bolt.
        const val STATUS_DP = 140
        const val LAYOUT_DP = 108
        private const val BOTH_EDGES_DP = 8

        fun resolve(width: Float, height: Float, hasWindow: Boolean, paged: Boolean): MultitaskToolbar {
            val rows = height >= CONTROL_DP + TILE_DP - 1
            val preset = rows && width >= 290f
            val extra = !rows && hasWindow && width >= 520f
            val full = hasWindow && (rows || width >= MultitaskLayoutPolicy.WIDE_TOOLBAR_DP)
            val status = width >= if (rows) 460f else 760f
            val label = width >= if (rows) 600f else 900f
            val tools = when { full -> 4; extra -> 2; else -> 0 }
            val layoutSize = if (label) LAYOUT_DP else if (preset) CONTROL_DP else TILE_DP
            val statusSize = if (status) STATUS_DP else 0
            val top = BOTH_EDGES_DP + (2 + tools) * CONTROL_DP + (if (preset) layoutSize else 0) +
                statusSize + (if (width >= 360f) 32 else 0)
            val bottom = BOTH_EDGES_DP * 2 + TILE_DP * 2 + (if (paged) PAGE_DP else 0) +
                (if (!preset) layoutSize else 0) + (if (rows) 0 else (2 + tools) * TILE_DP + statusSize)
            return MultitaskToolbar(rows, preset, extra, rows && width < top, width < bottom,
                full, status, label)
        }
    }
}

/** One wallpaper lens shared by the entire bar. The app tiles never sample the live surfaces. */
@Composable
internal fun Modifier.multitaskBarGlass() = desktopMenuGlass(RectangleShape, elevation = 0.dp, overWindow = true)

/** Paint the inset without reducing the hit boxes or changing the split handle's center. */
@Composable
internal fun Modifier.multitaskControlBank(): Modifier {
    val fill = OpalPalette.ChipFill
    val edge = OpalPalette.BorderHairline
    return drawWithCache {
        val inset = Offset(1.dp.toPx(), 3.dp.toPx())
        val band = Size((size.width - 2 * inset.x).coerceAtLeast(0f), (size.height - 2 * inset.y).coerceAtLeast(0f))
        val curve = CornerRadius(band.height / 2f)
        val stroke = Stroke(.7.dp.toPx())
        onDrawBehind {
            drawRoundRect(fill, inset, band, curve)
            drawRoundRect(edge, inset, band, curve, style = stroke)
        }
    }
}

@Composable
internal fun MultitaskPageButton(ui: WorkspaceUiState, layout: MultitaskLayout) {
    val page = stringResource(R.string.multitask_page, layout.page + 1, layout.pages)
    Box(Modifier.size(MultitaskToolbar.PAGE_DP.dp, MultitaskToolbar.TILE_DP.dp)
        .clip(OpalShapes.capsule).pointerHoverIcon(PointerIcon.Hand)
        .semantics { contentDescription = page }
        .desktopMotionClick { ui.multitask.page = (layout.page + 1) % layout.pages },
        contentAlignment = Alignment.Center) {
        OpalText("${layout.page + 1}/${layout.pages} ›", color = OpalPalette.TextPrimary,
            modifier = Modifier.background(OpalPalette.ChipFill, OpalShapes.capsule)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            fontSize = 12.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun WindowCommands(full: Boolean, size: Dp, command: (Int) -> Unit) {
    Row(Modifier.multitaskControlBank()) {
        MultitaskButton(ChromeGlyph.BACK, stringResource(R.string.window_header_back), size) {
            command(BridgeProtocol.WinAction.SEND_BACK)
        }
        if (full) {
            MultitaskButton(ChromeGlyph.MINIMIZE, stringResource(R.string.multitask_minimize), size) {
                command(BridgeProtocol.WinAction.MINIMIZE)
            }
            MultitaskButton(ChromeGlyph.MAXIMIZE, stringResource(R.string.stage_true_fullscreen), size) {
                command(BridgeProtocol.WinAction.TOGGLE_FULLSCREEN)
            }
        }
        MultitaskButton(ChromeGlyph.CLOSE, stringResource(R.string.taskbar_ctx_close_win), size) {
            command(BridgeProtocol.WinAction.CLOSE)
        }
    }
}

/** These three controls replace the Dock, not the per-window back/minimize/close actions. */
@Composable
internal fun MultitaskDockButton(
    id: String, icons: BarIconPreferences, label: String,
    size: Dp = MultitaskToolbar.TILE_DP.dp, showDesktopLabel: Boolean = false, onClick: () -> Unit,
) {
    Row(Modifier.height(size).clip(OpalShapes.control).pointerHoverIcon(PointerIcon.Hand)
        .semantics { contentDescription = label }.desktopMotionClick(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            DockActionIcon(id, icons, OpalPalette.TextPrimary, MultitaskToolbar.GLYPH_DP.dp)
        }
        if (showDesktopLabel)
            OpalText("DeX", Modifier.widthIn(max = 32.dp), fontSize = 12.sp, maxLines = 1, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun MultitaskToolbarContent(
    ui: WorkspaceUiState, scene: CompositorScene, layout: MultitaskLayout, tray: SystemTrayInfo,
    pinned: List<String>, appLabels: Map<String, String>, width: Dp, height: Dp,
    modifier: Modifier, appearance: TopBarAppearance, picker: () -> Unit,
) {
    val icons = appearance.icons
    val bar = MultitaskToolbar.resolve(width.value, height.value, layout.primary != null, layout.pages > 1)
    val control = (if (bar.twoRows) MultitaskToolbar.CONTROL_DP else MultitaskToolbar.TILE_DP).dp
    fun command(action: Int) {
        val target = BridgeClient.sceneFlow.value.focusedWindow ?: return
        if (!ui.multitaskRequested || ui.multitask.interacting || ui.multitask.launchInProgress) return
        ui.multitask.splitToolsOpen = false
        BridgeClient.sendWindowActionAsync(target.windowId, action)
    }
    val desktop: @Composable () -> Unit = {
        MultitaskDockButton(BarComponentId.DESKTOP, icons, stringResource(R.string.workspace_switch_to_desktop),
            control, showDesktopLabel = bar.twoRows && width >= 360.dp) { ui.multitaskRequested = false }
    }
    val commands: @Composable () -> Unit = {
        if (bar.showStatus) {
            Row(
                Modifier.widthIn(max = MultitaskToolbar.STATUS_DP.dp).padding(horizontal = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpalText(tray.clockText, Modifier.weight(1f, fill = false), color = OpalPalette.TextSecondary,
                    fontSize = 12.sp, maxLines = 1)
                if (tray.batteryPct in 0..100) {
                    TopBarBattery(tray.batteryPct, tray.charging, appearance.battery,
                        icons.style(BarKind.TOP, "battery"), OpalPalette.TextSecondary)
                }
            }
        }
        if (bar.presetOnTop || !bar.twoRows) MultitaskLayoutButton(layout, control, bar.showLayoutName, picker)
        if (bar.fullControls || bar.extraControls) WindowCommands(bar.fullControls, control, ::command)
        MultitaskDockButton(BarComponentId.CONTROL, icons, stringResource(R.string.taskbar_cc_title), control) {
            ui.dismissAllPopovers()
            ui.controlCenterAnchor = PopoverAnchorSource.TOP_BAR
            ui.controlCenterInitialTab = 0
            ui.showControlCenter = true
        }
    }
    Column(modifier) {
        if (bar.twoRows) {
            Row(Modifier.fillMaxWidth().height(control).then(if (bar.scrollControls)
                Modifier.desktopHorizontalScroll(rememberScrollState(), mapWheelToRow = true) else Modifier)
                .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                desktop()
                if (!bar.scrollControls) Spacer(Modifier.weight(1f))
                commands()
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f).then(if (bar.scrollAll)
            Modifier.desktopHorizontalScroll(rememberScrollState(), mapWheelToRow = true) else Modifier)
            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!bar.twoRows) desktop()
            MultitaskDockButton(BarComponentId.APPS, icons, stringResource(R.string.taskbar_hidden_dock_apps)) {
                ui.toggleAppPicker()
            }
            val strip = if (bar.scrollAll) Modifier else Modifier.weight(1f)
                .desktopHorizontalScroll(rememberScrollState(), mapWheelToRow = true)
            AppStrip(ui, scene, layout, pinned, appLabels, strip)
            if (layout.pages > 1) MultitaskPageButton(ui, layout)
            if (bar.twoRows && !bar.presetOnTop) MultitaskLayoutButton(layout, onClick = picker)
            if (!bar.twoRows) commands()
        }
    }
}

/** Running and pinned apps share one gesture owner; do not wrap it in another clickable. */
@Composable
private fun Modifier.multitaskTile(active: Boolean = false): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val fill = when {
        active -> OpalPalette.ChipActiveFill
        hovered || focused -> OpalPalette.ChipFill
        else -> Color.Transparent
    }
    return size(MultitaskToolbar.TILE_DP.dp).clip(OpalShapes.control)
        .pointerHoverIcon(PointerIcon.Hand).hoverable(interaction)
        .onFocusChanged { focused = it.isFocused }.background(fill)
}

@Composable
private fun AppStrip(
    ui: WorkspaceUiState, scene: CompositorScene, layout: MultitaskLayout, pinned: List<String>,
    appLabels: Map<String, String>, modifier: Modifier,
) {
    val launcher = rememberMultitaskLauncher(ui)
    val favorites = remember(pinned, ui.allApps, scene.windows) {
        val running = scene.windows.mapTo(mutableSetOf()) { it.appKey }
        val apps = ui.allApps.associateBy { it.appKey }
        pinned.filterNot { it in running }.mapNotNull { apps[it] }
    }
    Row(modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (window in scene.windows.sortedBy { it.windowId }) key(window.windowId) {
            val active = layout.primary == window.windowId
            val name = rememberWindowAppTitle(window, appLabels[window.appKey])
            Box(Modifier.multitaskTile(active)
                .multitaskAppActions(ui, launcher, name, window = window)
                .semantics { contentDescription = name; selected = active },
                contentAlignment = Alignment.Center) {
                MultitaskIcon(window.pkg, window.userId, window.profileType, MultitaskToolbar.ICON_DP.dp)
                if (!window.isMinimized) {
                    val focus = animateFloatAsState(if (active) 1f else 0f,
                        DesktopMotionStyle.FOCUS.spec(LocalDesktopChromeAppearance.current), label = "appFocus")
                    val tint = if (layout.isMain(window.windowId)) OpalPalette.AccentBlue else OpalPalette.TextSecondary
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)
                        .size(14.dp, 3.dp).graphicsLayer { scaleX = .28f + .72f * focus.value }
                        .background(tint, OpalShapes.capsule))
                }
            }
        }
        if (favorites.isNotEmpty() && scene.windows.isNotEmpty()) OpalTopPillDivider()
        for (app in favorites) key(app.appKey) {
            Box(Modifier.multitaskTile().multitaskAppActions(ui, launcher, app.label, app = app)
                .semantics { contentDescription = app.label }, contentAlignment = Alignment.Center) {
                MultitaskIcon(app.pkg, app.userId, app.profileType, MultitaskToolbar.ICON_DP.dp)
            }
        }
    }
}

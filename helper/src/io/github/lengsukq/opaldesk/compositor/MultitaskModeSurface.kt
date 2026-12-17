package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.bar.BarComponentId
import io.github.lengsukq.opaldesk.bar.DockActionIcon
import io.github.lengsukq.opaldesk.bar.TopBarAppearanceStore
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.*

@Composable
internal fun Modifier.multitaskSlot(r: WindowRect) = with(LocalDensity.current) {
    offset { IntOffset(r.left, r.top) }.size(r.width.toDp(), r.height.toDp())
}

/** Replaces the Dock only while this mode is selected. Keep shortcuts reachable even with zero apps. */
@Composable
internal fun MultitaskModeSurface(
    ui: WorkspaceUiState, scene: CompositorScene, layout: MultitaskLayout, tray: SystemTrayInfo,
    pinned: List<String>, appLabels: Map<String, String>, modifier: Modifier,
) {
    val appearance by TopBarAppearanceStore.observe(LocalContext.current).collectAsState()
    val icons = appearance.icons
    val density = LocalDensity.current
    val width = with(density) { layout.toolbar.width.toDp() }
    val stacked = layout.split != null
    val room = layout.canvasBottom - layout.workspaceTop
    val height = with(density) {
        if (stacked) MultitaskLayoutPolicy.toolbarHeightDp(width.value, room / this.density).dp
        else layout.toolbar.height.toDp()
    }
    val canStack = MultitaskSplit.resolve(layout.toolbar.width, room, density.density) != null
    val bodyHeight = with(density) { room.toDp() - height }
    val availablePresets = MultitaskLayoutPolicy.availablePresets(width.value, bodyHeight.value, canStack)
    fun togglePicker() {
        val open = !ui.multitask.pickerOpen
        ui.dismissAllPopovers()
        ui.multitask.pickerOpen = open
    }
    val presetLabels = mapOf(
        MultitaskPreset.AUTO to R.string.multitask_layout_auto,
        MultitaskPreset.STACKED to R.string.multitask_layout_stacked,
        MultitaskPreset.STACKED_RIGHT to R.string.multitask_layout_stacked_right,
        MultitaskPreset.LEFT to R.string.multitask_layout_left,
        MultitaskPreset.RIGHT to R.string.multitask_layout_right,
        MultitaskPreset.TOP to R.string.multitask_layout_top,
        MultitaskPreset.DUAL to R.string.multitask_layout_dual,
        MultitaskPreset.GRID4 to R.string.multitask_layout_grid4,
        MultitaskPreset.GRID4_RIGHT to R.string.multitask_layout_grid4_right,
        MultitaskPreset.GRID6 to R.string.multitask_layout_grid6,
        MultitaskPreset.GRID6_RIGHT to R.string.multitask_layout_grid6_right,
        MultitaskPreset.TWIN_LEFT to R.string.multitask_layout_twin_left,
        MultitaskPreset.TWIN to R.string.multitask_layout_twin,
    )
    val byId = remember(scene.windows) { scene.windows.associateBy { it.windowId } }
    Box(modifier) {
        layout.emptyLower?.let { area ->
            Box(Modifier.multitaskSlot(area).pointerInput(Unit) { detectTapGestures {} },
                contentAlignment = Alignment.Center) {
                Row(Modifier.desktopMenuGlass(OpalShapes.capsule, elevation = 8.dp, overWindow = true)
                    .desktopMotionClick { ui.toggleAppPicker() }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DockActionIcon(BarComponentId.APPS, icons, OpalPalette.AccentBlue, 20.dp)
                    OpalText(stringResource(R.string.multitask_split_add), color = OpalPalette.AccentBlue,
                        fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }
            }
        }
        if (stacked) MultitaskSplitBar(ui, layout, byId, icons, ::togglePicker)
        // Overlay, never reserve another row or cover the video. Retain the original app
        // strip and gesture owner while its active shortcut is being dragged out.
        if (stacked && ui.multitask.splitToolsOpen) {
            Box(Modifier.multitaskSlot(WindowRect(0, layout.toolbar.bottom, layout.toolbar.width, layout.canvasBottom))
                .pointerInput(Unit) { detectTapGestures { ui.multitask.splitToolsOpen = false } })
        }
        val tools = if (stacked && ui.multitask.splitToolsOpen) Modifier.offset { IntOffset(0, layout.toolbar.bottom) }
            .fillMaxWidth().height(height).desktopPanelEntrance()
            .graphicsLayer { alpha = if (ui.multitask.drag != null) 0f else 1f }
            .pointerInput(Unit) { detectTapGestures {} }
            .desktopMenuGlass(OpalShapes.panel, elevation = 12.dp, overWindow = true)
        else Modifier.multitaskSlot(layout.toolbar).multitaskBarGlass()
        if (!stacked || ui.multitask.splitToolsOpen) {
            MultitaskToolbarContent(ui, scene, layout, tray, pinned, appLabels, width, height, tools, appearance, ::togglePicker)
        }
        if (layout.primary == null) {
            Box(Modifier.multitaskSlot(layout.main).background(
                if (ui.multitask.drag?.target == 0) OpalPalette.AccentBlue.copy(alpha = .14f) else Color.Transparent), contentAlignment = Alignment.Center) {
                Column(Modifier.padding(horizontal = 16.dp).widthIn(max = 350.dp)
                    .desktopMenuGlass(OpalShapes.panel, elevation = 12.dp, overWindow = true)
                    .desktopMotionClick { ui.toggleAppPicker() }.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    val sample = remember(layout.preset, layout.custom) { multitaskDiagramSample(layout.preset, layout.custom) }
                    MultitaskDiagram(sample, Modifier.size(56.dp, 40.dp), OpalPalette.AccentBlue)
                    OpalText(stringResource(R.string.multitask_open), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    OpalText(stringResource(if (layout.preset.isStacked) R.string.multitask_split_hint else R.string.multitask_hint),
                        fontSize = 12.sp, color = OpalPalette.TextSecondary,
                        textAlign = TextAlign.Center)
                }
            }
        }
        if (ui.multitask.pickerOpen) {
            MultitaskPresetPicker(ui, layout, presetLabels, availablePresets) { ui.multitask.pickerOpen = false }
        }
        // A one-window canvas has no permanent rail. Reveal the exact future rail only
        // while a new shortcut is dragged; the main app stays mounted underneath.
        val launcherDrag = ui.multitask.drag?.takeIf { it.app != null }
        if (launcherDrag != null) layout.newAppRail?.let { rail ->
            val selected = launcherDrag.target == MultitaskLayout.NEW_RAIL_TARGET
            Box(Modifier.multitaskSlot(rail)
                .background(OpalPalette.AccentBlue.copy(alpha = if (selected) .23f else .10f))
                .border(if (selected) 2.dp else 1.dp, OpalPalette.AccentBlue),
                contentAlignment = Alignment.Center) {
                OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.AccentBlue, 24.dp)
            }
        }
        val drag = ui.multitask.drag?.takeIf { it.layout == layout }
        drag?.close?.takeIf { it.window.currentIn(scene) }?.let { MultitaskCloseTarget(it, drag.closeHovered) }
        MultitaskDragBadge(ui, layout, byId)
    }
}

package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.ui.packText

/** Placement replaces desktop shortcuts and floating-window actions in the tiled workspace. */
@Composable
internal fun MultitaskContextMenu(
    ui: WorkspaceUiState, launcher: MultitaskLauncher, app: InstalledAppEntry?, request: CompositorWindow?,
    label: String, anchor: Offset, canvasW: Int, canvasH: Int, pinned: Boolean,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    fun text(cn: String, en: String) = if (zh) cn else en
    val scene by BridgeClient.sceneFlow.collectAsState()
    val layout = ui.multitask.currentLayout
    val key = request?.appKey ?: app?.appKey
    val window = scene.windows.lastOrNull { it.appKey == key && (request == null || it.windowId == request.windowId) }
    if (layout == null || key == null || (request != null && window == null)) {
        LaunchedEffect(Unit) { ui.contextMenuTarget = null }
        return
    }
    val id = window?.windowId
    val rail = layout.previewTarget(id)
    val positions = layout.mainIds.size > 1
    val width = with(density) { (canvasW.toDp() - 20.dp).coerceIn(1.dp, 256.dp) }
    val expectedHeight = (146 + (if (rail != null) 44 else 0) + (if (window != null) 44 else 0) +
        (if (positions) 26 + ((layout.mainIds.size + 4) / 5) * 46 else 0)).dp
    val limit = with(density) { (canvasH.toDp() - 20.dp).coerceAtLeast(1.dp) }
    val (x, y) = CompositorGeometry.computeAnchoredMenuPosition(
        anchor.x.roundToInt(), anchor.y.roundToInt(), with(density) { width.roundToPx() },
        with(density) { minOf(expectedHeight, limit).roundToPx() }, canvasW, canvasH, density.density, 0f,
    )
    val maxHeight = with(density) { minOf(limit, (canvasH - y).toDp() - 6.dp).coerceAtLeast(1.dp) }
    Box(Modifier.fillMaxSize().zIndex(10_049f)
        .pointerInput(Unit) { detectTapGestures { ui.contextMenuTarget = null } })
    Column(Modifier.offset { IntOffset(x, y) }.zIndex(10_050f).width(width).heightIn(max = maxHeight)
        .desktopPanelEntrance().desktopMenuGlass(OpalShapes.panel, elevation = 24.dp, overWindow = true)
        .pointerInput(Unit) { detectTapGestures {} }
        .desktopVerticalScroll(rememberScrollState()).padding(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (app != null) MultitaskIcon(app.pkg, app.userId, app.profileType, 22.dp)
            OpalText(label, maxLines = 1, color = OpalPalette.TextSecondary,
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        PlacementRow(ChromeGlyph.MAXIMIZE, if (id == null) packText("ui.multitask_context_menu.open_in_main_area.79d83cc1", "Open in main area", "在主区打开", zh)
            else packText("ui.multitask_context_menu.focus_in_main_area.06ba0c99", "Focus in main area", "切换到主区", zh)) { launcher.place(app, window) }
        if (rail != null) PlacementRow(ChromeGlyph.STAGE_MANAGER, if (id != null && layout.isMain(id))
            packText("ui.multitask_context_menu.swap_with_first_preview.e0bf6d0c", "Swap with first preview", "与首个预览交换", zh) else packText("ui.multitask_context_menu.add_to_previews.6961883d", "Add to previews", "加入预览栏", zh)) {
            launcher.place(app, window, rail)
        }
        if (positions) {
            OpalText(packText("ui.multitask_context_menu.choose_a_main_pane.fd5d6f65", "Choose a main pane", "选择主区位置", zh), fontSize = 11.sp,
                color = OpalPalette.TextSecondary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
            val columns = ((width.value - 16) / 44f).toInt().coerceIn(1, 5)
            layout.mainIds.chunked(columns).forEachIndexed { row, ids ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    ids.forEachIndexed { col, pane ->
                        val number = row * columns + col + 1
                        val active = pane == id
                        val position = when {
                            layout.split == null -> null
                            number == 1 -> packText("ui.multitask_context_menu.upper.9be5b386", "Upper", "上屏", zh)
                            else -> packText("ui.multitask_context_menu.lower.3700a196", "Lower", "下屏", zh)
                        }
                        Box(Modifier.weight(1f).height(44.dp).padding(vertical = 2.dp).clip(OpalShapes.compact)
                            .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
                            .semantics { contentDescription = position ?: packText("ui.multitask_context_menu.pane_arg1.16f51bb0", "Pane {arg1}", "主区 {arg1}", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(number))); selected = active }
                            .desktopMotionClick { launcher.place(app, window, pane) },
                            contentAlignment = Alignment.Center) {
                            OpalText(position ?: number.toString(), color = if (active) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .height(.5.dp).background(OpalPalette.DividerColor))
        PlacementRow(ChromeGlyph.APPS_GRID, if (pinned) packText("ui.multitask_context_menu.unpin_from_app_bar.986c8139", "Unpin from app bar", "从应用栏取消固定", zh)
            else text("固定到应用栏", "Pin to app bar")) {
            AppPrefs.toggleDockPin(ctx, key)
            ui.contextMenuTarget = null
        }
        if (window != null) PlacementRow(ChromeGlyph.CLOSE, stringResource(R.string.taskbar_ctx_close_win)) {
            if (BridgeClient.sceneFlow.value.windows.any { it.windowId == id && it.appKey == key })
                BridgeClient.sendWindowActionAsync(window.windowId, BridgeProtocol.WinAction.CLOSE)
            ui.contextMenuTarget = null
        }
    }
}

@Composable
private fun PlacementRow(icon: ChromeGlyph, title: String, action: () -> Unit) {
    val danger = icon == ChromeGlyph.CLOSE
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(OpalShapes.compact)
        .desktopMotionClick(onClick = action).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        OpalGlyphIcon(icon, if (danger) OpalPalette.AccentDanger else OpalPalette.AccentBlue, 16.dp)
        OpalText(title, color = if (danger) OpalPalette.AccentDanger else OpalPalette.TextPrimary,
            fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

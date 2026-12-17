package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.animation.AnimatedVisibility
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import io.github.lengsukq.opaldesk.ui.LocalDockShortcutDrag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.bar.*
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.prefs.DockGlassStyle
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.widgets.LocalCommunityAppearance
import io.github.lengsukq.opaldesk.widgets.rememberCommunityWidgets
import io.github.lengsukq.opaldesk.widgets.resolveDockStack
import io.github.lengsukq.opaldesk.widgets.DockWidgetsStripHost
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.UnifiedAppItem
import io.github.lengsukq.opaldesk.ui.UnifiedAppLauncherPanel
import io.github.lengsukq.opaldesk.ui.liquidGlassSurface
import kotlinx.coroutines.delay


internal data class TaskbarAppSlot(
    val pkg: String,
    val cls: String,
    val label: String,
    val userId: Int,
    val profileType: String,
) {
    val appKey: String get() = AppProfileKey.format(pkg, userId)
}

internal class DockAppSnapshot(slots: List<TaskbarAppSlot>) {
    private val byKey = slots.withIndex().associateBy { it.value.appKey }
    val keys: List<String> = byKey.keys.toList()

    operator fun get(key: String): IndexedValue<TaskbarAppSlot>? = byKey[key]
}

/**
 * Centered Floating macOS Liquid Glass Dock (adaptive for both wide tablet/monitor and compact
 * portrait phone screens), preserving Samsung DeX's intuitive Launchpad + Running Apps + Navigation.
 */
@Composable
fun DexMacTaskbar(
    allApps: List<InstalledAppEntry>,
    dockPinnedPkgs: List<String>,
    windows: List<CompositorWindow>,
    showAppDrawer: Boolean = false,
    showExpose: Boolean,
    showSpotlight: Boolean = false,
    showControlCenter: Boolean = false,
    showNotificationCenter: Boolean = false,
    unreadNotificationCount: Int = 0,
    hasOpenOverlay: Boolean = false,
    isCompactWidth: Boolean = false,
    dockOpacity: Float = DockAppearancePolicy.DEFAULT_OPACITY,
    dockScale: Float = DockAppearancePolicy.DEFAULT_SCALE,
    imeActive: Boolean = false,
    onToggleSoftKeyboard: (() -> Unit)? = null,
    onToggleAppDrawer: () -> Unit = {},
    onOpenSearch: () -> Unit,
    onToggleControlCenter: () -> Unit = {},
    onToggleNotificationCenter: () -> Unit = {},
    onToggleExpose: () -> Unit,
    onSendBackToFocused: () -> Unit,
    onShowDesktopToggle: () -> Unit,
    onLaunchOrToggleApp: (String, String, Int) -> Unit,
    onContextApp: (String, CompositorWindow?, Offset) -> Unit,
    onCollapseToOrb: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    dexSettingsRunning: Boolean = false,
    dexSettingsActive: Boolean = false,
    onToggleDexSettings: () -> Unit = {},
    topBarVisible: Boolean = false,
    stageAutoHideOverride: Boolean? = null,
    stageMode: Boolean = false,
    showTiling: Boolean = false,
    onToggleTiling: () -> Unit = {},
    showFileShelf: Boolean = false,
    onToggleFileShelf: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val layouts by BarLayoutStore.observe(ctx).collectAsState()
    val icons = rememberDockIcons()
    val dockDrag = LocalDockShortcutDrag.current
    val desktopDrag = io.github.lengsukq.opaldesk.ui.LocalDesktopShortcutDrag.current
    val desktopDragActive by remember(desktopDrag) { androidx.compose.runtime.derivedStateOf { desktopDrag?.isTransferActive == true } }
    val storedDockCustom by remember(ctx) { DockCustomizationStore.observe(ctx) }.collectAsState()
    val theme = LocalCommunityAppearance.current
    val dockCustom = storedDockCustom.copy(autoHide = stageAutoHideOverride ?: storedDockCustom.autoHide,
        glassStyle = theme?.glass ?: storedDockCustom.glassStyle)
    val customLayout = layouts[BarKind.DOCK] ?: BarComponentRegistry.default(BarKind.DOCK)

    val installedByKey = remember(allApps) { allApps.associateBy { it.appKey } }
    val taskbarEntries = remember(dockPinnedPkgs, windows, installedByKey, dockCustom.showRunningApps) {
        val combined = LinkedHashSet<String>()
        dockPinnedPkgs
            .filter { installedByKey.containsKey(it) }
            .forEach { combined.add(it) }
        if (dockCustom.showRunningApps) {
            windows.forEach { combined.add(it.appKey) }
        }
        combined.map { key ->
            val info = installedByKey[key]
            val win = windows.firstOrNull { it.appKey == key && it.focused && !it.isMinimized } ?: windows.firstOrNull { it.appKey == key }
            val (parsedPkg, parsedUid) = AppProfileKey.parse(key)
            val uid = info?.userId ?: win?.userId ?: parsedUid
            val profileType = info?.profileType?.ifEmpty { win?.profileType.orEmpty() }
                ?: win?.profileType.orEmpty()
            TaskbarAppSlot(
                pkg = info?.pkg ?: win?.pkg ?: parsedPkg,
                cls = info?.activityClass ?: win?.activityClass.orEmpty(),
                label = info?.label ?: win?.title ?: parsedPkg,
                userId = uid,
                profileType = profileType,
            )
        }
    }

    val requestedScale = DockAppearancePolicy.effectiveScale(dockScale, dockCustom.sizePreset)
    // The lazy dock regions already scroll. Never silently shrink the user's
    // selected icon size based on the number of pinned/running apps.
    val clampedScale = requestedScale
    val metrics = remember(clampedScale, isCompactWidth) {
        DockAppearancePolicy.computeMetrics(clampedScale, isCompactWidth)
    }
    val effectiveOpacity = DockAppearancePolicy.effectiveGlassOpacity(dockOpacity, dockCustom.glassStyle)
    val baseEffectScale = DockAppearancePolicy.rimAndEffectScale(effectiveOpacity)
    val rimBoost = DockAppearancePolicy.glassRimBoost(dockCustom.glassStyle)
    val effectScale = (baseEffectScale * rimBoost).coerceIn(0f, 1.35f)
    val isFloating = dockCustom.floatingStyle
    val dockPos = DockCustomizationStore.resolveEffectivePosition(
        position = dockCustom.position,
        orbMode = onCollapseToOrb != null,
        topBarVisible = topBarVisible,
    )
    val isVertical = dockPos.isVertical
    val communityWidgets = rememberCommunityWidgets()
    val activeDockWidgets = remember(dockCustom.dockWidgetIds, communityWidgets) {
        resolveDockStack(dockCustom.dockWidgetIds, communityWidgets)
    }
    val dockShape = if (isFloating) {
        RoundedCornerShape(metrics.cornerRadiusDp.dp)
    } else {
        when (dockPos) {
            DockPosition.BOTTOM -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            DockPosition.TOP -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
            DockPosition.LEFT -> RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)
            DockPosition.RIGHT -> RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
        }
    }
    val tileCorner = ((if (isCompactWidth) 11f else 14f) * clampedScale).coerceIn(8f, 18f).dp
    val iconCorner = ((if (isCompactWidth) 8f else 9f) * clampedScale).coerceIn(6f, 13f).dp
    val hPadDp = metrics.horizontalPaddingDp.dp
    val vPadDp = metrics.verticalPaddingDp.dp
    val appTileSize = metrics.appTileDp.dp
    val appIconSize = metrics.appIconDp.dp
    var hoveredAppKey by remember { mutableStateOf<String?>(null) }
    val appSnapshot = remember(taskbarEntries) { DockAppSnapshot(taskbarEntries) }
    val hoveredAppIndex = hoveredAppKey?.let { appSnapshot[it]?.index } ?: -1
    val onAppHover: (String, Boolean) -> Unit = { key, hovered ->
        if (hovered) hoveredAppKey = key else if (hoveredAppKey == key) hoveredAppKey = null
    }
    val borderWidthDp = when {
        effectScale <= 0.01f -> 0.dp
        dockCustom.glassStyle == DockGlassStyle.FROSTED -> 1.25.dp
        dockCustom.glassStyle == DockGlassStyle.CLEAR -> 0.75.dp
        else -> 1.dp
    }

    var autoHideRevealed by remember { mutableStateOf(false) }
    var isPointerHoveringDock by remember { mutableStateOf(false) }
    var isInteractingWithDock by remember { mutableStateOf(false) }
    var lastDockInteractionToken by remember { mutableLongStateOf(0L) }
    val anyPopoverOpen = hasOpenOverlay || showAppDrawer || showControlCenter || showNotificationCenter || showSpotlight || showExpose
    val autoHideDelayMs = DockAppearancePolicy.autoHideDelayMs(dockCustom.autoHideDelaySec)
    val dockShown = !dockCustom.autoHide || anyPopoverOpen || autoHideRevealed || isPointerHoveringDock || isInteractingWithDock || dockDrag?.item != null || dockDrag?.settling == true || desktopDragActive

    LaunchedEffect(
        dockCustom.autoHide,
        autoHideDelayMs,
        autoHideRevealed,
        isPointerHoveringDock,
        isInteractingWithDock,
        anyPopoverOpen,
        lastDockInteractionToken,
    ) {
        if (!dockCustom.autoHide) {
            autoHideRevealed = false
            isInteractingWithDock = false
            return@LaunchedEffect
        }
        if (DockAppearancePolicy.shouldStartAutoHideCountdown(
                autoHide = dockCustom.autoHide,
                revealed = autoHideRevealed,
                isPointerHovering = isPointerHoveringDock,
                isInteracting = isInteractingWithDock,
                anyPopoverOpen = anyPopoverOpen,
            )
        ) {
            delay(autoHideDelayMs)
            autoHideRevealed = false
        }
    }

    val outerAlignment = when (dockPos) {
        DockPosition.BOTTOM -> Alignment.BottomCenter
        DockPosition.TOP -> Alignment.TopCenter
        DockPosition.LEFT -> Alignment.CenterStart
        DockPosition.RIGHT -> Alignment.CenterEnd
    }
    val edgePad = if (isFloating && dockShown) {
        val sideMargin = if (isCompactWidth) 8.dp else 14.dp
        when (dockPos) {
            DockPosition.BOTTOM -> Modifier.padding(start = sideMargin, end = sideMargin, bottom = metrics.bottomMarginDp.dp)
            DockPosition.TOP -> Modifier.padding(start = sideMargin, end = sideMargin, top = 6.dp)
            // The host already excludes the top bar. Keep both ends of the remaining area balanced.
            DockPosition.LEFT -> Modifier.padding(start = metrics.bottomMarginDp.dp, top = sideMargin, bottom = sideMargin)
            DockPosition.RIGHT -> Modifier.padding(end = metrics.bottomMarginDp.dp, top = sideMargin, bottom = sideMargin)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(if (isVertical) Modifier.fillMaxHeight() else Modifier.fillMaxWidth())
            .then(edgePad),
        contentAlignment = outerAlignment,
    ) {
        if (dockCustom.autoHide && !dockShown) {
            Box(
                modifier = Modifier
                    .then(
                        if (isVertical) Modifier.fillMaxHeight().width(16.dp)
                        else Modifier.fillMaxWidth().height(16.dp),
                    )
                    .pointerInput(Unit) {
                        detectTapGestures { autoHideRevealed = true }
                    }
                    .pointerInput(dockPos) {
                        if (isVertical) {
                            detectHorizontalDragGestures { _, dragAmount ->
                                if ((dockPos == DockPosition.LEFT && dragAmount > 4f) ||
                                    (dockPos == DockPosition.RIGHT && dragAmount < -4f)
                                ) {
                                    autoHideRevealed = true
                                }
                            }
                        } else {
                            detectVerticalDragGestures { _, dragAmount ->
                                if ((dockPos == DockPosition.BOTTOM && dragAmount < -4f) ||
                                    (dockPos == DockPosition.TOP && dragAmount > 4f)
                                ) {
                                    autoHideRevealed = true
                                }
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if ((ev.type == PointerEventType.Enter || ev.type == PointerEventType.Move) &&
                                    ev.changes.any { it.type == PointerType.Mouse }
                                ) {
                                    autoHideRevealed = true
                                }
                            }
                        }
                    },
                contentAlignment = outerAlignment,
            ) {
                Box(
                    modifier = Modifier
                        .padding(4.dp)
                        .then(if (isVertical) Modifier.width(4.dp).height(64.dp) else Modifier.width(64.dp).height(4.dp))
                        .clip(CircleShape)
                        .background(OpalPalette.TextPrimary.copy(alpha = 0.28f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.32f), CircleShape),
                )
            }
        }

        val appearance = LocalDesktopChromeAppearance.current
        val displaced: (IntSize) -> IntOffset = { size ->
            when (dockPos) {
                DockPosition.BOTTOM -> IntOffset(0, size.height)
                DockPosition.TOP -> IntOffset(0, -size.height)
                DockPosition.LEFT -> IntOffset(-size.width, 0)
                DockPosition.RIGHT -> IntOffset(size.width, 0)
            }
        }
        val enterAnim = fadeIn(DesktopMotionStyle.DOCK_ENTER.spec(appearance)) +
            slideIn(DesktopMotionStyle.DOCK_ENTER.spec(appearance), initialOffset = displaced)
        val exitAnim = fadeOut(DesktopMotionStyle.DOCK_EXIT.spec(appearance)) +
            slideOut(DesktopMotionStyle.DOCK_EXIT.spec(appearance), targetOffset = displaced)

        AnimatedVisibility(
            visible = dockShown,
            enter = enterAnim,
            exit = exitAnim,
        ) {
            val dockSurfaceModifier = Modifier
                .onGloballyPositioned { coords -> dockDrag?.sourceBounds = coords.boundsInRoot() }
                .pointerInput(dockCustom.autoHide) {
                    if (!dockCustom.autoHide) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val anyPressed = ev.changes.any { it.pressed }
                            val hasMouse = ev.changes.any { it.type == PointerType.Mouse }
                            isInteractingWithDock = anyPressed
                            when (ev.type) {
                                PointerEventType.Press,
                                PointerEventType.Move,
                                PointerEventType.Release,
                                PointerEventType.Scroll,
                                -> {
                                    autoHideRevealed = true
                                    lastDockInteractionToken++
                                    if (hasMouse) {
                                        isPointerHoveringDock = true
                                    }
                                }
                                PointerEventType.Enter -> {
                                    if (hasMouse) {
                                        isPointerHoveringDock = true
                                        autoHideRevealed = true
                                        lastDockInteractionToken++
                                    }
                                }
                                PointerEventType.Exit -> {
                                    if (hasMouse) {
                                        isPointerHoveringDock = false
                                        lastDockInteractionToken++
                                    }
                                }
                                else -> {}
                            }
                        }
                    }
                }
                .liquidGlassSurface(
                    shape = dockShape,
                    fill = OpalPalette.dockGlassFill(effectiveOpacity),
                    rim = OpalPalette.dockGlassRim(effectiveOpacity),
                    elevation = ((if (isFloating) 22f else 12f) * baseEffectScale).dp,
                    borderWidth = borderWidthDp,
                    effectAlphaScale = effectScale,
                )
                .pointerInput(onCollapseToOrb != null) {
                    if (onCollapseToOrb != null) {
                        detectTapGestures {}
                    }
                }

            // Optional tools share bounded, lazy regions with app entries; keep recovery outside scrolling.
            val capabilities = DockCapabilities(
                shelf = onToggleFileShelf != null,
                keyboard = onToggleSoftKeyboard != null,
                widgets = activeDockWidgets.isNotEmpty(),
                canCollapse = onCollapseToOrb != null,
                stageMode = stageMode,
            )
            val componentPlan = remember(customLayout, capabilities) {
                DockComponentPolicy.resolve(customLayout, capabilities)
            }
            val explicit = BarComponentRegistry.explicitDockApps(customLayout)
            val pinnedKeys = dockPinnedPkgs.toSet()
            val appKeys = appSnapshot.keys
            val regions = componentPlan.regions.map { ids ->
                ids.flatMap { id ->
                    if (id == BarComponentId.PINNED || BarComponentRegistry.dockAppKey(id) != null) {
                        BarComponentRegistry.dockAppsForItem(id, explicit, pinnedKeys, appKeys).map { key ->
                            DockLayoutEntry(id, metrics.appTileDp, appKey = key)
                        }
                    } else listOf(DockLayoutEntry(id, when (id) {
                        BarComponentId.WIDGETS -> if (isVertical) (metrics.appTileDp*2.35f+10f).coerceIn(102f,136f)
                            else (metrics.appTileDp*2.75f+12f).coerceIn(124f,156f)
                        else -> metrics.appTileDp
                    }))
                }
            }
            val zh = LocalConfiguration.current.locales[0].language == "zh"
            val renderTool: @Composable (String) -> Unit = { id ->
                val tool = when (id) {
                    BarComponentId.APPS -> DockTool(stringResource(R.string.taskbar_apps), showAppDrawer, onToggleAppDrawer)
                    BarComponentId.SEARCH -> DockTool(packText("ui.desktop_taskbar.search.76064fa2", "Search", "搜索", zh), showSpotlight, onOpenSearch)
                    BarComponentId.CONTROL -> DockTool(stringResource(R.string.taskbar_cc_title), showControlCenter, onToggleControlCenter)
                    BarComponentId.SETTINGS -> DockTool(stringResource(R.string.taskbar_cc_dex_settings), dexSettingsActive, onToggleDexSettings)
                    BarComponentId.SHELF -> DockTool(stringResource(R.string.file_shelf_title), showFileShelf, onToggleFileShelf)
                    BarComponentId.KEYBOARD -> DockTool(packText("ui.desktop_taskbar.on_screen_keyboard.41329e71", "On-screen keyboard", "屏幕键盘", zh), imeActive, onToggleSoftKeyboard)
                    BarComponentId.NOTIFICATION -> DockTool(
                        packText("ui.desktop_taskbar.notification_center.a0aa43e5", "Notification Center", "通知中心", zh), showNotificationCenter, onToggleNotificationCenter, unreadNotificationCount)
                    BarComponentId.TILE -> DockTool(stringResource(R.string.taskbar_tiling_title), showTiling, onToggleTiling)
                    BarComponentId.DESKTOP -> DockTool(stringResource(R.string.dash_hero_show_desktop), false, onShowDesktopToggle)
                    BarComponentId.EXPOSE -> DockTool(
                        stringResource(if (stageMode) R.string.workspace_switch_to_desktop else R.string.workspace_expose_title),
                        !stageMode && showExpose, onToggleExpose)
                    BarComponentId.COLLAPSE -> DockTool(stringResource(R.string.taskbar_fs_collapse), false, onCollapseToOrb)
                    else -> null
                }
                if (tool != null) GlassDockButton(tool, appTileSize) { tint ->
                    DockActionIcon(id, icons, tint, metrics.toolGlyphDp.dp, stageMode)
                }
                if (id == BarComponentId.WIDGETS)
                    DockWidgetsStripHost(activeDockWidgets, isVertical, metrics.appTileDp, metrics.itemSpacingDp, onToggleControlCenter)
            }
            val renderEntry: @Composable (DockLayoutEntry, Modifier) -> Unit = { entry, animation ->
                val appKey = entry.appKey
                if (appKey == null) Box(animation) { renderTool(entry.component) }
                // Lazy content can recompose with an entry from the previous layout. Its
                // identity survives a reorder, but an app that has gone away is not actionable.
                else appSnapshot[appKey]?.let { (index, slot) ->
                    TaskbarAppEntryTile(slot, windows, appTileSize, appIconSize, tileCorner, iconCorner, clampedScale, dockCustom.showRunningDots,
                        index, hoveredAppIndex, dockPos, onAppHover, onLaunchOrToggleApp, onContextApp, modifier = animation)
                }
            }
            // On very narrow screens a fixed recovery cluster can otherwise
            // consume the entire scrollable viewport at 200%.
            val recoverySize = componentPlan.recovery.size * (metrics.appTileDp + metrics.itemSpacingDp)
            val screen = androidx.compose.ui.platform.LocalConfiguration.current
            val availableAxis = if (isVertical) minOf(screen.screenHeightDp.toFloat(), if (isFloating) 560f else Float.MAX_VALUE)
                else minOf(screen.screenWidthDp.toFloat(), if (isFloating) metrics.maxWidthDp else Float.MAX_VALUE)
            val scrollRecovery = recoverySize + metrics.horizontalPaddingDp * 2 + metrics.appTileDp > availableAxis
            val renderedRegions = if (scrollRecovery) regions + listOf(componentPlan.recovery.map { id ->
                DockLayoutEntry(id, metrics.appTileDp)
            }) else regions
            if (isVertical) {
                Column(Modifier.then(if (isFloating) Modifier.heightIn(max = 560.dp) else Modifier.fillMaxHeight())
                    .then(dockSurfaceModifier).padding(horizontal = vPadDp, vertical = hPadDp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(metrics.itemSpacingDp.dp, Alignment.CenterVertically)) {
                    DockLayoutRenderer(renderedRegions, true, metrics.itemSpacingDp.dp, Modifier.weight(1f, fill = false), renderEntry)
                    if (!scrollRecovery) componentPlan.recovery.forEach { renderTool(it) }
                }
            } else {
                Row(Modifier.then(if (isFloating) Modifier.widthIn(max = metrics.maxWidthDp.dp) else Modifier.fillMaxWidth())
                    .then(dockSurfaceModifier).padding(horizontal = hPadDp, vertical = vPadDp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(metrics.itemSpacingDp.dp, Alignment.CenterHorizontally)) {
                    DockLayoutRenderer(renderedRegions, false, metrics.itemSpacingDp.dp, Modifier.weight(1f, fill = false), renderEntry)
                    if (!scrollRecovery) componentPlan.recovery.forEach { renderTool(it) }
                }
            }
        }
    }
}

private data class DockTool(
    val label: String,
    val active: Boolean,
    val action: (() -> Unit)?,
    val count: Int = 0,
)

@Composable
private fun GlassDockButton(tool: DockTool, size: Dp, icon: @Composable (Color) -> Unit) {
    val action = tool.action ?: return
    val shape = RoundedCornerShape((size * .28f).coerceIn(8.dp, 19.dp))
    Box(Modifier.size(size).clip(shape)
        .semantics {
            contentDescription = if (tool.count > 0) "${tool.label} · ${tool.count}" else tool.label
            selected = tool.active
        }.desktopMotionClick(onClick = action), contentAlignment = Alignment.Center) {
        if (tool.active) Box(Modifier.size(size * .82f).clip(shape).background(OpalPalette.ChipActiveFill))
        val tint = if (tool.active) OpalPalette.AccentBlue else OpalPalette.TextPrimary.copy(alpha = .88f)
        icon(tint)
        if (tool.count > 0) {
            val label = if (tool.count > 9) "9+" else tool.count.toString()
            Box(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).clip(CircleShape)
                .background(OpalPalette.AccentDanger).padding(horizontal = 3.5.dp),
                contentAlignment = Alignment.Center) {
                OpalText(label, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
            }
        }
    }
}

/**
 * Floating Rounded Liquid Glass App Launcher (macOS Launchpad × Samsung DeX Search & Profile Picker).
 * Delegates directly to [UnifiedAppLauncherPanel] so Local DeX and Remote Standalone Floating Window
 * Picker share one identical search, usage-sorting, and grid component.
 */
@Composable
fun DexAppDrawerPopover(
    apps: List<InstalledAppEntry>,
    desktopPkgs: List<String>,
    dockPinnedPkgs: List<String>,
    onLaunch: (InstalledAppEntry) -> Unit,
    onContextApp: (InstalledAppEntry, Offset) -> Unit,
    maxHeight: Dp = 460.dp,
    modifier: Modifier = Modifier,
    stageAddMode: Boolean = false,
    stageDragEnabled: Boolean = false,
    stageNewGroupMode: Boolean = false,
    multitaskMode: Boolean = false,
) {
    val launchCounts by AppPrefs.appLaunchCountsFlow.collectAsState()

    val byKey = remember(apps) { apps.associateBy { it.appKey } }
    val unifiedItems = remember(apps, desktopPkgs, dockPinnedPkgs, launchCounts) {
        val desktopSet = desktopPkgs.toHashSet()
        val dockSet = dockPinnedPkgs.toHashSet()
        apps.map { app ->
            UnifiedAppItem(
                pkg = app.pkg,
                activityClass = app.activityClass,
                label = app.label,
                openCount = launchCounts[app.appKey] ?: if (app.userId == 0) (launchCounts[app.pkg] ?: 0) else 0,
                isPinnedDesktop = desktopSet.contains(app.appKey),
                isPinnedDock = dockSet.contains(app.appKey),
                userId = app.userId,
                profileType = app.profileType,
            )
        }
    }

    UnifiedAppLauncherPanel(
        items = unifiedItems,
        searchPlaceholder = stringResource(R.string.taskbar_drawer_search),
        maxWidth = 580.dp,
        maxHeight = maxHeight,
        onSelectApp = { item ->
            val entry = byKey[item.appKey]
                ?: InstalledAppEntry(item.pkg, item.activityClass, item.label, item.userId, item.profileType)
            onLaunch(entry)
        },
        headerContent = if (multitaskMode) ({
            val zh = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "zh"
            OpalText(packText("ui.desktop_taskbar.tap_to_focus_hold_to.72c10de9", "Tap to focus · Hold to choose a pane · Drag to place", "轻点在主区打开 · 长按选位置 · 拖到主区或预览栏", zh),
                fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }) else if (stageAddMode || stageDragEnabled) ({
            if (stageAddMode) OpalText(stringResource(if (stageNewGroupMode) R.string.stage_new_group_title else R.string.stage_add_app_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            OpalText(stringResource(if (stageNewGroupMode) R.string.stage_new_group_hint else if (stageDragEnabled) R.string.stage_catalog_drag_hint else R.string.stage_add_app_hint),
                fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }) else null,
        onContextApp = if (stageAddMode) null else ({ item, rootPos ->
            val entry = byKey[item.appKey]
                ?: InstalledAppEntry(item.pkg, item.activityClass, item.label, item.userId, item.profileType)
            onContextApp(entry, rootPos)
        }),
        modifier = modifier,
    )
}

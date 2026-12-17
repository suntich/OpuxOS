package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.zIndex
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import io.github.lengsukq.opaldesk.ui.desktopVerticalScroll
import io.github.lengsukq.opaldesk.ui.desktopHorizontalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.StagePreviewMode
import io.github.lengsukq.opaldesk.prefs.StageRailDensity
import androidx.compose.runtime.rememberCoroutineScope
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.WorkspaceSnapshot
import kotlinx.coroutines.launch
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.ui.*

/** Task rail owns visual gestures, measured anchors and preview rendering only. */
@Composable
internal fun StageTaskRail(ui: WorkspaceUiState, scene: CompositorScene, connected: Boolean,
    showPanel: Boolean, rail: StageRailPlan, canvasW: Int, canvasH: Int, modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(), onRemove: (StageTaskGroups, Int) -> Unit) {
    val towardRight = rail.right
    val autoHideRail = rail.overlay
    val ctx = LocalContext.current
    val templateScope = rememberCoroutineScope()
    val language by AppPrefs.languagePrefFlow.collectAsState()
    val zh = io.github.lengsukq.opaldesk.settings.isDexSettingsZh(language)
    fun label(zhText: String, en: String) = if (zh) zhText else en
    var menuAnchor by remember { mutableStateOf(Offset.Zero) }
    var draggingId by remember { mutableStateOf<Int?>(null) }
    var dragPosition by remember { mutableStateOf(Offset.Zero) }
    var dragTargetId by remember { mutableStateOf<Int?>(null) }
    var mergeTargeted by remember { mutableStateOf(false) }
    var browsingId by remember { mutableStateOf<Int?>(null) }
    val density = LocalDensity.current
    val appearance = LocalDesktopChromeAppearance.current
    val state = ui.stage.groups
    val busy = ui.stage.busy
    // The rail belongs to the desktop, not to the popover stack.
    val inactive = remember(state?.groups, state?.activeId) {
        state?.groups.orEmpty().filter { it.id != state?.activeId && it.hasMembers }
    }
    val railVisible = connected && ui.stageRequested && showPanel && state != null
    val railTopInsetDp = rail.safe.top / density.density
    val railBottomInsetDp = (canvasH - rail.safe.bottom) / density.density
    val railSideInsetDp = rail.safe.left / density.density
    val railRightInsetDp = (canvasW - rail.safe.right) / density.density
    DisposableEffect(railVisible, rail.edge) {
        onDispose {
            ui.stage.dropTargets.clear()
            ui.stage.hoverId = null
            ui.stage.railBounds = null
            ui.stage.menuGroupId = null
            draggingId = null
            dragTargetId = null
            mergeTargeted = false
            browsingId = null
        }
    }
    if (!railVisible) { LaunchedEffect(Unit) { ui.stage.menuGroupId = null; draggingId = null }; return }
    val actionsPlan = StageRailActionLayout.resolve(rail)
    var manageAnchor by remember { mutableStateOf(Offset.Zero) }
    val originRef = remember { mutableStateOf(Offset.Zero) }
    val reveal = ui.stage.railRevealed || ui.showAppDrawer || ui.stage.catalogDragging || draggingId != null || ui.stage.hoverId != null || ui.stage.menuGroupId != null
    val activeOverlaps = scene.visibleWindows.any { rail.overlaps(it.frame, density.density) }
    // A window may intentionally occupy the rail area. Keep a small edge handle
    // available rather than intercepting input over the application.
    val collapsed = (autoHideRail || activeOverlaps) && !reveal
    // Sample the already-mounted textures rather than allocating a second VD/Surface.
    // Bound readbacks across all groups; stop sampling when the rail is hidden.
    val livePreviews = remember { mutableStateMapOf<Int, android.graphics.Bitmap>() }
    val previewGroups = remember(inactive, scene.windows) {
        inactive.associate { group ->
            group.id to scene.windows.filter { it.windowId in group.windows }.sortedByDescending { it.zOrder }
        }
    }
    val previewIds = remember(inactive, previewGroups, rail.densityStyle) {
        if (rail.densityStyle == StageRailDensity.ICONS) emptyList() else inactive.flatMap { group ->
            if (group.previewMode == StagePreviewMode.SNAPSHOT) emptyList() else
                previewGroups.getValue(group.id).take(if (group.previewMode == StagePreviewMode.PREFER_LIVE) 3 else 1)
                    .filter { it.stageParked && it.isLive }.map { group.id to it.windowId }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paused = scene.memoryPressure >= 2 ||
        busy || ui.stage.menuGroupId != null || ui.stage.ghosts.isNotEmpty() || draggingId != null ||
        ui.stage.catalogDragging || browsingId != null || scroll.isScrollInProgress
    LaunchedEffect(previewIds, collapsed, paused, lifecycle) {
        livePreviews.keys.retainAll(previewIds.map { it.second }.toSet())
        if (collapsed || paused || previewIds.isEmpty()) return@LaunchedEffect
        // A stopped Activity may stop recomposing before observing a Flow update.
        // Cancel sampling directly on STOP, independent of the Compose frame clock.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var cursor = 0
            var lastSlowLog = -30_000L
            while (true) {
                val started = android.os.SystemClock.uptimeMillis()
                run {
                    // Clipped groups have no visible drop rectangle. Do not read their GPU textures.
                    for (step in previewIds.indices) {
                        val (group, id) = previewIds[cursor % previewIds.size]
                        cursor = (cursor + 1) % previewIds.size
                        val bounds = ui.stage.dropTargets[group] ?: continue
                        if (bounds.isEmpty || !LiveWindowPreviewRegistry.hasRenderedSurface(id)) continue
                        LiveWindowPreviewRegistry.captureStagePreview(id)?.let { livePreviews[id] = it }
                        break
                    }
                }
                val elapsed = android.os.SystemClock.uptimeMillis() - started
                if (elapsed >= 32L && started - lastSlowLog >= 30_000L) {
                    lastSlowLog = started
                    io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.w("StagePreview", "slow_readback elapsedMs=$elapsed")
                }
                kotlinx.coroutines.delay(StagePreviewSamplingPolicy.nextDelayMs(previewIds.size, elapsed))
            }
        }
    }
    val slide by animateFloatAsState(if (collapsed) 0f else 1f, DesktopMotionStyle.RAIL_REVEAL.spec(appearance), label = "stageRailReveal")
    val railAnimatingOut by remember { derivedStateOf { slide > .01f } }
    LaunchedEffect(collapsed) {
        if (collapsed) { ui.stage.dropTargets.clear(); ui.stage.railBounds = null; ui.stage.menuGroupId = null }
    }
    val inactiveIds = remember(inactive) { inactive.mapTo(mutableSetOf()) { it.id } }
    LaunchedEffect(inactiveIds, state.activeId, ui.stage.slotRevision) {
        ui.stage.dropTargets.keys.retainAll(inactiveIds + StageTaskGroups.NEW_GROUP_TARGET)
        if (state.groups.none { it.id == ui.stage.menuGroupId }) ui.stage.menuGroupId = null
    }
    Box(modifier.fillMaxSize().onGloballyPositioned { originRef.value = it.positionInRoot() }) {
        val railAlignment = when {
            rail.bottom -> Alignment.BottomCenter
            rail.horizontal -> Alignment.TopCenter
            rail.right -> AbsoluteAlignment.CenterRight
            else -> AbsoluteAlignment.CenterLeft
        }
        val railContainer = Modifier.align(railAlignment).absolutePadding(
            top = (railTopInsetDp + 6f).dp, bottom = (railBottomInsetDp + 6f).dp,
            left = (railSideInsetDp + 6f).dp, right = (railRightInsetDp + 6f).dp)
        if (collapsed) {
            StageRailHandle(rail, label("展开预览栏", "Show previews"), false,
                railContainer.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) if (awaitPointerEvent().type == PointerEventType.Enter) ui.stage.railRevealed = true
                    }
                }) { ui.stage.railRevealed = true }
        }
        val railContent: @Composable () -> Unit = {
            inactive.forEachIndexed { index, group ->
                key(group.id) {
                    val members = previewGroups.getValue(group.id)
                    val hovered = ui.stage.hoverId == group.id || dragTargetId == group.id
                    var origin by remember { mutableStateOf(Offset.Zero) }
                    var preview by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    val canSelect = !collapsed && !ui.stage.catalogDragging && (draggingId == null || draggingId == group.id)
                    val canEdit = canSelect && !busy
                    val canvas = Rect(originRef.value, Size(canvasW.toFloat(), canvasH.toFloat()))
                    val name = members.singleOrNull()?.takeIf { group.deferred.isEmpty() }?.let { app ->
                        val catalog = ui.allApps
                        val installedName = remember(catalog, app.pkg, app.userId) {
                            val key = app.appKey
                            catalog.firstOrNull { it.appKey == key }?.label
                        }
                        installedName ?: app.title.ifBlank { group.name }
                    } ?: group.name
                    fun activate() {
                        if (!canSelect) return
                        ui.stage.menuGroupId = null
                        ui.stage.switchRequest = StageGroupSwitchRequest(group.id)
                    }
                    fun showMenu(anchor: Offset) {
                        if (!canEdit || ui.stage.busy) return
                        ui.stage.menuGroupId = if (ui.stage.menuGroupId == group.id) null else group.id
                        menuAnchor = anchor
                    }
                    fun move(target: StageTaskGroup): Boolean {
                        val latest = ui.stage.groups ?: return false
                        if (!canEdit || ui.stage.busy || target.id == latest.activeId || group.id == latest.activeId) return false
                        val reordered = latest.reorderTo(group.id, target.id)
                        if (reordered == latest) return false
                        ui.stage.groups = reordered
                        return true
                    }
                    fun destination(point: Offset, latest: StageTaskGroups): StageRailDrop? {
                        val bounds = ui.stage.railBounds ?: return null
                        if (draggingId != group.id || ui.stage.busy || !canEdit || latest.activeId != state.activeId) return null
                        val margin = with(density) { 24.dp.toPx() }
                        val result = stageRailDrop(group.id, point, canvas, rail, bounds, margin, ui.stage.dropTargets, latest)
                        if (result != StageRailDrop.Merge) return result
                        val source = latest.groups.firstOrNull { it.id == group.id } ?: return null
                        val appKeys = scene.windows.associate { it.windowId to it.appKey }
                        return result.takeUnless { StageCatalogDropPolicy.conflicts(source, latest.active, appKeys) }
                    }
                    fun drop(point: Offset) {
                        val latest = ui.stage.groups ?: return
                        when (val result = destination(point, latest)) {
                            StageRailDrop.Merge -> ui.stage.mergeRequest = group.id
                            is StageRailDrop.Reorder -> ui.stage.groups = latest.reorderTo(group.id, result.targetId)
                            null -> Unit
                        }
                    }
                    val tile = Modifier
                        .onGloballyPositioned {
                            origin = it.positionInRoot()
                            if (!collapsed) ui.stage.dropTargets[group.id] = it.boundsInRoot()
                        }
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = name
                            if (!canSelect) disabled()
                            onClick { if (canSelect) activate(); canSelect }
                            if (canEdit) onLongClick(label("管理任务组", "Manage group")) { showMenu(origin); true }
                            if (canEdit) customActions = buildList {
                                inactive.getOrNull(index - 1)?.let { previous ->
                                    add(CustomAccessibilityAction(label("移到上一项", "Move earlier")) { move(previous) })
                                }
                                inactive.getOrNull(index + 1)?.let { next ->
                                    add(CustomAccessibilityAction(label("移到下一项", "Move later")) { move(next) })
                                }
                            }
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .stageTileGesture(group.id, canSelect, canEdit, rail.edge, state.activeId, ui.stage.slotRevision, canvas, scroll,
                            origin = { origin }, previewAt = { point -> preview?.stagePreviewAt(point) },
                            onTap = ::activate, onMenu = ::showMenu,
                            onDrag = { position ->
                                if (position == null) {
                                    if (draggingId == group.id) {
                                        draggingId = null
                                        dragTargetId = null
                                        mergeTargeted = false
                                    }
                                } else if (!ui.stage.busy && (draggingId == null || draggingId == group.id)) {
                                    draggingId = group.id
                                    dragPosition = position
                                    // Only recompose cards when the hovered destination changes, not on each MOVE.
                                    val result = ui.stage.groups?.let { destination(position, it) }
                                    dragTargetId = (result as? StageRailDrop.Reorder)?.targetId
                                    mergeTargeted = result == StageRailDrop.Merge
                                    ui.stage.menuGroupId = null
                                }
                            }, onDrop = ::drop, onMove = { step -> inactive.getOrNull(index + step)?.let { move(it) } },
                            onBrowse = { browsing ->
                                if (browsing) browsingId = group.id
                                else if (browsingId == group.id) browsingId = null
                            })
                    StagePreviewTile(rail, group, name, members, livePreviews,
                        highlighted = hovered || ui.stage.menuGroupId == group.id || ui.stage.switchRequest?.groupId == group.id,
                        dragging = draggingId == group.id, lowMemory = scene.memoryPressure >= 2, modifier = tile,
                        previewModifier = Modifier.onGloballyPositioned { preview = it })
                }
            }
        }
        if (!collapsed || railAnimatingOut) {
            val track = railContainer.graphicsLayer {
                alpha = slide
                val distance = (1f - slide) * (rail.depthDp + 12f).dp.toPx()
                if (rail.horizontal) translationY = if (rail.bottom) distance else -distance
                else translationX = if (towardRight) distance else -distance
            }.stageRailGlass(scene.memoryPressure >= 2)
                .onGloballyPositioned { if (!collapsed) ui.stage.railBounds = it.boundsInRoot() }
            val showCollapse = (autoHideRail || activeOverlaps) && reveal && !ui.showAppDrawer && !ui.stage.catalogDragging
            val actions: @Composable () -> Unit = {
                if (inactive.isNotEmpty()) {
                    val divider = if (rail.horizontal) Modifier.size(1.dp, 32.dp) else Modifier.size(32.dp, 1.dp)
                    Box(divider.background(OpalPalette.DividerColor))
                }
                val action = Modifier.size(actionsPlan.touchDp.dp)
                val enabled = !collapsed && !busy && !ui.stage.catalogDragging && draggingId == null
                val tools: @Composable () -> Unit = {
                    StageRailAction(label("新建任务组", "New task group"), manage = false,
                        emphasized = ui.stage.hoverId == StageTaskGroups.NEW_GROUP_TARGET,
                        enabled = enabled && state.groups.size < 16,
                        modifier = action.onGloballyPositioned {
                            if (!collapsed && state.groups.size < 16) ui.stage.dropTargets[StageTaskGroups.NEW_GROUP_TARGET] = it.boundsInRoot()
                            else ui.stage.dropTargets.remove(StageTaskGroups.NEW_GROUP_TARGET)
                        }) { ui.openStageAppPicker(newGroup = true) }
                    StageRailAction(label("管理当前任务组", "Manage current group"), manage = true,
                        emphasized = ui.stage.menuGroupId == state.activeId,
                        enabled = enabled && !ui.showAppDrawer,
                        modifier = action.onGloballyPositioned { manageAnchor = it.boundsInRoot().center }) {
                        if (!ui.stage.busy && ui.stage.groups?.activeId == state.activeId) {
                            menuAnchor = manageAnchor
                            ui.stage.menuGroupId = state.activeId
                        }
                    }
                }
                val gap = Arrangement.spacedBy(StageRailActionLayout.GAP_DP.dp)
                if (rail.horizontal == actionsPlan.stacked) Column(verticalArrangement = gap) { tools() }
                else Row(horizontalArrangement = gap) { tools() }
                if (showCollapse) {
                    StageRailHandle(rail, label("收起预览栏", "Hide previews"), true, Modifier) {
                        ui.stage.railRevealed = false
                    }
                }
            }
            // Reserve the add button outside the scrolling viewport. A short list hugs its
            // contents; overflow keeps normal trackpad, wheel and touchscreen navigation.
            val padding = ((rail.depthDp - 48f) / 2f).coerceIn(0f, 6f).dp
            if (rail.horizontal) {
                Row(track.height(rail.heightDp.dp).padding(horizontal = padding),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (inactive.isNotEmpty()) {
                        Row(Modifier.weight(1f, fill = false)
                            .desktopHorizontalScroll(scroll, mapWheelToRow = true).padding(vertical = padding),
                            horizontalArrangement = Arrangement.spacedBy(StageRailTileLayout.GAP_DP.dp)) { railContent() }
                    }
                    actions()
                }
            } else {
                Column(track.width(rail.widthDp.dp).padding(vertical = padding),
                    verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (inactive.isNotEmpty()) {
                        Column(Modifier.weight(1f, fill = false).desktopVerticalScroll(scroll).padding(horizontal = padding),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) { railContent() }
                    }
                    actions()
                }
            }
        }
        // A true anchored context menu, outside the rail's narrow layout and scroll bounds.
        val editingGroup = state.groups.firstOrNull { it.id == ui.stage.menuGroupId }
        if (editingGroup != null && !collapsed) {
            val members = scene.windows.filter { it.windowId in editingGroup.windows }
            Box(Modifier.fillMaxSize().zIndex(3f).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null
            ) { ui.stage.menuGroupId = null })
            val menuWidth = minOf(310.dp, with(density) { (rail.safe.width - 20.dp.toPx()).coerceAtLeast(1f).toDp() })
            val menuHeight = minOf(400.dp, with(density) { (rail.safe.height - 20.dp.toPx()).coerceAtLeast(1f).toDp() })
            var measuredHeight by remember(editingGroup.id, canvasW, canvasH) { mutableIntStateOf(0) }
            val anchor = menuAnchor - originRef.value
            val (x, y) = CompositorGeometry.computeAnchoredMenuPosition(
                anchor.x.roundToInt() - rail.safe.left, anchor.y.roundToInt() - rail.safe.top,
                with(density) { menuWidth.roundToPx() }, measuredHeight.takeIf { it > 0 } ?: with(density) { menuHeight.roundToPx() },
                rail.safe.width, rail.safe.height, density.density, 0f,
            )
            val revision = ui.stage.slotRevision
            val id = editingGroup.id
            fun current() = ui.stageRequested && !ui.memory.busy && ui.stage.canEditGroup(state, id, revision) &&
                StageLaunchController.isCurrent(revision)
            val removal = state.removeGroup(id)
            val isCurrent = id == state.activeId
            val resume = if (isCurrent) state.resumeCurrentRequest(scene.visibleWindows.mapTo(mutableSetOf()) { it.windowId }) else null
            key(revision, state.activeId, id) {
                StageGroupEditor(
                    group = editingGroup, zh = zh, appCount = members.size + editingGroup.deferred.size,
                    busy = busy || ui.memory.busy, active = isCurrent,
                    canMerge = !isCurrent && !StageCatalogDropPolicy.conflicts(editingGroup, state.active, scene.windows.associate { it.windowId to it.appKey }),
                    afterRemoval = removal?.active?.name, width = menuWidth, maxHeight = menuHeight,
                    onResume = resume?.let { request ->
                        {
                            if (current()) ui.stage.switchRequest = request
                            ui.stage.menuGroupId = null
                        }
                    },
                    onRemove = {
                        val latest = io.github.lengsukq.opaldesk.BridgeClient.sceneFlow.value
                        val visible = latest.visibleWindows.mapTo(mutableSetOf()) { it.windowId }
                        if (removal != null && current() && visible.all { it in state.active.windows } &&
                            state.coversScene(latest.windows.mapTo(mutableSetOf()) { it.windowId }, visible)) {
                            onRemove(removal, id)
                        } else android.widget.Toast.makeText(ctx, label("任务组已变化，请重试", "Group changed. Please try again."),
                            android.widget.Toast.LENGTH_SHORT).show()
                        ui.stage.menuGroupId = null
                    },
                    onRename = { name -> if (current()) ui.stage.groups = state.rename(id, name); ui.stage.menuGroupId = null },
                    onMerge = { if (current() && !isCurrent) ui.stage.mergeRequest = id; ui.stage.menuGroupId = null },
                    onSave = save@{
                        if (!current()) {
                            ui.stage.menuGroupId = null
                            return@save
                        }
                        // Capture the logical group, including deferred apps, never the rail's parked thumbnail frame.
                        val slot = ProfileConfigStore.stateFlow.value.activeSlotId
                        val stage = captureStageSlot(ui, scene, ctx)
                        val group = stage?.groups?.firstOrNull { it.id == editingGroup.id }
                        val snapshot = if (stage != null && group != null) WorkspaceSnapshot(WorkspaceLaunchMode.STAGE,
                            stage = stage.copy(groups = listOf(group), activeGroupId = group.id)) else null
                        templateScope.launch { saveWorkspaceTemplate(ctx, slot, snapshot, editingGroup.name) }
                        ui.stage.menuGroupId = null
                    },
                    onPreviewMode = { mode ->
                        if (current() && !ui.stage.busy) ui.stage.groups = state.copy(groups =
                            state.groups.map { if (it.id == id) it.copy(previewMode = mode) else it })
                    },
                    onDismiss = { ui.stage.menuGroupId = null },
                    modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset(x + rail.safe.left, y + rail.safe.top) }
                        .zIndex(4f).onGloballyPositioned { measuredHeight = it.size.height },
                )
            }
        }
        val dragged = draggingId?.let { id -> state.groups.firstOrNull { it.id == id } }
        if (dragged != null) {
            val win = previewGroups[dragged.id]?.firstOrNull()
            val bmp = win?.let { livePreviews[it.windowId] ?: LiveWindowPreviewRegistry.getCachedPreview(it.windowId) }
            val width = 96.dp
            val height = 64.dp
            Box(Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {
                val local = dragPosition - originRef.value
                IntOffset((local.x - width.toPx()/2f).roundToInt(), (local.y - height.toPx()/2f).roundToInt())
            }.size(width, height).zIndex(2f)
                .clip(OpalShapes.compact).background(OpalPalette.GlassPopover)
                .border(1.dp, OpalPalette.AccentBlue, OpalShapes.compact), contentAlignment = Alignment.Center) {
                if (mergeTargeted) OpalText(label("松手合并", "Drop to merge"), fontSize = 11.sp,
                    modifier = Modifier.padding(5.dp))
                else if (bmp != null && !bmp.isRecycled) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize().clip(OpalShapes.compact), contentScale = ContentScale.Fit)
                else OpalText(dragged.name, fontSize = 10.sp, modifier = Modifier.padding(5.dp))
            }
        }
    }
}

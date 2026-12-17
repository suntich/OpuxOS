package io.github.lengsukq.opaldesk.compositor

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.settings.DexSettingsCategory

/**
 * Consolidated Compose state holder for transient desktop workspace overlays and menus.
 * Keeping these mutable states in a single @Stable holder avoids 80-parameter lambda captures
 * (which can exceed the 255-register DEX threshold under R8 full-mode optimization).
 */
enum class PopoverAnchorSource {
    DOCK,
    TOP_BAR,
    FULLSCREEN_BAR,
}

@Stable
class WorkspaceUiState(initialSpotlightPulse: Long) {
    internal val memory = WorkspaceMemorySession(this)
    internal val stage = StageSessionState()
    internal val multitask = MultitaskState()
    internal var windowDockInsets by mutableStateOf(DockEdgeInsetsDp())
    internal var windowTopInsetDp by mutableStateOf(io.github.lengsukq.opaldesk.protocol.CompositorGeometry.TOP_BAR_DP)
    internal var workMode by mutableStateOf(WorkspaceMode.DESKTOP)
        private set
    internal var stageRequested: Boolean
        get() = workMode == WorkspaceMode.STAGE
        set(value) = switchWorkspace(if (value) WorkspaceMode.STAGE else WorkspaceMode.DESKTOP)
    internal var multitaskRequested: Boolean
        get() = workMode == WorkspaceMode.MULTITASK
        set(value) = switchWorkspace(if (value) WorkspaceMode.MULTITASK else WorkspaceMode.DESKTOP)

    internal var consumedLaunchRequest by mutableStateOf<Long?>(null)

    internal var workspaceModeRevision = 0L
        private set
    internal var workspaceModeResolved by mutableStateOf(false)
        private set

    internal fun switchWorkspace(next: WorkspaceMode) {
        workspaceModeResolved = true
        if (next == workMode) return
        memory.changingMode()
        workspaceModeRevision++
        if (multitaskRequested) multitask.leaveMode()
        dismissAllPopovers()
        exposeMotion.clear()
        desktopDropGrid = null
        isWidgetEditMode = false
        showWidgetStore = false
        snapPreviewRect = null
        if (next == WorkspaceMode.MULTITASK && showDexSettings) minimizeDexSettings(dexSettingsInitialCategory)
        workMode = next
    }

    var allApps by mutableStateOf<List<InstalledAppEntry>>(emptyList())
    var lastSpotlightTogglePulse by mutableLongStateOf(initialSpotlightPulse)
    var showSpotlight by mutableStateOf(false)
    var desktopDropGrid by mutableStateOf<io.github.lengsukq.opaldesk.widgets.DesktopDropGrid?>(null)
    private var appDrawerVisible by mutableStateOf(false)
    var showAppDrawer: Boolean
        get() = appDrawerVisible
        set(value) {
            appDrawerVisible = value
            if (!value) {
                val assist = stage.pickerSplitAssist
                if (stageRequested && stage.splitAssist == null && assist?.groupId == stage.groups?.activeId)
                    stage.splitAssist = assist
                stage.addAppPicker = false
                stage.newGroupPicker = false
                stage.pickerSplitAssist = null
            }
        }

    internal fun toggleAppPicker() {
        if (showAppDrawer) { showAppDrawer = false; return }
        if (stageRequested) openStageAppPicker() else {
            dismissAllPopovers()
            showAppDrawer = true
        }
    }

    /** Reuse the app center, without creating an empty group before selection. */
    internal fun openStageAppPicker(newGroup: Boolean = false) {
        if (!stageRequested || stage.busy) return
        val assist = stage.splitAssist
        dismissAllPopovers()
        stage.pickerSplitAssist = assist
        stage.addAppPicker = true
        stage.newGroupPicker = newGroup
        showAppDrawer = true
    }
    internal val exposeMotion = ExposeMotionState()
    private var exposeVisible by mutableStateOf(false)
    var showExposeOverview: Boolean
        get() = exposeVisible
        set(value) {
            exposeMotion.setOpen(value)
            exposeVisible = value
        }
    var showExposeTools by mutableStateOf(false)
    var showWorkstationMenu by mutableStateOf(false)
    var showTilingPopover by mutableStateOf(false)
    var tilingAnchor by mutableStateOf(PopoverAnchorSource.TOP_BAR)

    internal fun toggleTilingPopover(anchor: PopoverAnchorSource) {
        if (multitaskRequested) { openExposeOverview(); return }
        val next = !(showTilingPopover && tilingAnchor == anchor)
        dismissAllPopovers()
        tilingAnchor = anchor
        showTilingPopover = next
    }
    var showControlCenter by mutableStateOf(false)
    var showFileShelf by mutableStateOf(false)
    fun toggleFileShelf() {
        val next = !showFileShelf
        dismissAllPopovers()
        showFileShelf = next
    }
    var controlCenterInitialTab by mutableIntStateOf(0)
    var controlCenterAnchor by mutableStateOf(PopoverAnchorSource.DOCK)
    var notificationCenterAnchor by mutableStateOf(PopoverAnchorSource.DOCK)
    var showDexSettings by mutableStateOf(false)
    var dexSettingsMinimized by mutableStateOf(false)
        private set
    private var settingsInFront by mutableStateOf(false)
    private var fullscreenOwner by mutableStateOf<Int?>(null)

    internal fun onFullscreenOwnerChanged(windowId: Int?) {
        if (fullscreenOwner == windowId) return
        fullscreenOwner = windowId
        // Keep the existing settings composition and scroll position, but release its
        // editor. Explicitly reopening settings from the fullscreen menu is allowed.
        if (windowId != null) dexSettingsFocused = false
    }

    internal fun canPresentSettings(owner: Int? = fullscreenOwner): Boolean =
        showDexSettings && (owner == null || (owner == fullscreenOwner && dexSettingsFocused))
    private var settingsInputOwner: FocusManager? = null
    var dexSettingsFocused: Boolean
        get() = settingsInFront
        set(value) {
            settingsInFront = value
            // Lowering the retained settings window does not blur its editor. Release only
            // this group's focus before the app DOWN can be queued behind a stale local IME.
            if (!value) {
                val owner = settingsInputOwner ?: return
                settingsInputOwner = null
                owner.clearFocus(force = true)
            }
        }

    internal fun onDexSettingsGroupFocus(manager: FocusManager, hasFocus: Boolean) {
        if (hasFocus) settingsInputOwner = manager
        else if (settingsInputOwner === manager) settingsInputOwner = null
    }

    val dexSettingsRunning: Boolean get() = showDexSettings || dexSettingsMinimized
    var dexSettingsInitialCategory by mutableStateOf(DexSettingsCategory.APPEARANCE)
    var showDpiPopover by mutableStateOf(false)
    var showResolutionModal by mutableStateOf(false)
    var showImePopover by mutableStateOf(false)
    var showShortcutsPopover by mutableStateOf(false)
    var showFeatureGuide by mutableStateOf(false)
    var showFaqModal by mutableStateOf(false)
    var showNotificationCenter by mutableStateOf(false)
    var showWidgetStore by mutableStateOf(false)
    var isWidgetEditMode by mutableStateOf(false)
    var showExitSlotModal by mutableStateOf(false)
    var savingOnExit by mutableStateOf(false)
    private var appDisplayTarget by mutableStateOf<Pair<String, String>?>(null)
    private var appCropPreviewDp by mutableStateOf<Int?>(null)
    var editingAppDpiTarget: Pair<String, String>?
        get() = appDisplayTarget
        set(value) {
            if (appDisplayTarget != value) appCropPreviewDp = null
            appDisplayTarget = value
        }

    fun previewAppTopCrop(pkg: String, dp: Int) {
        if (appDisplayTarget?.first == pkg) {
            appCropPreviewDp = dp.coerceIn(0, io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.MAX_TOP_CROP_DP)
        }
    }

    fun appTopCropPreviewFor(pkg: String): Int? =
        if (appDisplayTarget?.first == pkg) appCropPreviewDp else null
    // Replay ownership belongs to the Activity ticket, not to this composition.
    var contextMenuTarget by mutableStateOf<Triple<String, CompositorWindow?, Offset>?>(null)
    var windowHeaderMenu by mutableStateOf<WindowHeaderMenuRequest?>(null)

    fun openWindowHeaderMenu(request: WindowHeaderMenuRequest) {
        dismissAllPopovers()
        windowHeaderMenu = request
    }
    var guideIconMenuPos by mutableStateOf<Offset?>(null)
    var wallpaperMenuPos by mutableStateOf<Offset?>(null)
    var snapPreviewRect by mutableStateOf<WindowRect?>(null)
    var orbDockCollapsePulse by mutableLongStateOf(0L)
    val dockLastTapMsByPkg = mutableMapOf<String, Long>()

    fun openDexSettings(category: DexSettingsCategory = DexSettingsCategory.APPEARANCE) {
        dismissAllPopovers()
        if (!dexSettingsMinimized || category != DexSettingsCategory.APPEARANCE) {
            dexSettingsInitialCategory = category
        }
        dexSettingsMinimized = false
        dexSettingsFocused = true
        showDexSettings = true
    }

    fun minimizeDexSettings(category: DexSettingsCategory) {
        dexSettingsInitialCategory = category
        dexSettingsMinimized = true
        dexSettingsFocused = false
        showDexSettings = false
    }

    fun closeDexSettings() {
        dexSettingsMinimized = false
        dexSettingsFocused = false
        showDexSettings = false
    }

    fun openExposeOverview(openTools: Boolean = false) {
        dismissAllPopovers()
        showExposeTools = openTools
        showExposeOverview = true
    }

    fun closeExposeOverview() {
        showExposeTools = false
        showExposeOverview = false
        showExposeTools = false
    }

    fun openSpotlightAppMenu(appKey: String, window: CompositorWindow?, anchor: Offset) {
        if (showSpotlight && appKey.isNotBlank()) {
            contextMenuTarget = Triple(appKey, window, anchor)
        }
    }

    fun dismissSpotlightLayer() {
        if (contextMenuTarget != null) contextMenuTarget = null
        else showSpotlight = false
    }

    fun localOverlayNeedsFocus(hasPendingPairing: Boolean): Boolean =
        multitask.pickerOpen || multitask.interacting || multitask.splitToolsOpen || stage.menuGroupId != null || stage.splitAssist != null || showSpotlight ||
            showAppDrawer ||
            showExposeOverview ||
            showWorkstationMenu ||
            showTilingPopover ||
            contextMenuTarget != null ||
            guideIconMenuPos != null ||
            wallpaperMenuPos != null ||
            showControlCenter ||
            showFileShelf ||
            (showDexSettings && dexSettingsFocused) ||
            showDpiPopover ||
            showResolutionModal ||
            showImePopover ||
            showShortcutsPopover ||
            showFeatureGuide ||
            showFaqModal ||
            showNotificationCenter ||
            showWidgetStore ||
            showExitSlotModal ||
            editingAppDpiTarget != null ||
            windowHeaderMenu != null ||
            hasPendingPairing

    fun hasAnyOpenOverlay(ignoreAppDrawer: Boolean = false, ignoreStageEditor: Boolean = false): Boolean =
        (!ignoreStageEditor && stage.menuGroupId != null) || multitask.pickerOpen || multitask.splitToolsOpen ||
            multitask.interacting || showSpotlight ||
            (showAppDrawer && !ignoreAppDrawer) ||
            showExposeOverview ||
            showWorkstationMenu ||
            showTilingPopover ||
            showControlCenter ||
            showFileShelf ||
            canPresentSettings() ||
            showDpiPopover ||
            showResolutionModal ||
            showImePopover ||
            showShortcutsPopover ||
            showFeatureGuide ||
            showFaqModal ||
            showNotificationCenter ||
            showWidgetStore ||
            isWidgetEditMode ||
            showExitSlotModal ||
            editingAppDpiTarget != null ||
            contextMenuTarget != null ||
            windowHeaderMenu != null ||
            guideIconMenuPos != null ||
            wallpaperMenuPos != null

    fun dismissAnyOpenOverlay(): Boolean {
        // Esc dismisses one layer. An independent settings window stays open behind popovers.
        when {
            multitask.splitDrag != null -> multitask.splitDrag = null
            multitask.drag != null -> multitask.drag = null
            multitask.splitToolsOpen -> multitask.splitToolsOpen = false
            multitask.pickerOpen -> multitask.pickerBack?.invoke() ?: run { multitask.pickerOpen = false }
            savingOnExit && showExitSlotModal -> return true
            stage.menuGroupId != null -> stage.menuGroupId = null
            stage.splitAssist != null -> stage.splitAssist = null
            editingAppDpiTarget != null -> editingAppDpiTarget = null
            showExitSlotModal -> showExitSlotModal = false
            windowHeaderMenu != null -> windowHeaderMenu = null
            contextMenuTarget != null -> contextMenuTarget = null
            wallpaperMenuPos != null -> wallpaperMenuPos = null
            guideIconMenuPos != null -> guideIconMenuPos = null
            showFaqModal -> showFaqModal = false
            showFeatureGuide -> showFeatureGuide = false
            showWidgetStore -> showWidgetStore = false
            showShortcutsPopover -> showShortcutsPopover = false
            showImePopover -> showImePopover = false
            showResolutionModal -> showResolutionModal = false
            showDpiPopover -> showDpiPopover = false
            showTilingPopover -> showTilingPopover = false
            showWorkstationMenu -> showWorkstationMenu = false
            showNotificationCenter -> showNotificationCenter = false
            showControlCenter -> showControlCenter = false
            showFileShelf -> showFileShelf = false
            showSpotlight -> showSpotlight = false
            showAppDrawer -> showAppDrawer = false
            showExposeOverview -> {
                if (showExposeTools) showExposeTools = false
                else showExposeOverview = false
            }
            isWidgetEditMode -> isWidgetEditMode = false
            showDexSettings && dexSettingsFocused -> closeDexSettings()
            else -> return false
        }
        return true
    }

    fun dismissAllPopovers() {
        multitask.pickerOpen = false
        multitask.splitToolsOpen = false
        multitask.splitDrag = null
        multitask.drag = null
        stage.menuGroupId = null
        showSpotlight = false
        showAppDrawer = false
        stage.splitAssist = null
        showExposeOverview = false
        showExposeTools = false
        showWorkstationMenu = false
        showTilingPopover = false
        showControlCenter = false
        showFileShelf = false
        showDpiPopover = false
        showResolutionModal = false
        showImePopover = false
        showShortcutsPopover = false
        showFeatureGuide = false
        showFaqModal = false
        showNotificationCenter = false
        showWidgetStore = false
        contextMenuTarget = null
        windowHeaderMenu = null
        guideIconMenuPos = null
        wallpaperMenuPos = null
        orbDockCollapsePulse = SystemClock.uptimeMillis()
    }
}

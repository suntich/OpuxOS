package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.bar.BarComponentRegistry
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.bar.BarRegion
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class WindowHeaderMenuTest {
    @Test fun multitaskKeepsAppToolbarAndTopRowInputAcrossModeSwitches() {
        fun crop(card: Boolean, preview: Int? = null) =
            windowSurfaceTopCropPx(card, preview, savedDp = 48, contentDpi = 390, contentHeight = 2674)
        assertEquals(117, crop(false))
        assertEquals(0, crop(true))
        assertEquals(0, crop(true, 28))
        assertEquals(0f, mapViewYToDisplayY(0f, 1337, 2674, crop(true)), 0.001f)
        assertEquals(60f, mapViewYToDisplayY(30f, 1337, 2674, crop(true)), 0.001f)
        assertEquals(117, crop(false))
        assertEquals(0, crop(false, 0))
        assertEquals(68, crop(false, 28))
    }

    @Test fun stagePreservesToolbarAndFirstInputRowAcrossParkingResizeAndExit() {
        val ui = WorkspaceUiState(0L)
        val active = CompositorWindow(
            windowId = 5, pkg = "example.chat", activityClass = "Chat", title = "Chat",
            state = "LIVE", presentation = "FLOATING", frame = WindowRect(0, 0, 1440, 2674),
            contentWidth = 1440, contentHeight = 2674, contentDpi = 390,
            displayId = 89, taskId = 11, zOrder = 1, focused = true,
            snapshotVersion = 0, hasSnapshot = false, userId = 10,
        )
        val parked = active.copy(stageParked = true, focused = false)
        fun crop(win: CompositorWindow) = windowSurfaceTopCropPx(
            false, ui.windowTopCropOverrideDp(win), savedDp = 48,
            contentDpi = win.contentDpi, contentHeight = win.contentHeight,
        )
        assertEquals(117, crop(active))
        ui.switchWorkspace(WorkspaceMode.STAGE)
        assertEquals(0, crop(active)) // Before the first group or work area is ready.
        ui.stage.groups = StageTaskGroups(listOf(StageTaskGroup(1, "Chat", setOf(5))), activeId = 1)
        ui.editingAppDpiTarget = active.pkg to active.title
        ui.previewAppTopCrop(active.pkg, 28)
        for (win in listOf(parked, active, active.copy(contentHeight = 1260))) {
            val px = crop(win)
            assertEquals(0, px)
            val h = win.contentHeight
            assertEquals(0f, mapViewYToDisplayY(0f, h / 2, h, px), 0.001f)
            assertEquals(60f, mapViewYToDisplayY(30f, h / 2, h, px), 0.001f)
        }
        ui.editingAppDpiTarget = null // End preview without changing the saved desktop setting.
        ui.switchWorkspace(WorkspaceMode.DESKTOP)
        assertEquals(0, crop(active)) // Group teardown is not complete yet.
        ui.stage.groups = null
        assertEquals(0, crop(parked))
        // An Activity restart can lose the group state before the daemon releases its Stage frame.
        assertEquals(0, crop(active.copy(stageFrame = true)))
        assertEquals(117, crop(active.copy(stageFrame = false)))
        ui.switchWorkspace(WorkspaceMode.MULTITASK)
        assertEquals(0, crop(active)) // No card yet, including a fullscreen transition.
        ui.switchWorkspace(WorkspaceMode.DESKTOP)
        assertEquals(0, crop(active.copy(multitaskFrame = true)))
        assertEquals(117, crop(active))
        ui.editingAppDpiTarget = active.pkg to active.title
        ui.previewAppTopCrop(active.pkg, 28)
        assertEquals(68, crop(active))
    }

    @Test fun configuredMoreAndVisibleActionsRespectWindowWidth() {
        val layout = BarComponentRegistry.default(BarKind.WINDOW).move("more", BarRegion.LEFT, 0)
        val available = WindowHeaderCommand.entries.toSet()
        val wide = WindowHeaderPolicy.resolve(layout, 400f, true, true)
        assertEquals("more", wide.layout.visibleItems(BarRegion.LEFT).first())
        assertTrue(wide.overflowCommands(available).isEmpty())
        val narrow = WindowHeaderPolicy.resolve(layout, 100f, true, true)
        assertEquals(1, narrow.layout.visibleItems().count { it == "more" })
        assertTrue(narrow.overflowCommands(available).contains(WindowHeaderCommand.DPI))
        assertTrue(narrow.overflowCommands(available).all { it.id !in narrow.layout.visibleItems() })
        val missing = WindowHeaderPolicy.resolve(layout.remove("more"), 400f, false, true)
        assertEquals("more", missing.layout.visibleItems(BarRegion.RIGHT).last())
        assertFalse("dpi" in missing.layout.visibleItems())
        assertFalse(WindowHeaderCommand.DPI in missing.overflowCommands(available - WindowHeaderCommand.DPI))
    }

    @Test fun narrowWindowsMoveDpiIntoMenu() {
        assertFalse(WindowHeaderPolicy.showInlineDpi(299f))
        assertTrue(WindowHeaderPolicy.showInlineDpi(300f))
        assertTrue(WindowHeaderPolicy.showInlineDpi(540f))
        assertFalse(WindowHeaderPolicy.showTitle(249f))
        assertTrue(WindowHeaderPolicy.showTitle(250f))
    }

    @Test fun dismissingHeaderMenuPreservesSettingsWindow() {
        val ui = WorkspaceUiState(0L)
        ui.showDexSettings = true
        ui.windowHeaderMenu = WindowHeaderMenuRequest(1, Offset.Zero, emptyList())
        assertTrue(ui.localOverlayNeedsFocus(false))
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(ui.windowHeaderMenu)
        assertTrue(ui.showDexSettings)
    }

    @Test fun dismissingAppDpiOnlyClosesItsOwnEditor() {
        val ui = WorkspaceUiState(0L)
        ui.showDexSettings = true
        ui.editingAppDpiTarget = "example.app" to "Example"
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(ui.editingAppDpiTarget)
        assertTrue(ui.showDexSettings)
    }

    @Test fun escapeClosesOneOverlayAtATimeAndKeepsSettings() {
        val ui = WorkspaceUiState(0L)
        ui.showDexSettings = true
        ui.dexSettingsFocused = true
        ui.showControlCenter = true
        ui.showWidgetStore = true
        assertTrue(ui.dismissAnyOpenOverlay())
        assertFalse(ui.showWidgetStore)
        assertTrue(ui.showControlCenter)
        assertTrue(ui.showDexSettings)
        assertTrue(ui.dismissAnyOpenOverlay())
        assertFalse(ui.showControlCenter)
        assertTrue(ui.showDexSettings)
        assertTrue(ui.dismissAnyOpenOverlay())
        assertFalse(ui.showDexSettings)
    }

    @Test fun cropPreviewIsScopedToTargetAndClearedOnDismissal() {
        val ui = WorkspaceUiState(0L)
        ui.editingAppDpiTarget = "example.app" to "Example"
        ui.previewAppTopCrop("example.app", 28)
        assertEquals(28, ui.appTopCropPreviewFor("example.app"))
        assertNull(ui.appTopCropPreviewFor("other.app"))
        ui.previewAppTopCrop("other.app", 16)
        assertEquals(28, ui.appTopCropPreviewFor("example.app"))
        ui.previewAppTopCrop("example.app", 999)
        assertEquals(48, ui.appTopCropPreviewFor("example.app"))
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(ui.appTopCropPreviewFor("example.app"))
        ui.editingAppDpiTarget = "example.app" to "Example"
        assertNull(ui.appTopCropPreviewFor("example.app"))
    }
}

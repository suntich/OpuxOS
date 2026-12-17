package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.prefs.SavedStageWorkspace
import io.github.lengsukq.opaldesk.prefs.StageModeConfig
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.prefs.StageWorkspaceCodec
import org.junit.Assert.*
import org.junit.Test

class StageRailPlanTest {
    private fun plan(
        w: Int, h: Int, scale: Float = 1f, edge: StageRailPosition = StageRailPosition.AUTO,
        left: Float = 0f, right: Float = 0f, top: Float = 28f, bottom: Float = 0f, autoHide: Boolean = false,
    ) = StageRailPlan.resolve(w, h, scale, w / scale < 600f,
        StageModeConfig(railPosition = edge, autoHideRail = autoHide), left, right, top, bottom)

    @Test fun previewDensityReclaimsRealWorkAreaAndNeverShrinksIconHitArea() {
        val styles = io.github.lengsukq.opaldesk.prefs.StageRailDensity.entries
        for (edge in listOf(StageRailPosition.TOP, StageRailPosition.RIGHT)) {
            val plans = styles.map { style ->
                StageRailPlan.resolve(1920, 1080, 1f, false,
                    StageModeConfig(railPosition = edge, railDensity = style), 0f, 0f, 0f, 0f)
            }
            assertTrue(plans.zipWithNext().all { (before, after) -> before.depthDp > after.depthDp })
            val icon = StageRailTileLayout.resolve(plans.last(), listOf(.5f, 2f))
            assertEquals(48f, icon.widthDp, 0f)
            assertEquals(48f, icon.heightDp, 0f)
            assertEquals(0f, icon.captionDp, 0f)
        }
    }

    @Test fun phoneRotationTabletAndExternalScreenUseAvailableSpace() {
        val phone = plan(1440, 3200, 3.5f, bottom = 64f)
        val rotated = plan(3200, 1440, 3.5f)
        val tablet = plan(2560, 1600, 2f, left = 64f)
        val external = plan(3840, 2160, 1.5f)
        assertEquals(StageRailPosition.TOP, phone.edge)
        assertEquals(StageRailPosition.LEFT, rotated.edge)
        assertEquals(StageRailPosition.RIGHT, tablet.edge)
        assertEquals(StageRailPosition.LEFT, external.edge)
        assertTrue(rotated.widthDp < tablet.widthDp && tablet.widthDp < external.widthDp)
        assertEquals(StageRailPosition.TOP, plan(840, 825, left = 74f, top = 0f).edge)
        assertEquals(StageRailPosition.BOTTOM, plan(850, 1420, top = 92f).edge)
    }

    @Test fun eachExplicitEdgeSharesReservationAndRevealCoordinatesWithTheDrawer() {
        for (edge in StageRailPosition.entries - StageRailPosition.AUTO) {
            val rail = plan(1800, 2400, 2f, edge, left = 62f, right = 8f, top = 36f, bottom = 72f)
            assertEquals(edge, rail.edge)
            assertFalse(rail.overlay)
            assertTrue(rail.drawerInset(edge) > 0)
            assertFalse(rail.overlaps(requireNotNull(rail.workArea), 2f))
            val safe = rail.safe
            val x = if (rail.horizontal) 900f else (if (rail.right) safe.right else safe.left).toFloat()
            val y = if (!rail.horizontal) 1200f else (if (rail.bottom) safe.bottom else safe.top).toFloat()
            assertTrue(rail.nearEdge(x, y, 2f))
            assertFalse(rail.nearEdge(900f, 1200f, 2f))
            assertFalse(rail.nearEdge(1f, 1f, 2f))
            assertFalse(rail.nearEdge(1799f, 2399f, 2f))
            (StageRailPosition.entries - edge).forEach { assertEquals(0f, rail.drawerInset(it), 0f) }
        }
    }

    @Test fun tinyAndAutoHiddenRailsOverlayRatherThanShrinkingTheAppOrInvalidatingItsFrame() {
        val tiny = plan(600, 900, 2f, StageRailPosition.RIGHT)
        assertTrue(tiny.overlay)
        assertTrue(requireNotNull(tiny.workArea).width >= 260)
        val wide = plan(1920, 1080, 1.5f, StageRailPosition.BOTTOM, autoHide = true)
        assertTrue(wide.overlay)
        assertTrue(wide.overlaps(requireNotNull(wide.workArea), 1.5f))
        assertNull(plan(220, 600, 1f).workArea)
    }

    @Test fun everyEdgeKeepsPhoneTabletAndDesktopBoundsInsideInsetsAtFractionalDensities() {
        val displays = listOf(
            Triple(1080, 2400, 3f), Triple(2400, 1080, 3f), Triple(1440, 3200, 3.5f),
            Triple(1920, 1080, 1.25f), Triple(2560, 1600, 2.125f), Triple(3840, 2160, 1.5f),
        )
        for ((width, height, scale) in displays) for (edge in StageRailPosition.entries) {
            val rail = plan(width, height, scale, edge, left = 8f, right = 4f, top = 32f, bottom = 40f)
            val area = requireNotNull(rail.workArea)
            assertTrue(area.left >= rail.safe.left && area.top >= rail.safe.top)
            assertTrue(area.right <= rail.safe.right && area.bottom <= rail.safe.bottom)
            assertEquals(0, area.width % 2)
            assertEquals(0, area.height % 2)
            if (!rail.overlay) assertFalse(rail.overlaps(area, scale))
        }
    }

    @Test fun eachSlotKeepsItsEdgeAndMissingOrUnknownPreferencesRemainAutomatic() {
        val base = ProfileConfigStore.defaultSlots().toMutableList()
        StageRailPosition.entries.forEachIndexed { i, edge ->
            base[i] = base[i].copy(stageWorkspace = SavedStageWorkspace(config = StageModeConfig(railPosition = edge)))
        }
        val state = ProfileStoreState(activeSlotId = 1, slots = base, workingConfig = base[1])
        val saved = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(state))!!
        assertEquals(StageRailPosition.entries.toList(), saved.slots.map { it.stageWorkspace?.config?.railPosition })
        for (obj in listOf(emptyMap(), mapOf("railPosition" to "UNKNOWN"))) {
            assertEquals(StageRailPosition.AUTO, StageWorkspaceCodec.parse(obj)?.config?.railPosition)
        }
    }
}

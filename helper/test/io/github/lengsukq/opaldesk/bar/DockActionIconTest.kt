package io.github.lengsukq.opaldesk.bar

import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import org.junit.Assert.*
import org.junit.Test

class DockActionIconTest {
    @Test fun onlySystemButtonsParticipate() {
        val expected = BarComponentRegistry.items(BarKind.DOCK).map { it.id }
            .filterNot { it == BarComponentId.PINNED || it == BarComponentId.WIDGETS }
        val supported = BarIconPreferences.items(BarKind.DOCK).map { it.id }
        assertEquals(expected, supported)
        val glyphs = supported.mapNotNull { dockActionGlyph(it) }
        assertEquals(expected.size, glyphs.distinct().size)

        for (id in listOf(BarComponentId.PINNED, BarComponentId.WIDGETS, "unknown",
                BarComponentRegistry.dockAppId("com.example.primary#u999"))) {
            assertNull(dockActionGlyph(id))
            val icons = BarIconPreferences(BarIconStyle.ROUND)
            assertEquals(icons, icons.withStyle(BarKind.DOCK, id, BarIconStyle.DUO))
        }
    }

    @Test fun stageRecoveryUsesItsExistingDesktopActionButRetainsItsOwnStyle() {
        val stage = DockCapabilities(true, true, true, true, true)
        val layout = BarComponentRegistry.default(BarKind.DOCK).remove(BarComponentId.EXPOSE)
        val id = DockComponentPolicy.resolve(layout, stage).recovery.single()
        val icons = BarIconPreferences().withStyle(BarKind.DOCK, id, BarIconStyle.SOLID)
        assertEquals(ChromeGlyph.HOME_DESKTOP, dockActionGlyph(id, stageMode = true))
        assertEquals(ChromeGlyph.EXPOSE, dockActionGlyph(id))
        assertEquals(BarIconStyle.SOLID, icons.style(BarKind.DOCK, id))
        assertEquals(BarIconStyle.CLASSIC, icons.style(BarKind.DOCK, BarComponentId.DESKTOP))
        assertEquals(BarIconStyle.CLASSIC, icons.style(BarKind.TOP, id))
    }

    @Test fun everyStyleStaysWithItsButtonAcrossMoveHideAndRestore() {
        val buttons = BarIconPreferences.items(BarKind.DOCK).map { it.id }
        for (style in BarIconStyle.entries) for (id in buttons) {
            val icons = BarIconPreferences().withStyle(BarKind.DOCK, id, style)
            val layout = BarComponentRegistry.default(BarKind.DOCK)
                .setItemVisible(id, false).move(id, BarRegion.RIGHT, 0)
            val restored = BarLayoutStore.decode(BarKind.DOCK, BarLayoutStore.encode(layout))!!
                .setItemVisible(id, true)
            val styles = BarIconPreferences.decode(icons.encode())
            assertEquals(id, restored.visibleItems(BarRegion.RIGHT).first())
            for (key in buttons) {
                val expected = if (key == id) style else BarIconStyle.CLASSIC
                assertEquals(expected, styles.style(BarKind.DOCK, key))
            }
        }
    }
}

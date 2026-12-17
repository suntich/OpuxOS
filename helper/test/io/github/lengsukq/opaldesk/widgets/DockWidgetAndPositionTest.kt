package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.prefs.DockPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockWidgetAndPositionTest {

    @Test
    fun `position change allowed only when dock is enabled and orb mode is off`() {
        assertTrue(DockCustomizationStore.canChangePosition(dockVisible = true, orbMode = false))
        assertFalse(DockCustomizationStore.canChangePosition(dockVisible = false, orbMode = false))
        assertFalse(DockCustomizationStore.canChangePosition(dockVisible = true, orbMode = true))
        assertFalse(DockCustomizationStore.canChangePosition(dockVisible = false, orbMode = true))
    }

    @Test
    fun `edge insets reserve space only on active dock edge`() {
        val bottom = DockAppearancePolicy.computeEdgeInsetsDp(
            visible = true, scale = 1f, isCompactWidth = false, position = DockPosition.BOTTOM,
        )
        assertTrue(bottom.bottom >= 44f)
        assertEquals(0f, bottom.top, 0.01f)
        assertEquals(0f, bottom.left, 0.01f)
        assertEquals(0f, bottom.right, 0.01f)

        val top = DockAppearancePolicy.computeEdgeInsetsDp(
            visible = true, scale = 1f, isCompactWidth = false, position = DockPosition.TOP,
        )
        assertEquals(bottom.bottom, top.top, 0.01f)
        assertEquals(0f, top.bottom, 0.01f)

        val left = DockAppearancePolicy.computeEdgeInsetsDp(
            visible = true, scale = 1f, isCompactWidth = false, position = DockPosition.LEFT,
        )
        assertEquals(bottom.bottom, left.left, 0.01f)
        assertEquals(0f, left.right, 0.01f)

        val right = DockAppearancePolicy.computeEdgeInsetsDp(
            visible = true, scale = 1f, isCompactWidth = false, position = DockPosition.RIGHT,
        )
        assertEquals(bottom.bottom, right.right, 0.01f)
        assertEquals(0f, right.left, 0.01f)

        val hidden = DockAppearancePolicy.computeEdgeInsetsDp(
            visible = false, scale = 1f, isCompactWidth = false, position = DockPosition.LEFT,
        )
        assertEquals(0f, hidden.left, 0.01f)
    }

    @Test
    fun `dock widget stack allows multiple widgets and removes on repeat`() {
        val s1 = DockCustomizationStore.applyDockWidgetToggle(emptyList(), DockWidgetType.PERF_POWER.id)
        assertEquals(listOf(DockWidgetType.PERF_POWER.id), s1)

        val s2 = DockCustomizationStore.applyDockWidgetToggle(s1, DockWidgetType.TIME_STATUS_COMBO.id)
        assertEquals(listOf(DockWidgetType.PERF_POWER.id, DockWidgetType.TIME_STATUS_COMBO.id), s2)

        val s3 = DockCustomizationStore.applyDockWidgetToggle(s2, DockWidgetType.MINI_MEDIA.id)
        assertEquals(
            listOf(DockWidgetType.PERF_POWER.id, DockWidgetType.TIME_STATUS_COMBO.id, DockWidgetType.MINI_MEDIA.id),
            s3,
        )

        val s4 = DockCustomizationStore.applyDockWidgetToggle(s3, DockWidgetType.MINI_MEDIA.id)
        assertEquals(listOf(DockWidgetType.PERF_POWER.id, DockWidgetType.TIME_STATUS_COMBO.id), s4)
    }

    @Test
    fun `dock widget stack reorder moves item accurately`() {
        val initial = listOf(DockWidgetType.PERF_POWER.id, DockWidgetType.MINI_MEDIA.id, DockWidgetType.NET_FPS.id)
        val moved = DockCustomizationStore.applyDockWidgetReorder(initial, fromIndex = 2, toIndex = 0)
        assertEquals(listOf(DockWidgetType.NET_FPS.id, DockWidgetType.PERF_POWER.id, DockWidgetType.MINI_MEDIA.id), moved)
    }

    @Test
    fun `resolveActive filters unknown ids and preserves multi-widget stack order`() {
        val resolved = DockWidgetType.resolveActive(
            listOf("invalid", DockWidgetType.NET_FPS.id, DockWidgetType.BATTERY_CHARGE.id, DockWidgetType.TIME_WEATHER.id),
        )
        assertEquals(
            listOf(DockWidgetType.NET_FPS, DockWidgetType.BATTERY_CHARGE, DockWidgetType.TIME_WEATHER),
            resolved,
        )
    }

    @Test
    fun `telemetry math formats watts net speed cpu and gpu accurately`() {
        assertEquals("+24.6W", DockTelemetryMath.formatWatts(24.6f, isCharging = true))
        assertEquals("4.2W", DockTelemetryMath.formatWatts(-4.2f, isCharging = false))
        assertEquals("4.6M", DockTelemetryMath.formatNetSpeed(4_850_000L))
        assertEquals("512K", DockTelemetryMath.formatNetSpeed(512 * 1024L))
        assertEquals("600B", DockTelemetryMath.formatNetSpeed(600L))
        assertEquals("—W", DockTelemetryMath.formatWatts(Float.NaN, false))
        assertEquals("—°", DockTelemetryMath.formatTemp(Float.NaN))
        assertEquals("—", DockTelemetryMath.formatNetSpeed(-1L))
        assertEquals("—", DockTelemetrySnapshot().batteryText)
        assertEquals("—", DockTelemetrySnapshot().cpuText)
        assertEquals("—", DockTelemetrySnapshot().refreshText)
        for (type in DockWidgetType.entries) {
            assertEquals(2, DockWidgetOptionsStore.labels(type, true).size)
            assertEquals(2, DockWidgetOptionsStore.labels(type, false).size)
        }

        // Microamps vs milliamps OEM normalization
        val wattsFromMicroA = DockTelemetryMath.computePowerWatts(currentNowRaw = -1_500_000, voltageMv = 4000)
        val wattsFromMilliA = DockTelemetryMath.computePowerWatts(currentNowRaw = 1500, voltageMv = 4000)
        assertEquals(6.0f, wattsFromMicroA, 0.05f)
        assertEquals(6.0f, wattsFromMilliA, 0.05f)

        val t1 = DockTelemetryMath.parseCpuTicks("cpu  100 0 100 800 0 0 0 0")
        val t2 = DockTelemetryMath.parseCpuTicks("cpu  200 0 200 1000 0 0 0 0")
        assertEquals(50, DockTelemetryMath.computeCpuPercent(t1, t2))

        assertEquals(40, DockTelemetryMath.parseGpuBusyPercent("4000 10000"))
        assertEquals(73, DockTelemetryMath.parseGpuBusyPercent("73"))
        assertNull(DockTelemetryMath.parseGpuBusyPercent(""))
    }
}

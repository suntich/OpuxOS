package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.widgets.renderers.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class WidgetFutureTimePolicyTest {
    @Test fun pastAndCurrentMinuteAreRejected() {
        val zone = ZoneId.of("Asia/Shanghai")
        val date = LocalDate.of(2026, 11, 30)
        val now = date.atTime(14, 30, 20).atZone(zone).toInstant()
        assertNull(WidgetFutureTimePolicy.futureMinute(date.minusDays(1), 23, 59, now, zone))
        assertNull(WidgetFutureTimePolicy.futureMinute(date, 14, 29, now, zone))
        assertNull(WidgetFutureTimePolicy.futureMinute(date, 14, 30, now, zone))
        assertNotNull(WidgetFutureTimePolicy.futureMinute(date, 14, 31, now, zone))
        assertNotNull(WidgetFutureTimePolicy.futureMinute(date.plusDays(1), 0, 0, now, zone))
        assertNull(WidgetFutureTimePolicy.futureMinute(date, 24, 0, now, zone))
    }

    @Test fun nextMinuteRollsOverAndDstGapIsInvalid() {
        val zone = ZoneId.of("America/Los_Angeles")
        val date = LocalDate.of(2026, 3, 7)
        val now = date.atTime(23, 59, 59).atZone(zone).toInstant()
        val next = WidgetFutureTimePolicy.nextMinute(now, zone)
        assertEquals(date.plusDays(1), next.toLocalDate())
        assertEquals(LocalTime.MIDNIGHT, next.toLocalTime())
        assertNull(WidgetFutureTimePolicy.futureMinute(date.plusDays(1), 2, 30, now, zone))
        assertNotNull(WidgetFutureTimePolicy.futureMinute(date.plusDays(1), 3, 0, now, zone))
    }

    @Test fun deadlineRoundTripsAndLegacyTaskHasNoDeadline() {
        val task = TodoItemConfig("a", "A", dueAtMs = 1796029999000L)
        assertEquals(listOf(task), decodeTodoChecklistConfig(encodeTodoChecklistConfig(TodoChecklistConfig(listOf(task)))).items)
        assertEquals(0L, decodeTodoChecklistConfig("""{"items":[{"id":"old","text":"Legacy","done":false}]}""").items.single().dueAtMs)
    }
}

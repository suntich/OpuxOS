package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.diagnostics.CastSessionDiagnostics
import io.github.lengsukq.opalcast.diagnostics.CastSessionEnd
import io.github.lengsukq.opalcast.diagnostics.CastSessionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CastSessionDiagnosticsTest {
    @Test
    fun retainsNewestTwentyFixedFormatEntriesWithoutMutatingSnapshots() {
        val diagnostics = CastSessionDiagnostics()
        repeat(23) {
            diagnostics.record(CastSessionPhase.APPROVAL, CastSessionEnd.TIMEOUT, false, it.toLong())
        }
        val snapshot = diagnostics.snapshot()
        diagnostics.record(CastSessionPhase.AUTHENTICATED, CastSessionEnd.PEER_EOF, true, 500L)

        assertEquals(20, snapshot.size)
        assertEquals("OpalCastSession: phase=APPROVAL end=TIMEOUT udp=false elapsedMs=3", snapshot.first())
        assertTrue(snapshot.last().endsWith("elapsedMs=22"))
        assertEquals(
            "OpalCastSession: phase=AUTHENTICATED end=PEER_EOF udp=true elapsedMs=500",
            diagnostics.snapshot().last(),
        )
    }
}

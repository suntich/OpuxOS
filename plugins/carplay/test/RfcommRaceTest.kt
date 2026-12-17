package io.github.lengsukq.opaldesk.extensions.carplay

import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import org.junit.Assert.*
import org.junit.Test

class RfcommRaceTest {
    private class Socket : AutoCloseable {
        var closed = false
        override fun close() { closed = true }
    }

    @Test fun oneFailedRouteDoesNotAbortTheOther() {
        val race = RfcommRace<Socket>()
        race.outgoingFailed(IOException())
        assertFalse(race.finished)
        val incoming = Socket()
        race.connected(incoming)
        assertSame(incoming, race.await(0, MILLISECONDS))
        assertFalse(incoming.closed)
    }

    @Test fun twoExplicitFailuresCompleteWithoutWaitingForTimeout() {
        val race = RfcommRace<Socket>()
        race.outgoingFailed(IOException())
        race.incomingFailed(IOException())
        assertTrue(race.finished)
        assertThrows(ExecutionException::class.java) { race.await(0, MILLISECONDS) }
    }

    @Test fun timeoutClosesLateSocket() {
        val race = RfcommRace<Socket>()
        assertThrows(TimeoutException::class.java) { race.await(0, MILLISECONDS) }
        val late = Socket()
        race.connected(late)
        assertTrue(late.closed)
    }

    @Test fun simultaneousConnectionsKeepOnlyFirst() {
        val race = RfcommRace<Socket>()
        val first = Socket()
        val other = Socket()
        race.connected(first)
        race.connected(other)
        assertSame(first, race.await(0, MILLISECONDS))
        assertFalse(first.closed)
        assertTrue(other.closed)
    }

    @Test fun aBorrowedDiscoveryIsCancelledBeforeDialling() {
        val race = RfcommRace<Socket>()
        val socket = Socket()
        val events = mutableListOf<String>()
        race.dial(socket, { events.add("cancel") }, { events.add("connect") })
        assertEquals(listOf("cancel", "connect"), events)
        assertSame(socket, race.await(0, MILLISECONDS))
    }

    @Test fun optionalScanPermissionDoesNotReplaceTheSecureSocketCheck() {
        val race = RfcommRace<Socket>()
        val socket = Socket()
        var attempts = 0
        race.dial(socket, { throw SecurityException() }, { attempts++ })
        assertEquals(1, attempts)
        assertSame(socket, race.await(0, MILLISECONDS))
    }

    @Test fun incomingWhileCancellingInquiryPreventsCompetingDial() {
        val race = RfcommRace<Socket>()
        val incoming = Socket()
        race.dial(Socket(), { race.connected(incoming) }, { fail("inbound won") })
        assertSame(incoming, race.await(0, MILLISECONDS))
    }

    @Test fun failedDialClosesSocketWhileKeepingTheListener() {
        val race = RfcommRace<Socket>()
        val socket = Socket()
        val diagnostics = RfcommDiagnostics()
        race.dial(socket, {}, { throw IOException("private") }) { error ->
            diagnostics.dialFailed(RfcommDialStep.CONNECT, error, 12)
        }
        assertEquals("rfcomm_inbound_timeout_c_bt12_pu", diagnostics.failureCode("rfcomm_inbound_timeout"))
        assertTrue(socket.closed)
        assertFalse(race.finished)
        val incoming = Socket()
        race.connected(incoming)
        assertSame(incoming, race.await(0, MILLISECONDS))
    }

    @Test fun capabilityAcceptDrainsForeignAndSelectedSocketsWithoutPromotingEither() {
        val diagnostics = RfcommDiagnostics().apply { probeListening() }
        val race = RfcommRace<Socket>()
        val other = Socket()
        val selected = Socket()
        val sockets = ArrayDeque(listOf(other, selected))
        diagnostics.drainProbes(sockets::removeFirst, { it === selected }) { sockets.isNotEmpty() || !selected.closed }
        assertTrue(other.closed)
        assertTrue(selected.closed)
        assertFalse(race.finished)
        assertEquals("rfcomm_timeout_ps", diagnostics.failureCode("rfcomm_timeout"))
    }

    @Test fun closingTheConnectionDiscardsLateProbesWithoutChangingOutcome() {
        val diagnostics = RfcommDiagnostics().apply { probeListening() }
        var active = true
        val late = Socket()
        diagnostics.drainProbes({ active = false; late }, { fail("stale probe evaluated"); false }) { active }
        assertTrue(late.closed)
        assertEquals("rfcomm_timeout_pl", diagnostics.failureCode("rfcomm_timeout"))
    }

    @Test fun bluetoothDiagnosticsDistinguishCreationRejectionAndNeverIncludeMessages() {
        val diagnostics = RfcommDiagnostics().apply { probeListening() }
        diagnostics.drainProbes<Socket>({ throw IOException("peer-private") }, { true }) { true }
        diagnostics.dialFailed(RfcommDialStep.CREATE, SecurityException("peer-private"), 12)
        assertEquals("rfcomm_connect_s_permission_pf", diagnostics.failureCode("rfcomm_connect"))
        diagnostics.dialFailed(RfcommDialStep.CONNECT, IOException("peer-private"), Int.MAX_VALUE)
        assertEquals("rfcomm_inbound_timeout_c_io_pf", diagnostics.failureCode("rfcomm_inbound_timeout"))
    }

    @Test fun timeoutReportsOnlyTheUnfinishedRouteAndDoesNotLeakErrors() {
        fun timeout(race: RfcommRace<Socket>) =
            assertThrows(RfcommTimeout::class.java) { race.await(0, MILLISECONDS) }.code
        assertEquals("rfcomm_timeout", timeout(RfcommRace()))
        assertEquals("rfcomm_inbound_timeout", timeout(RfcommRace<Socket>().apply {
            repeat(2) { outgoingFailed(IOException("private")) }
        }))
        assertEquals("rfcomm_dial_timeout", timeout(RfcommRace<Socket>().apply {
            incomingFailed(IOException("private"))
        }))
    }
}

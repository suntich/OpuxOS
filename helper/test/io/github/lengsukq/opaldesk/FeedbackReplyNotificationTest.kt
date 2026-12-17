package io.github.lengsukq.opaldesk

import com.sun.net.httpserver.HttpServer
import io.github.lengsukq.opaldesk.diagnostics.FeedbackHistoryLogic
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRemoteItem
import io.github.lengsukq.opaldesk.diagnostics.FeedbackResolutionStatus
import io.github.lengsukq.opaldesk.diagnostics.FeedbackStatusParser
import io.github.lengsukq.opaldesk.diagnostics.FeedbackSync
import io.github.lengsukq.opaldesk.diagnostics.ReplyDelivery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class FeedbackReplyNotificationTest {
    private val id = "abcdef01000000000000000000000001"
    private val other = "abcdef01000000000000000000000002"
    private val local = FeedbackRecord(id, "ABCDEF01", "touch", "1.0.42", 1234)
    private val reply = FeedbackRemoteItem(
        id, "ABCDEF01", FeedbackResolutionStatus.OPEN, replyNote = "Thanks", replyId = "34",
    )

    private fun merge(current: FeedbackRecord, item: FeedbackRemoteItem = reply) =
        FeedbackHistoryLogic.mergeRemoteStatuses(listOf(current), mapOf(id to item), 1500).single()

    @Test
    fun onlyAnOwnedExactEventCanGenerateAnAlert() {
        assertEquals(local, merge(local, reply.copy(eventId = other)))
        assertEquals(local, merge(local, reply.copy(shortCode = "DEADBEEF")))
        assertEquals(listOf(local), FeedbackHistoryLogic.upsertLookedUpRecord(listOf(local), reply.copy(eventId = other), 10))
        val recovered = FeedbackHistoryLogic.upsertLookedUpRecord(emptyList(), reply, 10).single()
        assertFalse(merge(recovered).replyUnread)
        assertTrue(FeedbackHistoryLogic.pending(listOf(recovered, local.copy(status = FeedbackResolutionStatus.IGNORED))).isEmpty())
        assertFalse(merge(local, reply.copy(canNotify = false)).alertPending)
        assertFalse(merge(local, reply.copy(replyNote = "")).alertPending)
    }

    @Test
    fun deliveryAndReadReceiptsSurviveRestartAndGuardNewerReplies() {
        val first = merge(local)
        assertTrue(first.alertPending)
        assertTrue(first.replyUnread)
        val delivered = first.copy(alertPending = false)
        val snapshot = FeedbackStatusParser.serializeRecordsJson(listOf(delivered))
        val restored = FeedbackStatusParser.parseRecordsJson(snapshot).single()
        assertFalse(merge(restored).alertPending)
        val read = FeedbackHistoryLogic.markReplyRead(listOf(restored), first).single()
        assertFalse(merge(read).replyUnread)
        assertFalse(merge(read, reply.copy(updatedAt = "another status timestamp")).alertPending)
        val newer = merge(read, reply.copy(replyId = "35"))
        assertTrue(newer.alertPending)
        assertTrue(FeedbackHistoryLogic.markReplyRead(listOf(newer), first).single().replyUnread)
        val next = merge(read, reply.copy(replyNote = "Changed"))
        assertTrue(next.replyUnread)
    }

    @Test
    fun upgradeToIdentifiedRepliesAndTemporaryEmptyNotesDoNotReplayOldMessages() {
        val old = local.copy(replyNote = reply.replyNote)
        val migrated = merge(old)
        assertFalse(migrated.replyUnread)
        val blank = merge(migrated, reply.copy(replyNote = "", replyId = ""))
        assertFalse(merge(blank).alertPending)
        val oldWorker = merge(local, reply.copy(replyId = ""))
        assertTrue(oldWorker.replyUnread)
        val read = FeedbackHistoryLogic.markReplyRead(listOf(oldWorker), oldWorker).single()
        assertFalse(merge(read).alertPending)
    }

    @Test
    fun realSyncPathRetriesFailureAndStopsAfterTerminalReplyWithoutPublicLookups() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val endpoint = "http://127.0.0.1:${server.address.port}"
        var calls = 0
        val queries = mutableListOf<String>()
        try {
            server.createContext("/") { exchange ->
                queries += exchange.requestURI.toASCIIString()
                if (++calls == 1) {
                    exchange.sendResponseHeaders(503, -1)
                    exchange.close()
                } else {
                    val body = """{"schema":1,"items":{
                        "$id":{"shortCode":"ABCDEF01","replyId":"34","replyNote":"Thanks","status":"resolved"},
                        "$other":{"shortCode":"ABCDEF01","replyId":"42","replyNote":"Unrequested"}
                    }}""".toByteArray()
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
            }
            server.start()
            val recovered = local.copy(eventId = other, fromCodeLookup = true)
            val current = listOf(local, recovered)
            fun check(records: List<FeedbackRecord>) =
                FeedbackSync.fetch(endpoint, records, false, { "inst-feedback" }, allowLocalhostForTests = true)
            val failure = check(current)
            assertFalse(failure.outcome.success)
            assertEquals(current, failure.applyTo(current, 1))
            val success = check(current)
            assertEquals(setOf(id), success.verified.keys)
            val updated = success.applyTo(current, 2)
            assertTrue(updated.first().replyUnread)
            assertFalse(updated.last().replyUnread)
            assertTrue(FeedbackHistoryLogic.pending(updated).isEmpty())
            assertTrue(check(updated).verified.isEmpty())
            assertEquals(2, calls)
            assertTrue(queries.all { it == "/v1/feedback/status?installation_id=inst-feedback&event_ids=$id" })
            assertEquals(listOf(recovered), success.applyTo(listOf(recovered), 3))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun upgradeBaselinesOldRepliesAndTracksLateRepliesForSevenDays() {
        val oldJson = """{"version":1,"records":[{"eventId":"$id","shortCode":"ABCDEF01","summary":"Report"}]}"""
        val old = FeedbackStatusParser.parseRecordsJson(oldJson).single()
        val closed = merge(old, reply.copy(status = FeedbackResolutionStatus.RESOLVED_OTHER))
        assertFalse(closed.alertPending)
        assertTrue(closed.replyTracked)
        assertTrue(closed.watching(1600))
        assertFalse(closed.due(1600))
        val late = 1500 + FeedbackHistoryLogic.CLOSED_INTERVAL_MS
        assertTrue(closed.due(late))
        val answered = FeedbackHistoryLogic.mergeRemoteStatuses(
            listOf(closed), mapOf(id to reply.copy(status = FeedbackResolutionStatus.RESOLVED_OTHER, replyId = "35")), late,
        ).single()
        assertTrue(answered.alertPending)
        assertFalse(answered.watching(1501 + FeedbackHistoryLogic.CLOSED_WINDOW_MS))
        assertTrue(local.watching(1501 + FeedbackHistoryLogic.CLOSED_WINDOW_MS))
        assertTrue(merge(answered).watching(1501 + FeedbackHistoryLogic.CLOSED_WINDOW_MS))
    }

    @Test
    fun denialKeepsUnreadWithoutReplayingWhileTransportFailureCanRetry() {
        val first = listOf(merge(local))
        val denied = FeedbackHistoryLogic.deliverPending(first) { ReplyDelivery.IN_APP_ONLY }
        assertTrue(denied.single().replyUnread)
        assertFalse(denied.single().alertPending)
        val again = FeedbackHistoryLogic.deliverPending(denied) { error("replayed after grant") }
        assertEquals(denied, again)
        val failed = FeedbackHistoryLogic.deliverPending(first) { ReplyDelivery.RETRY }
        assertTrue(failed.single().alertPending)
        val posted = FeedbackHistoryLogic.deliverPending(failed) { ReplyDelivery.POSTED }
        assertFalse(posted.single().alertPending)
        assertFalse(merge(posted.single()).alertPending)
    }
}

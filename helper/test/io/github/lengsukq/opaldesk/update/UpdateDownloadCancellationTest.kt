package io.github.lengsukq.opaldesk.update

import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadCancellationTest {
    private class Connection : HttpURLConnection(URL("https://example.invalid")) {
        var closes = 0
        override fun connect() = Unit
        override fun disconnect() { closes++ }
        override fun usingProxy() = false
    }

    @Test fun cancellationDispatchesCloseOnlyOnce() {
        val queued = mutableListOf<() -> Unit>()
        val cancellation = UpdateDownloadCancellation { queued.add(it) }
        val connection = Connection()
        cancellation.attach(connection)
        cancellation.cancel()
        cancellation.cancel()
        assertTrue(cancellation.isCancelled)
        assertEquals(0, connection.closes)
        assertEquals(1, queued.size)
        queued.single().invoke()
        assertEquals(1, connection.closes)
        assertThrows(InterruptedException::class.java) { cancellation.checkActive() }
    }

    @Test fun cancellationBeforeHandshakePreventsRequest() {
        val cancellation = UpdateDownloadCancellation { it() }
        cancellation.cancel()
        assertThrows(InterruptedException::class.java) { cancellation.attach(Connection()) }
        val next = UpdateDownloadCancellation { it() }
        assertFalse(next.isCancelled)
        next.checkActive()
    }

    @Test fun cancellationTargetsLatestRedirectConnection() {
        val cancellation = UpdateDownloadCancellation { it() }
        val first = Connection()
        val second = Connection()
        cancellation.attach(first)
        cancellation.attach(second)
        cancellation.cancel()
        assertEquals(0, first.closes)
        assertEquals(1, second.closes)
    }
}

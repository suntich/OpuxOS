package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import java.util.concurrent.CompletableFuture
import org.junit.Assert.*
import org.junit.Test

class CarPlayServicesTest {
    private val requests = mutableListOf<String>()
    private val replies = mutableListOf<(Int?) -> Unit>()
    private val services = CarPlayServices<String> { info, done ->
        requests += info
        replies += done
        if (info == "failed") throw IllegalStateException()
    }
    private val announced = CompletableFuture<Int>()

    @Test fun secondPeerQueuedWhileUnrelatedDeviceIsResolving() {
        services.offer("TV", "unrelated")
        services.offer("Car", "receiver")
        services.offer("Car", "updated")
        assertEquals(listOf("unrelated"), requests)
        replies[0](null)
        replies[0](1234) // duplicate callback from an earlier attempt
        assertEquals(listOf("unrelated", "updated"), requests)
        replies[1](39717)
        assertEquals(39717, services.port(announced, null, 0))
    }

    @Test fun lostAndRediscoveredServiceIgnoresOldCallback() {
        services.offer("Car", "before")
        services.lost("Car")
        services.offer("Car", "after")
        replies[0](2345)
        assertEquals(listOf("before", "after"), requests)
        replies[1](3456)
        assertEquals(3456, services.port(announced, null, 0))
    }

    @Test fun failedResolutionAndInvalidPortDoNotDiscardLaterPeerOrAnnouncement() {
        services.offer("A", "first")
        services.offer("B", "failed")
        services.offer("C", "final")
        replies[0](22)
        assertEquals(listOf("first", "failed", "final"), requests)
        replies[2](7000)
        announced.complete(55555)
        assertEquals(55555, services.port(announced, null, 0))
    }

    @Test fun manualFallbackOnlyWhenNoAnnouncementAndSessionOpen() {
        assertEquals(5000, services.port(announced, null, 0))
        assertEquals(2345, services.port(announced, " 2345 ", 0))
        assertNull(services.port(announced, "65536", 0))
        assertNull(services.port(announced, "80", 0))
        services.offer("Car", "receiver")
        services.close()
        replies.single()(55555)
        assertNull(services.port(announced, "2345", 0))
    }

    @Test fun discoveryQueueIsBounded() {
        repeat(300) { services.offer(it.toString(), it.toString()) }
        while (requests.size < 300) {
            val count = requests.size
            replies.last()(null)
            if (count == requests.size) break
        }
        assertEquals(17, requests.size)
    }
}

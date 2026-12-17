package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkGattSetupTest {
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private var retries = 0
    private var discoveries = 0
    private val errors = mutableListOf<String>()
    private val link = CarlinkGattSetup(
        schedule = { ms, action -> timers.add(ms to action) },
        reconnect = { retries++ },
        discover = { discoveries++ },
        fail = { errors.add(it) }
    )

    @Test fun noMtuCallbackStillDiscoversAndSubscribesExactlyOnce() {
        link.connecting()
        link.connected { true }
        assertEquals(2500L, timers.last().first)
        timers.last().second()
        link.mtuComplete()
        assertEquals(1, discoveries)
        assertTrue(link.servicesReady())
        assertFalse(link.servicesReady())
        assertTrue(link.subscribed())
        assertFalse(link.subscribed())
        timers.toList().forEach { it.second() }
        assertEquals(0, retries)
        assertTrue(errors.isEmpty())
    }

    @Test fun immediateMtuRejectionAndNormalCallbackBothMakeProgress() {
        for (accepted in listOf(false, true)) {
            var calls = 0
            val connection = CarlinkGattSetup({ _, _ -> }, { fail() }, { calls++ }, { fail(it) })
            connection.connecting()
            connection.connected { accepted }
            assertEquals(if (accepted) 0 else 1, calls)
            connection.mtuComplete()
            assertEquals(1, calls)
        }
    }

    @Test fun stalledLinkRetriesOnceAndIgnoresOldGeneration() {
        link.connecting()
        val first = timers.last().second
        first()
        link.connected { fail(); false }
        timers.last().second()
        link.connecting()
        first()
        assertTrue(errors.isEmpty())
        timers.last().second()
        assertEquals(1, retries)
        assertEquals(listOf("ble_connect_timeout"), errors)
    }

    @Test fun transientDisconnectReopensBeforePairingOnly() {
        link.connecting()
        link.linkFailed("ble_link_133")
        timers.last().second()
        link.connecting()
        link.connected { false }
        assertTrue(link.servicesReady())
        assertTrue(link.subscribed())
        link.linkFailed("ble_link_8")
        assertEquals(listOf("ble_link_8"), errors)
        assertEquals(1, retries)
    }

    @Test fun missingServiceCallbackIsDistinctFromMissingSubscription() {
        for (services in listOf(false, true)) {
            val connection = CarlinkGattSetup({ ms, action -> timers.add(ms to action) },
                { fail() }, {}, { errors.add(it) })
            connection.connecting()
            connection.connected { false }
            if (services) connection.servicesReady()
            timers.last().second()
            assertFalse(connection.subscribed())
        }
        assertEquals(listOf("ble_services_timeout","ble_subscribe_timeout"), errors)
    }

    @Test fun defaultCarlinkRouteDoesNotWaitForDescriptorEvenWhenPresent() {
        link.connecting()
        link.connected { false }
        assertTrue(link.servicesReady())
        var ready = 0
        link.notificationsEnabled(remoteSubscription(emptyMap()), "CCCD", { fail("unexpected CCCD write") }) { ready++ }
        timers.last().second()
        assertFalse(link.subscribed())
        assertEquals(1, ready)
        assertTrue(errors.isEmpty())
        assertFalse(remoteSubscription(mapOf(REMOTE_CCCD to "false")))
    }

    @Test fun optionalRemoteSubscriptionWaitsForConfirmation() {
        link.connecting()
        link.connected { false }
        assertTrue(link.servicesReady())
        var writes = 0
        val remote = remoteSubscription(mapOf(REMOTE_CCCD to "true"))
        link.notificationsEnabled(remote, "CCCD", { writes++ }) {
            fail("pairing before confirmation")
        }
        assertEquals(1, writes)
        assertTrue(link.subscribed())
        assertFalse(link.subscribed())
        timers.last().second()
        assertTrue(errors.isEmpty())
    }

    @Test fun absentDescriptorStillUsesLocalNotifications() {
        link.connecting()
        link.connected { false }
        assertTrue(link.servicesReady())
        var ready = false
        link.notificationsEnabled<String>(true, null, { fail() }) { ready = true }
        assertTrue(ready)
        timers.last().second()
        assertTrue(errors.isEmpty())
    }
}

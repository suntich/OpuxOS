package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.ui.PickerCatalogSubscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerCatalogSubscriptionTest {
    @Test fun resumeUsesNewClientAndRejectsQueuedCallbacksFromOldOne() {
        val started = mutableListOf<Any>()
        val stopped = mutableListOf<Any>()
        lateinit var owner: PickerCatalogSubscription<Any>
        owner = PickerCatalogSubscription(::Any,
            { assertTrue(owner.owns(it)); started.add(it) },
            { assertFalse(owner.owns(it)); stopped.add(it) },
        )
        owner.resume()
        owner.resume()
        val first = started.single()
        owner.pause()
        owner.pause()
        assertEquals(listOf(first), stopped)
        owner.resume()
        assertEquals(2, started.size)
        assertFalse(owner.owns(first))
        assertTrue(owner.owns(started.last()))
        owner.pause()
        assertEquals(started, stopped)
    }
}

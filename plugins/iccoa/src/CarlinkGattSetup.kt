package io.github.lengsukq.opaldesk.extensions.iccoa

/** All transitions run on the same handler as the Android GATT callbacks. */
internal class CarlinkGattSetup(
    private val schedule: (Long, () -> Unit) -> Unit,
    private val reconnect: () -> Unit,
    private val discover: () -> Unit,
    private val fail: (String) -> Unit,
) {
    private enum class Stage { IDLE, CONNECT, RETRY, MTU, SERVICES, SUBSCRIBE, READY, FAILED }
    private var stage = Stage.IDLE
    private var retried = false
    private var generation = 0

    private fun enter(next: Stage, delay: Long, timeout: () -> Unit) {
        stage = next
        val token = ++generation
        schedule(delay) { if (stage == next && generation == token) timeout() }
    }

    fun connecting() {
        check(stage == Stage.IDLE || stage == Stage.RETRY)
        enter(Stage.CONNECT, if (retried) 20000L else 12000L) { linkFailed("ble_connect_timeout") }
    }

    fun linkFailed(code: String) {
        if (stage == Stage.RETRY || stage == Stage.FAILED) return
        if (!retried && stage == Stage.CONNECT) {
            retried = true
            enter(Stage.RETRY, 800, reconnect)
        } else {
            stage = Stage.FAILED
            fail(code)
        }
    }

    fun connected(requestMtu: () -> Boolean) {
        if (stage != Stage.CONNECT) return
        // A queued MTU request does not guarantee a callback. Do not gate discovery on it.
        enter(Stage.MTU, 2500, ::mtuComplete)
        if (!requestMtu()) mtuComplete()
    }

    fun mtuComplete() {
        if (stage != Stage.MTU) return
        enter(Stage.SERVICES, 12000) { linkFailed("ble_services_timeout") }
        discover()
    }

    fun servicesReady(): Boolean {
        if (stage != Stage.SERVICES) return false
        enter(Stage.SUBSCRIBE, 8000) { linkFailed("ble_subscribe_timeout") }
        return true
    }

    // Carlink peers may publish a CCCD but never acknowledge writes to it.
    // Only queue a remote write for receivers explicitly configured to need one.
    fun <T : Any> notificationsEnabled(
        remote: Boolean, descriptor: T?, writeRemote: (T) -> Unit, ready: () -> Unit
    ) {
        if (stage != Stage.SUBSCRIBE) return
        if (remote && descriptor != null) writeRemote(descriptor)
        else if (subscribed()) ready()
    }

    fun subscribed(): Boolean {
        if (stage != Stage.SUBSCRIBE) return false
        stage = Stage.READY
        return true
    }
}

internal const val REMOTE_CCCD = "remote_cccd"

internal fun remoteSubscription(settings: Map<String, String>) = settings[REMOTE_CCCD] == "true"

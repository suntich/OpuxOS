package io.github.lengsukq.opaldesk.cast

/** Confined to the NSD executor. Each attempt owns a fresh platform listener. */
internal class NsdOperation<K : Any, L : Any> {
    enum class Phase { IDLE, STARTING, ACTIVE, FAILED }

    var phase = Phase.IDLE
        private set
    private var key: K? = null
    private var listener: L? = null

    fun matches(request: K) = key == request && listener != null

    fun begin(request: K, owner: L) {
        check(listener == null)
        listener = owner
        key = request
        phase = Phase.STARTING
    }

    fun owns(owner: L) = listener === owner

    fun started(owner: L): Boolean {
        if (!owns(owner)) return false
        phase = Phase.ACTIVE
        return true
    }

    fun finished(owner: L, failed: Boolean): Boolean {
        if (!owns(owner)) return false
        stop()
        if (failed) phase = Phase.FAILED
        return true
    }

    fun stop(): L? {
        val previous = listener
        listener = null
        key = null
        phase = Phase.IDLE
        return previous
    }
}

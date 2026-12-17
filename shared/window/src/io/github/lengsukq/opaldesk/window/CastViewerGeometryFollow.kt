package io.github.lengsukq.opaldesk.window

import android.os.Handler
import android.os.Looper

/** Reads settled window metrics only for the same connected receiver session. */
internal class CastViewerGeometryFollow<Owner : Any>(private val post: (Runnable) -> Unit = { task ->
    Handler(Looper.getMainLooper()).postDelayed(task, 150)
}) {
    private var generation = 0L

    fun schedule(current: () -> Owner?, read: () -> Triple<Int, Int, Int>, send: (Owner, Triple<Int, Int, Int>) -> Unit) {
        val expected = ++generation
        val owner = current() ?: return
        post(Runnable {
            if (expected == generation && current() === owner) send(owner, read())
        })
    }
}

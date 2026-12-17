package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.prefs.HomeWorkspaceChoice
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import org.junit.Assert.*
import org.junit.Test

class HomeWorkspaceLaunchTest {
    private val choice = HomeWorkspaceChoice(3, WorkspaceLaunchMode.STAGE, "layout_test")

    @Test fun confirmedChoiceIsSingleUseAndNeverAutomaticallyResumesAnotherWorkspace() {
        val nonce = HomeWorkspaceLaunch.issue(choice, now = 1L)
        assertNull(HomeWorkspaceLaunch.consume(1L, null, now = 2L))
        assertNull(HomeWorkspaceLaunch.consume(2L, "other", now = 3L))
        val launch = requireNotNull(HomeWorkspaceLaunch.consume(3L, nonce, now = 4L))
        assertSame(choice, launch.explicit)
        assertEquals(choice.mode, launch.mode)
        assertFalse(launch.allowAutomatic)
        assertNull(HomeWorkspaceLaunch.consume(4L, nonce, now = 5L))
    }

    @Test fun expiredOrCancelledTokensFailClosedAndLateCancellationCannotAffectTheNextStart() {
        val expired = HomeWorkspaceLaunch.issue(choice, now = 0L)
        assertNull(HomeWorkspaceLaunch.consume(1L, expired, now = 20_000L))
        val old = HomeWorkspaceLaunch.issue(choice, now = 30_000L)
        HomeWorkspaceLaunch.cancel(old)
        assertNull(HomeWorkspaceLaunch.consume(2L, old, now = 30_001L))
        val fresh = HomeWorkspaceLaunch.issue(choice, now = 30_002L)
        HomeWorkspaceLaunch.cancel(old)
        assertNotNull(HomeWorkspaceLaunch.consume(3L, fresh, now = 30_003L))
    }
}

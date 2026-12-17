package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.OpalCastWireCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastWorkspaceQuickWireTest {
    @Test fun onlyEligibleDesktopVersionAdvertisesQuickActions() {
        assertTrue(OpalCastWireCodec.workspaceQuickAvailable(OpalCastClient.DISPLAY_MODE_DEX, 1))
        assertFalse(OpalCastWireCodec.workspaceQuickAvailable(OpalCastClient.DISPLAY_MODE_DEX, 0))
        assertFalse(OpalCastWireCodec.workspaceQuickAvailable(OpalCastClient.DISPLAY_MODE_DEX, 2))
        assertFalse(OpalCastWireCodec.workspaceQuickAvailable(OpalCastClient.DISPLAY_MODE_MIRROR, 1))
        assertFalse(OpalCastWireCodec.workspaceQuickAvailable(-1, 1))
    }
}

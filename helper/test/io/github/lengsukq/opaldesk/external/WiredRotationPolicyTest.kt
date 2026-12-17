package io.github.lengsukq.opaldesk.external

import org.junit.Assert.*
import org.junit.Test

class WiredRotationPolicyTest {
    @Test fun anglesAndDefault() {
        assertEquals(0,WiredRotationPolicy.sanitize(-1))
        assertEquals(0,WiredRotationPolicy.sanitize(45))
        assertEquals(listOf(0,1,2,3),WiredRotationPolicy.degrees.map(WiredRotationPolicy::rotationIndex))
    }
    @Test fun onlyPhysicalExternalSessionCanRotate() {
        val wired = ExternalDesktopSession(mode=ExternalDesktopMode.DIRECT_EXTENDED,displayId=2)
        assertEquals(2,WiredRotationPolicy.target(wired,true))
        assertEquals(2,WiredRotationPolicy.target(wired.copy(mode=ExternalDesktopMode.PRESENTATION),true))
        assertNull(WiredRotationPolicy.target(wired,false))
        assertNull(WiredRotationPolicy.target(wired.copy(displayId=0),true))
        assertNull(WiredRotationPolicy.target(wired.copy(isRemoteCastDisplay=true),true))
        assertNull(WiredRotationPolicy.target(wired.copy(isWirelessDisplay=true),true))
    }
}

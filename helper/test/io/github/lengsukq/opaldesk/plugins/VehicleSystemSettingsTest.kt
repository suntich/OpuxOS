package io.github.lengsukq.opaldesk.plugins

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleSystemSettingsTest {
    @Test fun onlyTheSystemImageOrAPlatformVerifiedSystemAppUpdateIsTrusted() {
        assertTrue(isTrustedVehicleSystemPackage(ApplicationInfo.FLAG_SYSTEM))
        assertTrue(isTrustedVehicleSystemPackage(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or ApplicationInfo.FLAG_INSTALLED))
        assertFalse(isTrustedVehicleSystemPackage(0))
        assertFalse(isTrustedVehicleSystemPackage(ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_HAS_CODE))
    }
}

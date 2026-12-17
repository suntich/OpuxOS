package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VirtualDisplayStatusBarInsetTest {
    @Test
    public void missingShellApplicationDuringSettingsLookupAllowsTaskLocalFallbackOnlyForThatFailure() {
        String prefix = "Unable to find app for caller android.app.IApplicationThread$Stub$Proxy@abcd "
                + "(pid=1234) when getting content provider ";
        assertTrue(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new SecurityException(prefix + "settings")));
        assertFalse(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new SecurityException(prefix + "other")));
        assertFalse(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new SecurityException("Permission denied when getting content provider settings")));
        assertFalse(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new IllegalArgumentException(prefix + "settings")));
    }

    @Test
    public void missingProviderApiDoesNotTreatPermissionAndInvocationFailureAsFallbackSignals() {
        assertTrue(DisplayGeometryUtil.isMissingStatusBarProviderApi(new ClassNotFoundException()));
        assertTrue(DisplayGeometryUtil.isMissingStatusBarProviderApi(new NoSuchFieldException()));
        assertTrue(DisplayGeometryUtil.isMissingStatusBarProviderApi(new NoSuchMethodException()));
        assertFalse(DisplayGeometryUtil.isMissingStatusBarProviderApi(new SecurityException("Permission denied")));
        assertFalse(DisplayGeometryUtil.isMissingStatusBarProviderApi(new IllegalAccessException()));
        assertFalse(DisplayGeometryUtil.isMissingStatusBarProviderApi(
                new java.lang.reflect.InvocationTargetException(new NoSuchMethodException())));
    }

    @Test
    public void disablesInsetAttachmentForUnknownPidAndAndroid14ShellSecurityException() {
        assertTrue(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new IllegalStateException("Unknown pid=2840 uid=2000")));
        assertTrue(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new SecurityException("Failed to find PID 22184")));
    }

    @Test
    public void keepsInsetAttachmentEnabledForUnrelatedOrNullErrors() {
        assertFalse(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(null));
        assertTrue(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new IllegalStateException("ApplicationSharedMemory not initialized")));
        assertFalse(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new SecurityException("Permission denied")));
        assertFalse(DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(
                new RuntimeException((String) null)));
    }
}

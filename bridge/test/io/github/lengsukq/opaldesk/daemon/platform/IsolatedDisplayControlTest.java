package io.github.lengsukq.opaldesk.daemon.platform;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IsolatedDisplayControlTest {
    @Test
    public void fallbackNeverGuessesBetweenDisplaysOrPicksAnotherPanel() {
        assertTrue(IsolatedDisplayControl.canUseOnlyPanel(0, new long[]{7}));
        assertTrue(IsolatedDisplayControl.canUseOnlyPanel(7, new long[]{7}));
        assertFalse(IsolatedDisplayControl.canUseOnlyPanel(7, new long[]{11}));
        assertFalse(IsolatedDisplayControl.canUseOnlyPanel(0, new long[]{11, 7}));
        assertFalse(IsolatedDisplayControl.canUseOnlyPanel(0, new long[0]));
        assertFalse(IsolatedDisplayControl.canUseOnlyPanel(0, null));
    }

    public static void standardPower(Object token, int mode) {}
    public static boolean rejectingPower(Object token, int mode) { return false; }

    @Test
    public void voidMeansRequestedButExplicitRejectionIsFailure() throws ReflectiveOperationException {
        Object panel = new Object();
        assertTrue(IsolatedDisplayControl.invokePowerMode(
                getClass().getMethod("standardPower", Object.class, int.class), panel, 0));
        assertFalse(IsolatedDisplayControl.invokePowerMode(
                getClass().getMethod("rejectingPower", Object.class, int.class), panel, 0));
    }
}

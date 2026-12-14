package eu.project_simple.adbautoenable;

import static eu.project_simple.adbautoenable.WatchdogPolicy.Action.REQUEST_ENABLE;
import static eu.project_simple.adbautoenable.WatchdogPolicy.Action.STOP;
import static eu.project_simple.adbautoenable.WatchdogPolicy.Action.WAIT;
import static eu.project_simple.adbautoenable.WatchdogPolicy.Event.SETTING_CHANGED;
import static eu.project_simple.adbautoenable.WatchdogPolicy.Event.WIFI_CHANGED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WatchdogPolicyTest {
    private final WatchdogPolicy policy = new WatchdogPolicy();

    @Test public void bootAndServiceRequireBothOptInAndPermission() {
        assertFalse(WatchdogPolicy.canRun(false, false));
        assertFalse(WatchdogPolicy.canRun(false, true));
        assertFalse(WatchdogPolicy.canRun(true, false));
        assertTrue(WatchdogPolicy.canRun(true, true));
    }

    @Test public void requestOnlyOncePerConnectionAndWaitForApproval() {
        assertEquals(WAIT, policy.evaluate(WIFI_CHANGED, false, false));
        assertEquals(REQUEST_ENABLE, policy.evaluate(WIFI_CHANGED, true, false));
        assertEquals(WAIT, policy.evaluate(WIFI_CHANGED, true, false));
        assertEquals(WAIT, policy.evaluate(SETTING_CHANGED, true, true));
        assertEquals(STOP, policy.evaluate(SETTING_CHANGED, true, false));
    }

    @Test public void alreadyOnDoesNotPromptAndUserDisableStopsWatchdog() {
        assertEquals(WAIT, policy.evaluate(WIFI_CHANGED, true, true));
        assertEquals(STOP, policy.evaluate(SETTING_CHANGED, true, false));
    }

    @Test public void aDeclinedRequestDoesNotTriggerAnotherRequest() {
        assertEquals(REQUEST_ENABLE, policy.evaluate(WIFI_CHANGED, true, false));
        assertEquals(STOP, policy.evaluate(SETTING_CHANGED, true, false));
    }

    @Test public void disconnectedSystemShutdownWaitsForReconnection() {
        assertEquals(WAIT, policy.evaluate(WIFI_CHANGED, true, true));
        assertEquals(WAIT, policy.evaluate(SETTING_CHANGED, false, false));
        assertEquals(WAIT, policy.evaluate(WIFI_CHANGED, false, false));
        assertEquals(REQUEST_ENABLE, policy.evaluate(WIFI_CHANGED, true, false));
    }
}

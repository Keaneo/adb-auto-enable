package eu.project_simple.adbautoenable;

/** State for one opted-in service lifetime. Events run serially on the main thread. */
final class WatchdogPolicy {
    enum Event { WIFI_CHANGED, SETTING_CHANGED }
    enum Action { WAIT, REQUEST_ENABLE, STOP }

    private boolean connected;

    static boolean canRun(boolean optedIn, boolean permissionGranted) {
        return optedIn && permissionGranted;
    }

    Action evaluate(Event event, boolean wifi, boolean debugging) {
        boolean justConnected = wifi && !connected;
        connected = wifi;
        if (!wifi || debugging) return Action.WAIT;
        // An off signal on a live connection includes a user disable or a declined trust prompt.
        if (event == Event.SETTING_CHANGED) return Action.STOP;
        return justConnected ? Action.REQUEST_ENABLE : Action.WAIT;
    }
}

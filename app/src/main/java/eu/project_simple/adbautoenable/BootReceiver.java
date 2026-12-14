package eu.project_simple.adbautoenable;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (!AdbConfigService.canRun(context)) {
            if (AdbConfigService.isEnabled(context)) AdbConfigService.setEnabled(context, false);
            return;
        }
        try {
            context.startForegroundService(new Intent(context, AdbConfigService.class));
        } catch (IllegalStateException | SecurityException e) {
            AdbConfigService.setEnabled(context, false);
            Log.w("ADBAutoEnable", "Android declined watchdog startup at boot", e);
        }
    }
}

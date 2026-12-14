package eu.project_simple.adbautoenable;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import java.util.HashSet;
import java.util.Set;

/** Requests wireless debugging once per Wi-Fi connection. Android handles all trust decisions. */
public class AdbConfigService extends Service {
    private static final String TAG = "ADBAutoEnable";
    private static final String PREFS = "ADBAutoEnablePrefs";
    private static final String OPT_IN = "watchdog_enabled";
    private static final String ADB_WIFI = "adb_wifi_enabled";
    private static final String CHANNEL_ID = "ADBAutoEnableChannel";
    private static final int NOTIFICATION_ID = 1;

    private static volatile boolean running;
    private static volatile ServiceStateListener stateListener;

    public interface ServiceStateListener {
        void onServiceStateChanged(boolean isRunning);
    }

    public static void setServiceStateListener(ServiceStateListener listener) {
        stateListener = listener;
    }

    public static boolean isRunning() {
        return running;
    }

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(OPT_IN, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(OPT_IN, enabled).apply();
    }

    public static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canRun(Context context) {
        return WatchdogPolicy.canRun(isEnabled(context), hasPermission(context));
    }

    private static void setRunning(boolean value) {
        running = value;
        ServiceStateListener listener = stateListener;
        if (listener != null) listener.onServiceStateChanged(value);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<Network> wifiNetworks = new HashSet<>();
    private final WatchdogPolicy policy = new WatchdogPolicy();
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback callback;
    private ContentObserver observer;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!canRun(this)) {
            disableAndStop();
            return START_NOT_STICKY;
        }
        try {
            Notification notification = createNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            if (callback == null) {
                registerHooks();
                setRunning(true);
            }
            return START_STICKY;
        } catch (RuntimeException e) {
            // Foreground promotion can be rejected even after startForegroundService succeeds.
            Log.w(TAG, "Cannot start the wireless debugging watchdog", e);
            disableAndStop();
            return START_NOT_STICKY;
        }
    }

    private void registerHooks() {
        connectivity = getSystemService(ConnectivityManager.class);
        if (connectivity == null) throw new IllegalStateException("Network service unavailable");

        ContentObserver changes = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                evaluate(WatchdogPolicy.Event.SETTING_CHANGED);
            }
        };
        getContentResolver().registerContentObserver(Settings.Global.getUriFor(ADB_WIFI), false, changes);
        observer = changes;

        // Registration also reports Wi-Fi already connected at boot. No internet access is needed.
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
        ConnectivityManager.NetworkCallback networks = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                wifiNetworks.add(network);
                evaluate(WatchdogPolicy.Event.WIFI_CHANGED);
            }

            @Override
            public void onLost(Network network) {
                wifiNetworks.remove(network);
                evaluate(WatchdogPolicy.Event.WIFI_CHANGED);
            }
        };
        connectivity.registerNetworkCallback(request, networks, handler);
        callback = networks;
    }

    private void evaluate(WatchdogPolicy.Event event) {
        if (callback == null) return;
        if (!canRun(this)) {
            disableAndStop();
            return;
        }
        try {
            boolean wifi = !wifiNetworks.isEmpty();
            if (wifi && event == WatchdogPolicy.Event.SETTING_CHANGED) {
                // Android can report ADB off on disconnect just before our onLost callback.
                wifi = wifiNetworks.stream().anyMatch(network -> {
                    NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
                    return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                });
            }
            boolean debugging = Settings.Global.getInt(getContentResolver(), ADB_WIFI, 0) == 1;
            WatchdogPolicy.Action action = policy.evaluate(event, wifi, debugging);
            if (action == WatchdogPolicy.Action.STOP) {
                disableAndStop();
            } else if (action == WatchdogPolicy.Action.REQUEST_ENABLE
                    && !Settings.Global.putInt(getContentResolver(), ADB_WIFI, 1)) {
                Log.w(TAG, "Wireless debugging request rejected");
                disableAndStop();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to access wireless debugging settings", e);
            disableAndStop();
        }
    }

    private void disableAndStop() {
        setEnabled(this, false);
        stopSelf();
    }

    private Notification createNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) throw new IllegalStateException("Notification service unavailable");
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, getString(R.string.watchdog_title),
                NotificationManager.IMPORTANCE_LOW));
        Intent intent = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.watchdog_desc))
                .setSmallIcon(android.R.drawable.ic_menu_preferences)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        if (callback != null) {
            try {
                connectivity.unregisterNetworkCallback(callback);
            } catch (IllegalArgumentException | SecurityException e) {
                Log.w(TAG, "Cannot unregister Wi-Fi callback", e);
            }
            callback = null;
        }
        if (observer != null) {
            try {
                getContentResolver().unregisterContentObserver(observer);
            } catch (SecurityException e) {
                Log.w(TAG, "Cannot unregister settings observer", e);
            }
        }
        handler.removeCallbacksAndMessages(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        setRunning(false);
        super.onDestroy();
    }
}

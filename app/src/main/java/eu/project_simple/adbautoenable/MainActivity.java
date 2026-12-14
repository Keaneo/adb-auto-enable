package eu.project_simple.adbautoenable;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.List;

public class MainActivity extends AppCompatActivity {
    private static final String ADB_WIFI = "adb_wifi_enabled";
    private static final String ANDROID_SETTINGS = "com.android.settings";

    private MaterialSwitch adbSwitch;
    private MaterialSwitch autoSwitch;
    private TextView deviceIp;
    private ProgressBar progress;
    private LinearLayout connections;
    private TextView noEndpoints;
    private View termux;
    private AdbPortDiscovery discovery;
    private boolean updating;
    private boolean observing;
    private boolean resumed;
    private String primaryCommand;

    private final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            if (resumed) refresh();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        discovery = new AdbPortDiscovery(this);
        adbSwitch = findViewById(R.id.switchAdbWifi);
        autoSwitch = findViewById(R.id.switchWatchdog);
        deviceIp = findViewById(R.id.textDeviceIp);
        progress = findViewById(R.id.progressScanning);
        connections = findViewById(R.id.layoutEndpointsContainer);
        noEndpoints = findViewById(R.id.textNoEndpoints);
        termux = findViewById(R.id.btnOpenTermux);

        TextView version = findViewById(R.id.textVersion);
        version.setText(getString(R.string.version_footer, getString(R.string.app_name),
                BuildConfig.VERSION_NAME, Build.VERSION.RELEASE, Build.VERSION.SDK_INT));
        TextView command = findViewById(R.id.textPermCommand);
        command.setText(getString(R.string.perm_grant_cmd, getPackageName()));
        command.setOnClickListener(v -> copy(command.getText().toString()));

        findViewById(R.id.btnRefresh).setOnClickListener(v -> refresh());
        findViewById(R.id.btnOpenDeveloper).setOnClickListener(v -> openSettings(true));
        findViewById(R.id.btnOpenSettings).setOnClickListener(v -> openSettings(false));
        adbSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!updating) changeWirelessDebugging(checked);
        });
        autoSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updating) return;
            if (checked) {
                updateControls();
                new AlertDialog.Builder(this)
                        .setTitle(R.string.watchdog_title)
                        .setMessage(R.string.watchdog_confirm)
                        .setPositiveButton(R.string.enable, (dialog, which) -> enableAuto())
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            } else {
                disableAuto();
                updateControls();
            }
        });
        termux.setOnClickListener(v -> {
            if (primaryCommand == null) return;
            copy(primaryCommand);
            Intent launch = getPackageManager().getLaunchIntentForPackage("com.termux");
            if (launch == null) toast(R.string.termux_unavailable);
            else try { startActivity(launch); }
            catch (RuntimeException unavailable) { toast(R.string.termux_unavailable); }
        });
    }

    /** Android owns the debugging toggle, pairing code and every confirmation. */
    private void openSettings(boolean developer) {
        Intent intent = new Intent(developer ? Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                : Settings.ACTION_SETTINGS).setPackage(ANDROID_SETTINGS);
        if (developer) {
            // Optional Android Settings scroll hint. Firmware may ignore it.
            Bundle arguments = new Bundle();
            arguments.putString(":settings:fragment_args_key", "toggle_adb_wireless");
            intent.putExtra(":settings:show_fragment_args", arguments);
        }
        try {
            if (developer && intent.resolveActivity(getPackageManager()) == null) {
                // Some builds expose the public Quick Settings preferences action instead.
                intent = new Intent(TileService.ACTION_QS_TILE_PREFERENCES).setPackage(ANDROID_SETTINGS)
                        .putExtra(Intent.EXTRA_COMPONENT_NAME, new ComponentName(ANDROID_SETTINGS,
                                ANDROID_SETTINGS + ".development.qstile.DevelopmentTiles$WirelessDebugging"));
            }
            ResolveInfo result = getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (result != null && result.activityInfo != null && result.activityInfo.exported
                    && ANDROID_SETTINGS.equals(result.activityInfo.packageName)
                    && !result.activityInfo.name.endsWith("DevelopmentSettingsDisabledActivity")) {
                startActivity(intent);
                if (!developer) toast(R.string.settings_fallback);
                return;
            }
        } catch (RuntimeException unavailable) {
            // Some Horizon OS releases restrict access to the Android settings panel.
        }
        toast(R.string.settings_unavailable);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        AdbConfigService.setServiceStateListener(running -> updateControls());
        try {
            getContentResolver().registerContentObserver(Settings.Global.getUriFor(ADB_WIFI), false, observer);
            observing = true;
        } catch (SecurityException unavailable) {
            // Manual refresh and resume still update the display.
        }
        refresh();
    }

    @Override protected void onPause() {
        resumed = false;
        AdbConfigService.setServiceStateListener(null);
        if (observing) {
            getContentResolver().unregisterContentObserver(observer);
            observing = false;
        }
        discovery.stopDiscovery();
        super.onPause();
    }

    private void changeWirelessDebugging(boolean enabled) {
        if (!enabled) disableAuto();
        try {
            if (!AdbConfigService.hasPermission(this)
                    || !Settings.Global.putInt(getContentResolver(), ADB_WIFI, enabled ? 1 : 0)) {
                toast(R.string.settings_error);
            }
        } catch (SecurityException denied) {
            toast(R.string.settings_error);
        }
        refresh();
    }

    private void enableAuto() {
        if (!AdbConfigService.hasPermission(this)) {
            toast(R.string.settings_error);
            updateControls();
            return;
        }
        AdbConfigService.setEnabled(this, true);
        try {
            startForegroundService(new Intent(this, AdbConfigService.class));
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            }
        } catch (IllegalStateException | SecurityException denied) {
            disableAuto();
            toast(R.string.watchdog_start_error);
        }
        updateControls();
    }

    private void disableAuto() {
        AdbConfigService.setEnabled(this, false);
        stopService(new Intent(this, AdbConfigService.class));
    }

    private int wirelessState() {
        try {
            return Settings.Global.getInt(getContentResolver(), ADB_WIFI, -1);
        } catch (SecurityException unavailable) {
            return -1;
        }
    }

    private void updateControls() {
        boolean allowed = AdbConfigService.hasPermission(this);
        findViewById(R.id.cardPermissionWarning).setVisibility(allowed ? View.GONE : View.VISIBLE);
        findViewById(R.id.controls).setVisibility(allowed ? View.VISIBLE : View.GONE);
        int state = wirelessState();
        boolean enabled = AdbConfigService.isEnabled(this);
        boolean running = enabled && AdbConfigService.isRunning();
        updating = true;
        adbSwitch.setChecked(state == 1);
        adbSwitch.setEnabled(allowed && state >= 0);
        autoSwitch.setChecked(enabled);
        autoSwitch.setEnabled(allowed && (state >= 0 || enabled));
        updating = false;
        badge(R.id.badgeAdbStatus, state == 1, state < 0 ? R.string.status_unknown
                : state == 1 ? R.string.status_enabled : R.string.status_disabled);
        badge(R.id.badgeWatchdogStatus, running, running ? R.string.status_running
                : enabled ? R.string.status_waiting : R.string.status_stopped);
    }

    private void badge(int id, boolean active, int text) {
        TextView badge = findViewById(id);
        badge.setText(text);
        badge.setBackgroundResource(active ? R.drawable.status_badge_green : R.drawable.status_badge_gray);
        badge.setTextColor(getColor(active ? R.color.status_green : R.color.text_secondary));
    }

    private void refresh() {
        updateControls();
        // The global toggle describes wireless TLS only. Legacy TCP can be active independently.
        discovery.startDiscovery(this::showConnections);
    }

    private void showConnections(String ip, List<AdbPortDiscovery.AdbEndpoint> endpoints, boolean scanning) {
        progress.setVisibility(scanning ? View.VISIBLE : View.GONE);
        deviceIp.setText(ip != null ? ip : getString(R.string.ip_not_connected));
        connections.removeAllViews();
        primaryCommand = endpoints.isEmpty() ? null : endpoints.get(0).getConnectCommand();
        termux.setVisibility(primaryCommand != null && getPackageManager().getLaunchIntentForPackage("com.termux") != null
                ? View.VISIBLE : View.GONE);
        noEndpoints.setVisibility(endpoints.isEmpty() ? View.VISIBLE : View.GONE);
        if (endpoints.isEmpty()) {
            noEndpoints.setText(scanning ? R.string.scanning_ports : ip == null ? R.string.connect_wifi
                    : wirelessState() == 0 ? R.string.ports_adb_disabled : R.string.no_ports_found);
        }
        for (AdbPortDiscovery.AdbEndpoint endpoint : endpoints) {
            View item = getLayoutInflater().inflate(R.layout.item_adb_endpoint, connections, false);
            ((TextView) item.findViewById(R.id.textEndpointAddress)).setText(endpoint.getDisplayAddress());
            ((TextView) item.findViewById(R.id.textEndpointType)).setText(endpoint.description);
            item.setOnClickListener(v -> copy(endpoint.getConnectCommand()));
            connections.addView(item);
        }
    }

    private void copy(String command) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("ADB", command));
            if (Build.VERSION.SDK_INT < 33) toast(R.string.copied_to_clipboard);
        }
    }

    private void toast(int text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}

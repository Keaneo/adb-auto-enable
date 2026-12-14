package eu.project_simple.adbautoenable;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w800dp-h660dp")
public class MainActivityTest {
    @Test public void initialSetupIsAvailableWithoutPrivilegedPermission() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            assertEquals(View.GONE, activity.findViewById(R.id.controls).getVisibility());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.cardPermissionWarning).getVisibility());
            assertTrue(((TextView) activity.findViewById(R.id.textPermCommand)).getText()
                    .toString().contains(app.getPackageName()));
            assertFalse(AdbConfigService.isEnabled(activity));
            activity.findViewById(R.id.btnOpenDeveloper).performClick();
            assertNull(shadowOf(app).getNextStartedService());
        }
    }

    @Test public void opensExportedAndroidDeveloperPanelWithoutChangingNetworkTrust() {
        Intent settings = registerPanel(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, true);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            activity.findViewById(R.id.btnOpenDeveloper).performClick();
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull(started);
            assertEquals(settings.getAction(), started.getAction());
            assertEquals(settings.getPackage(), started.getPackage());
            assertFalse(AdbConfigService.isEnabled(activity));
        }
    }

    @Test public void canOpenWirelessTilePreferencesWhenDeveloperPanelIsMissing() {
        registerPanel(TileService.ACTION_QS_TILE_PREFERENCES, true);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            activity.findViewById(R.id.btnOpenDeveloper).performClick();
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull(started);
            assertEquals(TileService.ACTION_QS_TILE_PREFERENCES, started.getAction());
            assertTrue(started.hasExtra(Intent.EXTRA_COMPONENT_NAME));
        }
    }

    @Test public void neverLaunchesPrivateSettingsActivity() {
        registerPanel(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, false);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            activity.findViewById(R.id.btnOpenDeveloper).performClick();
            assertNull(shadowOf(activity).getNextStartedActivity());
        }
    }

    @SuppressWarnings("deprecation") // Register a synthetic system intent without installing another package.
    private static Intent registerPanel(String action, boolean exported) {
        Application app = RuntimeEnvironment.getApplication();
        ResolveInfo result = new ResolveInfo();
        result.activityInfo = new ActivityInfo();
        result.activityInfo.packageName = "com.android.settings";
        result.activityInfo.name = "com.android.settings.DevelopmentActivity";
        result.activityInfo.exported = exported;
        Intent settings = new Intent(action).setPackage("com.android.settings");
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(settings, result);
        return settings;
    }

    @Test public void grantAloneNeverEnablesAutoStart() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            assertEquals(View.VISIBLE, activity.findViewById(R.id.controls).getVisibility());
            new BootReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
            assertNull(shadowOf(app).getNextStartedService());
            assertFalse(AdbConfigService.isEnabled(app));
        }
    }
}

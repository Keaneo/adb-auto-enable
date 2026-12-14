# Quest compatibility and permission review

Reviewed the [upstream source at 862ae8f](https://github.com/project-SIMPLE/adb-auto-enable/tree/862ae8f), manifest, resource configuration, Gradle inputs and release workflow. The findings below describe the source and local builds. The upstream release APK was not assessed. This review does not certify third-party binaries or a specific headset firmware.

## Findings and changes

| Upstream behavior | Change in this fork |
| --- | --- |
| The app could enable an accessibility service and accept a network trust prompt without user input. | Removed the service, its manifest registration and its changes to accessibility settings. Android still owns pairing and network approval. |
| The watchdog started on first launch and the boot receiver ignored the saved preference. The service was exported. | Start only after explicit opt-in and a settings grant. The service and boot receiver are private. System backup excludes the preference. |
| Changing the wireless debugging setting to off could trigger an immediate rewrite. | Ask once when Wi-Fi comes up. Stop on a disable event while connected. No repeated timer or periodic write. |
| The dashboard skipped connection discovery when the wireless setting was off. An open socket alone could be reported as ADB. | Discover secure and legacy connection services on the headset’s Wi-Fi link. Check only local listeners for an ADB response, without authentication. Exclude pairing advertisements and keep results from stopped scans out of the UI. |
| The first-run instructions assumed an existing ADB connection. | Provide buttons to request exported Android settings screens before the optional settings grant. The system can decline to open these screens. |
| Manual CI expected private signing credentials. | Manual builds test and lint a debug APK without release credentials. Release signing stays confined to version tags. The Gradle distribution checksum is pinned. |

## Compatibility

- [Meta’s manifest guide](https://developers.meta.com/vr/resources/publish-mobile-manifest/) recommends API 34 for Horizon OS. This fork compiles against API 36 and retains API 34 as its runtime target. Android’s foreground service type is declared explicitly.
- Settings shortcuts are best effort. Android exposes [Quick Settings preferences](https://developer.android.com/reference/android/service/quicksettings/TileService#ACTION_QS_TILE_PREFERENCES). [Quest Tools](https://github.com/bgaborg/quest-tools) documents the Quest-specific Developer options location and scroll hint. The app only asks for exported settings UI.
- The [Android ADB guide](https://developer.android.com/tools/adb) distinguishes pairing from connection. A missing mDNS advertisement does not prove debugging is off. Consult the current port on the headset if discovery returns no address.
- `WRITE_SECURE_SETTINGS` is a broad permission. It is optional for the settings shortcuts, pairing guidance and port discovery. It is required for changing the global wireless setting and enabling the foreground service. The fork does not grant itself this permission.

## Verification

The local JVM suite checks opt-in, permission gates, reconnects, manual disable, discovery types and ADB response parsing. Robolectric runs the dashboard on API 34 with simulated permission and settings handlers. The release build is checked with Android lint, `apksigner verify`, `zipalign -c` and `aapt2 dump badging`.

## Remaining checks on a physical Quest

1. Record the headset model and Horizon OS version. Launch the fork without a settings grant. Verify that neither accessibility nor auto-enable starts.
2. Open Developer options. Verify whether the headset exposes Wireless debugging and displays a pairing code. Approve only a trusted network.
3. Pair a PC, check that the displayed connection address works, and verify that the short-lived pairing port never appears as a connection address. Refresh after changing Wi-Fi.
4. Optionally grant the settings permission to the fork. Enable auto-enable, restart the headset and check whether Android permits the foreground service. Review any network prompt yourself.
5. Turn off wireless debugging on an active connection. Confirm the watchdog stops and remains off after a restart. Repeat with the settings permission revoked.

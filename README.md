# ADB Auto-Enable for Quest

This is an independent fork of [project-SIMPLE/adb-auto-enable](https://github.com/project-SIMPLE/adb-auto-enable). It helps you open Android’s wireless debugging settings, find this headset’s connection address and optionally request wireless debugging again after startup or Wi-Fi reconnection.

**First connection** — The app must already be installed on the headset through a deployment method you control. A PC cannot turn on a closed ADB listener remotely. The app can request Android’s Developer options panel, but some Horizon OS builds hide it or omit Wireless debugging. No settings permission is needed to try the panel or see connection addresses.

## Pair over Wi-Fi

1. Enable [Developer Mode](https://developers.meta.com/vr/documentation/native/android/mobile-device-setup/) for the headset in the Meta Horizon phone app. Connect the headset and PC to the same trusted Wi-Fi network.
2. Launch **ADB Auto-Enable · Quest** and select **Open Developer options**. If the panel does not open, try **Open Android settings** and look under **System → Developer options**.
3. If available, open **Wireless debugging** and turn it on. Make your own decision about trusting the network. Select **Pair device with pairing code** and keep the dialog visible.
4. On the PC, use **Pair over Wi-Fi** in Quest Installer, or run `adb pair IP:PAIRING_PORT` using [Android SDK Platform-Tools](https://developer.android.com/tools/adb). Enter the temporary code when prompted.
5. The PC may connect automatically. Otherwise use **Connect by IP** or `adb connect IP:CONNECTION_PORT`. Use the separate address from the main Wireless debugging screen. The headset app’s **Refresh** button checks for live connection ports on its Wi-Fi interface.
6. Verify `adb devices -l` lists the expected Quest as `device` before installing an APK.

If this firmware exposes neither setting, the fork cannot establish initial trust. Use an existing authorized ADB session or [Meta’s documented setup procedure](https://developers.meta.com/vr/documentation/native/android/ts-adb/). A bare IP often defaults to TCP port 5555, which can refuse connections even while Android’s secure wireless debugging is available on a different port.

## Optional automatic setup

Only grant the app settings access if you want automatic re-enabling. The permission is powerful. Use it only with a build you trust. After connecting to your headset, substitute its exact ADB serial for `SERIAL` and run the following command on your PC.

```sh
adb -s SERIAL shell pm grant io.github.keaneo.adbautoenable android.permission.WRITE_SECURE_SETTINGS
```

Return to the app and refresh. Turn on **Auto-enable** and confirm. The service requests debugging once when Wi-Fi connects, including after boot. Android controls network trust and PC pairing. The app never clicks through a security dialog. A foreground notification shows when the service is active if notification permission is granted.

To stop automatic requests, turn off **Auto-enable**. To also stop wireless debugging, turn off **Wireless debugging**. To remove the permission, disable auto-enable first, then use an authorized ADB connection.

```sh
adb -s SERIAL shell pm revoke io.github.keaneo.adbautoenable android.permission.WRITE_SECURE_SETTINGS
```

The fork uses the separate package ID `io.github.keaneo.adbautoenable`. It can coexist with upstream, but disable the upstream watchdog and accessibility service before testing to avoid conflicting settings changes.

## Build and verification

Use JDK 17, Android SDK Platform 36 and the checked-in Gradle wrapper. The minimum Android API is 30. The target stays at 34 for [Meta’s current Horizon OS baseline](https://developers.meta.com/vr/resources/publish-mobile-manifest/). This is a sideloaded development utility.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

On Windows use `gradlew.bat`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. For `assembleRelease`, provide the environment variables `KEYSTORE_FILE` (absolute path), `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. Keep your signing material private. Updating an installed copy requires the same signing key.

See [the review and hardware test plan](REVIEW.md) for what changed, test coverage and limitations. The upstream MIT license and original project credits are retained.

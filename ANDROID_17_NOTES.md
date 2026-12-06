# Android 17 (API 37) Modernization & Android Auto Deployment Notes

## Architecture Overview

Unlike legacy third-party Android Auto browsers that projected via `CarActivity`, `Presentation`, `VirtualDisplay`, and synthetic `MotionEvent` injection, `kododake/AABrowser` uses **Android 15+ native multi-display Activity projection** (Car-Ready Mobile Apps / parked-app projection):

- `AndroidManifest.xml` registers `MainActivity` with `android:appCategory="game"`, `distractionOptimized="true"`, `android:resizeableActivity="true"`, `CAR_LAUNCHER` / `NAVIGATION` / `APP_MAPS` categories, and `@xml/automotive_app_desc` (`<uses name="media" />`).
- Android Auto launches `MainActivity` directly onto the car head unit's secondary virtual display.
- Multi-tab browsing hosts `android.webkit.WebView` instances inside `MainActivity`'s `webViewContainer`, with Jetpack Compose overlays (menu, bookmarks, tabs, settings, QR share, FAB) rendered above it.

---

## Summary of Changes

### 1. Build Configuration & Target SDK Strategy
- **[app/build.gradle.kts](app/build.gradle.kts)**
  - Kept `compileSdk = 37` (`compileSdkMinor = 2`) so Android 17 APIs (including `Manifest.permission.ACCESS_LOCAL_NETWORK`) compile cleanly.
  - Set `targetSdk = 35` (matching `minSdk = 35`) to maximize runtime freedom on Android Auto and Android 17 devices. Targeting API 35 avoids Android 16/17 target-gated restrictions (such as mandatory `ACCESS_LOCAL_NETWORK` blocking for LAN/self-hosted pages like Home Assistant/Plex, stricter target-36+ large-screen orientation/aspect overrides, and target-gated BAL/intent enforcement) while still running natively on Android 15, 16, and 17.
  - Made release signing conditional on the release keystore existing (`RELEASE_STORE_FILE` / `../release.keystore`) so local `./gradlew assembleRelease` builds succeed cleanly without requiring private release credentials.
- **[gradle/gradle-daemon-jvm.properties](gradle/gradle-daemon-jvm.properties)**
  - Removed the JetBrains-only daemon JVM vendor pin (`toolchainVendor=JETBRAINS`) while keeping `toolchainVersion=21`, allowing any local JDK 21 installation (Zulu, Temurin, OpenJDK, JetBrains JBR) to build the project.

### 2. Manifest, Foreground Service & Permissions
- **[app/src/main/AndroidManifest.xml](app/src/main/AndroidManifest.xml)**
  - Added `android.permission.FOREGROUND_SERVICE` and `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK`.
  - Declared `CarProjectionForegroundService` with `android:exported="false"` and `android:foregroundServiceType="mediaPlayback"`.
    - *Why `mediaPlayback`?* Unlike `mediaProjection` (which requires a per-session screen-capture consent token) or `connectedDevice` (which throws `SecurityException` unless paired hardware/network-change permissions are held), `mediaPlayback` requires only normal install-time permissions and keeps active WebView sessions alive when the phone screen locks.
  - Added `android:resizeableActivity="true"` and full `android:configChanges` to `SettingsActivity` so it behaves smoothly if opened on the car display.
  - Verified all activities and services have explicit `android:exported` attributes (no dynamic `registerReceiver()` calls exist in the codebase).
- **[app/src/main/java/com/kododake/aabrowser/service/CarProjectionForegroundService.kt](app/src/main/java/com/kododake/aabrowser/service/CarProjectionForegroundService.kt)**
  - Added a low-importance, silent foreground service started from `MainActivity.onStart()` when running on a secondary/car display.
  - Uses `START_NOT_STICKY` and safely catches `ForegroundServiceStartNotAllowedException`, `SecurityException`, and `IllegalStateException` to comply with Android 14–17 background FGS restrictions.
  - Provides a persistent notification with an action to return to `MainActivity` or stop the service cleanly.
- **[app/src/main/java/com/kododake/aabrowser/permissions/PermissionManager.kt](app/src/main/java/com/kododake/aabrowser/permissions/PermissionManager.kt)**
  - Guarded `Manifest.permission.ACCESS_LOCAL_NETWORK` checks with `Build.VERSION.SDK_INT >= 37` so Android 15 and 16 devices do not treat the permission as permanently denied.

### 3. Car Display Context, WebView Isolation & Multi-Display Lifecycle
- **[app/src/main/java/com/kododake/aabrowser/util/DisplayContextHelper.kt](app/src/main/java/com/kododake/aabrowser/util/DisplayContextHelper.kt)**
  - Added display-context utilities: `resolveDisplay()`, `isCarOrSecondaryDisplay()`, `createCarDisplayContext()` (`Context.createDisplayContext(display)`), `createDisplayAnchoredConfigurationContext()`, `resolveWebViewContext()`, and `findActivity()` (unwrapping `ContextWrapper` chains).
- **[app/src/main/java/com/kododake/aabrowser/main/WebViewWarmupHelper.kt](app/src/main/java/com/kododake/aabrowser/main/WebViewWarmupHelper.kt)**
  - Replaced `context.applicationContext` (which is always bound to `Display.DEFAULT_DISPLAY`) with `DisplayContextHelper.createCarDisplayContext(context)` so async WebView startup initializes against the car display context rather than the phone display.
- **[app/src/main/java/com/kododake/aabrowser/data/prefs/DisplayPreferences.kt](app/src/main/java/com/kododake/aabrowser/data/prefs/DisplayPreferences.kt)**
  - Anchored custom display-scale configuration contexts to the active display via `createDisplayContext(display).createConfigurationContext(config)` so scaling preserves secondary display metrics.
- **[app/src/main/java/com/kododake/aabrowser/tabs/BrowserTabFactory.kt](app/src/main/java/com/kododake/aabrowser/tabs/BrowserTabFactory.kt)** & **[app/src/main/java/com/kododake/aabrowser/web/BrowserWebViewClient.kt](app/src/main/java/com/kododake/aabrowser/web/BrowserWebViewClient.kt)**
  - Constructed `WebView` instances using `DisplayContextHelper.resolveWebViewContext(context)` while unwrapping `Activity` references via `DisplayContextHelper.findActivity(...)` so SSL dialogs, client-certificate prompts, `<select>` popups, and JS bridge callbacks never fail on wrapped display contexts.
- **[app/src/main/java/com/kododake/aabrowser/MainActivity.kt](app/src/main/java/com/kododake/aabrowser/MainActivity.kt)**
  - Split multi-display pause/stop behavior: on secondary/car displays (`displayId != Display.DEFAULT_DISPLAY`), `onPause()` persists tab state without calling `webView?.onPause()` or `exitFullscreen()`, deferring pause/fullscreen exit to `onStop()`. This prevents phone screen lock or phone-side interactions from freezing the car display.
  - Added a `DisplayManager.DisplayListener` to stop `CarProjectionForegroundService` automatically when the car virtual display disconnects and refresh WebView layout/focus on display configuration changes.

### 4. Touch Input Focus & Background Activity Launch (BAL) Hardening
- **[app/src/main/java/com/kododake/aabrowser/tabs/BrowserTabFactory.kt](app/src/main/java/com/kododake/aabrowser/tabs/BrowserTabFactory.kt)**
  - Explicitly enforced `isFocusable = true` and `isFocusableInTouchMode = true` on every `WebView`, and ensured `ACTION_DOWN` touch events call `requestFocus()` when unfocused so Android 17 secondary displays do not drop synthetic or projected touch input.
- **[app/src/main/java/com/kododake/aabrowser/MainActivity.kt](app/src/main/java/com/kododake/aabrowser/MainActivity.kt)**, **[app/src/main/java/com/kododake/aabrowser/ui/BrowserUIManager.kt](app/src/main/java/com/kododake/aabrowser/ui/BrowserUIManager.kt)**, & **[app/src/main/java/com/kododake/aabrowser/ui/OverlayNavigationCoordinator.kt](app/src/main/java/com/kododake/aabrowser/ui/OverlayNavigationCoordinator.kt)**
  - Restored `WebView` window/view focus on `onWindowFocusChanged(true)`, `onResume()`, `hideStartPage()`, overlay dismissal, and fullscreen exit.
- **[app/src/main/java/com/kododake/aabrowser/ui/compose/screens/settings/SettingsScreen.kt](app/src/main/java/com/kododake/aabrowser/ui/compose/screens/settings/SettingsScreen.kt)** & **[app/src/main/java/com/kododake/aabrowser/ui/BrowserUIManager.kt](app/src/main/java/com/kododake/aabrowser/ui/BrowserUIManager.kt)**
  - Launched internal `SettingsActivity` with `ActivityOptions.setLaunchDisplayId(currentDisplayId)` so it opens on the car display rather than behind a locked phone screen.
  - Wrapped external `ACTION_VIEW` intents with `DisplayContextHelper.launchExternalIntentSafely(...)` to catch Android 17 BAL `SecurityException`s cleanly without pinning non-car apps to the restricted Android Auto virtual display.

---

## Remaining Limitations on Non-Rooted Android 17 Devices

1. **Android Auto Unknown Sources Required:**
   - Open **Settings → Android Auto** on the phone, tap **Version** 10 times to unlock Developer Mode, open **⋮ → Developer settings**, and enable **Unknown sources**.
2. **Play Store Installer Attribution (`com.android.vending`):**
   - Depending on the Android Auto host version and OEM build, Android Auto may hide sideloaded apps unless installed with Play Store installer attribution:
     ```bash
     adb install -r -i "com.android.vending" app/build/renamedApks/debug/AABrowser-3.5_debug.apk
     ```
     *(Or use an installer that sets installer package metadata, such as Obtainium with Shizuku or KingInstaller / ADB.)*
3. **Parked / Stationary Enforcement:**
   - Android Auto's host enforces vehicle gear state (`P` / parked) for Activity-projected apps (`appCategory="game"`). Driving-state lockouts are enforced by the Android Auto host process and cannot be bypassed on non-rooted devices.
4. **Widevine DRM Level:**
   - Protected video playback on virtual/projected displays is restricted to **Widevine L3** (the built-in DRM L3 enforcer in Settings remains enabled by default).
5. **External Links & File Downloads While Phone Is Locked:**
   - Android 17's Background Activity Launch (BAL) policies block third-party apps from bringing external browser/download activities to the foreground on the phone display while the phone is locked; `AABrowser` catches these rejections gracefully and shows a toast instead of crashing.
6. **Local Network Access on Android 17 (`targetSdk` note):**
   - Because `targetSdk` is set to `35`, Android 17's target-37 `ACCESS_LOCAL_NETWORK` enforcement is opted out for maximum compatibility with local routers/Home Assistant/Plex. If you later raise `targetSdk` to `37`, Android 17 will prompt for Nearby Devices / Local Network access via the existing guarded `PermissionManager` flow.

---

## Testing Locally with Android Auto Desktop Head Unit (DHU)

### 1. Build the APK
Ensure you are using **JDK 21** and have Android SDK Platform `37.2` + Build Tools `37.0.0` installed, with access to Google Maven, Maven Central, and JitPack:

```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

Outputs are copied to:
- Debug: `app/build/renamedApks/debug/AABrowser-3.5_debug.apk`
- Release: `app/build/renamedApks/release/AABrowser-3.5.apk`

### 2. Install the APK on Your Android 17 Test Device
```bash
adb install -r -i "com.android.vending" app/build/renamedApks/debug/AABrowser-3.5_debug.apk
```

### 3. Install & Configure the Desktop Head Unit (DHU)
1. Install the DHU package via Android Studio **SDK Manager → SDK Tools → Android Auto Desktop Head Unit Emulator** (or via CLI: `sdkmanager "extras;google;auto"`).
2. On the Android phone:
   - Open **Android Auto Settings → Developer settings**.
   - Enable **Unknown sources**.
   - Tap **⋮ → Start head unit server**.
3. Connect the phone over USB with USB Debugging enabled and forward the DHU port:
   ```bash
   adb forward tcp:5277 tcp:5277
   ```
4. Launch the DHU from your Android SDK directory:
   ```bash
   # macOS
   "$ANDROID_HOME/extras/google/auto/desktop-head-unit"

   # Linux
   "$ANDROID_HOME/extras/google/auto/desktop-head-unit"

   # Windows (PowerShell)
   & "$env:LOCALAPPDATA\Android\Sdk\extras\google\auto\desktop-head-unit.exe"
   ```
5. In the DHU console, verify **parked** gear state (default), open **AABrowser** from the car launcher, and test:
   - **Touch & keyboard input:** Tap address bar, scroll pages, tap links, and open HTML `<select>` dropdowns.
   - **Screen-off continuity:** Lock the phone screen while a webpage or video is active on the DHU and confirm the foreground notification ("AABrowser active on Android Auto") appears and the car display stays live.
   - **Display scaling & overlays:** Adjust Display Scale in Settings, open/dismiss Menu/Tabs/Bookmarks overlays, and confirm touch focus returns immediately to the `WebView`.
   - **Disconnect cleanup:** Quit the DHU (`exit` or close window) and verify the foreground service notification clears automatically.

# DashTube

Minimalist YouTube, Netflix & Live TV (IPTV M3U/M3U8) experience for Android Auto (Android 15–17) with a dedicated phone remote controller and built-in OTA self-updates.

[![Android](https://img.shields.io/badge/Android-15%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://www.android.com/)
[![License](https://img.shields.io/badge/License-GPLv3-blue.svg?style=for-the-badge)](LICENSE)
[<img src="https://img.shields.io/badge/Download_APK-GitHub_Releases-181717?style=for-the-badge&logo=github&logoColor=white" height="32" alt="Download APK on GitHub Releases">](https://github.com/flaviojmendes/DashTube/releases/latest)

## Features

- **Minimalist Car Screen:** Switch in 1 tap between dark OLED YouTube, Netflix (automatic Desktop Chrome identity + Widevine L3), and fullscreen Live TV.
- **Phone Remote & Live TV Hub:** Browse YouTube, Netflix, or M3U/M3U8 IPTV playlists right from your phone and tap any video, title, or channel to cast instantly to the car screen — with zero pairing and live playback controls.
- **Share from Official YouTube & Netflix Apps:** Tap **Share → Play in Car** from YouTube or Netflix to cast straight to your head unit.
- **Native Media3 ExoPlayer IPTV:** Fullscreen HLS / MPEG-TS / DASH / HTTP playback with full WebView/audio isolation so YouTube never interrupts Live TV.
- **Built-in OTA Self-Updater:** No third-party app store or updater required. DashTube checks GitHub Releases automatically and downloads + installs signed in-place updates directly inside the app.
- **Android 17 Ready:** Foreground service session continuity while the phone screen is locked, car `DisplayContext` anchoring, and secondary-display focus handling.

## Built-in OTA Updates (No Third-Party App Required)

1. Install the latest signed APK from [GitHub Releases](https://github.com/flaviojmendes/DashTube/releases/latest).
2. Whenever a newer release is published, opening **DashTube** on your phone automatically shows an **"Update available — Tap to install"** banner at the top of the screen (you can also check manually via **Menu → Check for Updates**).
3. Tap the banner: DashTube downloads the signed APK with live progress and launches Android's built-in installer to update in place (preserving your IPTV playlists, favorites, and YouTube login).
   - On the first OTA update, Android will prompt once to allow **"Install unknown apps"** for DashTube — as soon as you toggle it on and return, the update resumes automatically.

## Android Auto Setup

1. Open **Settings → Android Auto** on your phone.
2. Tap **Version** 10 times to unlock Developer Mode.
3. Open **⋮ → Developer settings** and enable **Unknown sources**.

*(If your Android Auto host requires Play Store installer attribution for initial sideloading, install the first release with `adb install -r -i "com.android.vending" DashTube-1.0.1.apk`.)*

## Publishing a New OTA Release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Commit, tag, and push:
   ```bash
   git tag v1.0.2
   git push origin main --tags
   ```
3. GitHub Actions automatically tests, builds, signs with the persistent release keystore, and publishes the new APK to GitHub Releases — which DashTube picks up automatically for OTA updates.

## License

Licensed under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE). Based on open-source GPLv3 foundations including [kododake/AABrowser](https://github.com/kododake/AABrowser).

# DashTube

Minimalist YouTube & Live TV (IPTV M3U/M3U8) experience for Android Auto (Android 15–17) with a dedicated phone remote controller.

[![Android](https://img.shields.io/badge/Android-15%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://www.android.com/)
[![License](https://img.shields.io/badge/License-GPLv3-blue.svg?style=for-the-badge)](LICENSE)
[<img src="https://img.shields.io/badge/Download_APK-GitHub_Releases-181717?style=for-the-badge&logo=github&logoColor=white" height="32" alt="Download APK on GitHub Releases">](https://github.com/flaviojmendes/DashTube/releases/latest)

## Features

- **Minimalist Car Screen:** Launches straight into dark OLED YouTube with auto-theater playback and an auto-hiding minimal floating control pill.
- **Phone Remote & Live TV Hub:** Browse YouTube or M3U/M3U8 IPTV playlists right from your phone and tap any video or channel to cast instantly to the car screen — with zero pairing and live playback controls.
- **Share from Official YouTube:** Tap **Share → Play in Car** from the official YouTube app to cast any video straight to your head unit.
- **Native Media3 ExoPlayer IPTV:** Fullscreen HLS / MPEG-TS / DASH / HTTP playback with clean audio & WebView isolation so YouTube never interrupts Live TV.
- **Android 17 Ready:** Foreground service session continuity while the phone screen is locked, car `DisplayContext` anchoring, and secondary-display focus handling.

## OTA Updates

DashTube supports two ways to receive automatic Over-The-Air updates from GitHub Releases:

### 1. Built-in In-App OTA Updater
Open **DashTube** on your phone. Whenever a new GitHub Release is published, an **"Update available — Tap to install"** banner appears automatically at the top of the screen to download and install the signed APK in place.

### 2. Automatic Background OTA via Obtainium (Recommended)
Install **[Obtainium](https://github.com/ImranR98/Obtainium)** on your phone and add this repository URL:

```text
https://github.com/flaviojmendes/DashTube
```

Or tap the 1-click Obtainium link:

[<img src="https://img.shields.io/badge/Get_OTA_Updates_on-Obtainium-6750A4?style=for-the-badge" height="36" alt="Add to Obtainium">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.dashtube.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fflaviojmendes%2FDashTube%22%2C%22author%22%3A%22flaviojmendes%22%2C%22name%22%3A%22DashTube%22%2C%22preferredApkIndex%22%3A0%7D)

> **Tip for Android Auto:** If your Android Auto host requires Play Store installer attribution, enable **Use Shizuku to pretend to be Google Play** in Obtainium (or install initially via `adb install -r -i "com.android.vending" DashTube-1.0.0.apk`).

## Android Auto Setup

1. Open **Settings → Android Auto** on your phone.
2. Tap **Version** 10 times to unlock Developer Mode.
3. Open **⋮ → Developer settings** and enable **Unknown sources**.

## Publishing a New OTA Release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Commit, tag, and push:
   ```bash
   git tag v1.0.1
   git push origin main --tags
   ```
3. GitHub Actions automatically builds, signs with the persistent release keystore, and publishes the new APK to GitHub Releases.

## License

Licensed under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE). Based on open-source GPLv3 foundations including [kododake/AABrowser](https://github.com/kododake/AABrowser).

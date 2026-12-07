# Lookout Android

Native open-source Android client for **[Hack Club Lookout](https://github.com/hackclub/lookout)**, **[Hack Club Lapse](https://lapse.hackclub.com/)**, and **[Hackatime](https://hackatime.hackclub.com/)**.

[![GitHub Release](https://img.shields.io/github/v/release/partofcosmos-site/lookout-android?style=flat-square)](https://github.com/partofcosmos-site/lookout-android/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-10%E2%80%9317-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/partofcosmos-site/lookout-android/releases)
[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub%20Sponsors-ea4aaa?style=flat-square&logo=githubsponsors)](https://github.com/sponsors/partofcosmos-site)

## About Lookout-Android
 It is an android unofficial client for lookout, hackclub timelapse monitoring software that is 100% vibecoded. Feel free to contact for further improvement feedbacks.

## Screenshots

<p align="center">
  <img src="docs/screenshots/01-record-screen.jpg" width="210" alt="Lookout Android Record Screen" />
  <img src="docs/screenshots/02-apps-picker.jpg" width="210" alt="Per-App Recording Picker" />
  <img src="docs/screenshots/03-floating-bar-studio.jpg" width="210" alt="Floating Recording Bar Studio" />
  <img src="docs/screenshots/04-settings-lapse-hackatime.jpg" width="210" alt="Lapse, Hackatime & Speed Settings" />
</p>
<p align="center">
  <img src="docs/screenshots/05-settings-about-foss.jpg" width="210" alt="About, FOSS & Auto-Updater" />
  <img src="docs/screenshots/06-quick-settings-tile.jpg" width="210" alt="Android Quick Settings Tile" />
  <img src="docs/screenshots/07-app-icon.jpg" width="210" alt="Lookout Optical Lens App Icon" />
</p>

## Install

- **GitHub Releases (Direct APK):** Download the latest signed release APK from [GitHub Releases](https://github.com/partofcosmos-site/lookout-android/releases/latest) (requires Android 10+ / API 29+).
- **Obtainium (1-Tap Auto-Updates):** [![Get it on Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-7C3AED?style=flat-square)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/partofcosmos-site/lookout-android)

## Why It Exists

- Official `hackclub/lookout` only ships for macOS, Windows, and Linux.
- Android mobile browsers do not support `MediaDevices.getDisplayMedia()`, so browser screen timelapses do not work on Android, and background camera tabs get suspended when you switch apps or lock the screen.
- Lookout Android brings native **Lookout Clips Mode (6 frames/min H.264 MP4)**, **Shizuku capture** (runs alongside Samsung/Android native screen recorders), **Camera2 timelapses**, and **Hackatime + local WakaTime loopback tracking** to Android 10-17.

## Features (v3.0.0)

- **Lookout Clips Mode (6 fpm)**: Captures 1 frame every 10s, encodes single-IDR H.264 MP4 clips (up to 18 frames / 8 MiB), negotiates `?capturedAt=...&clientInfo=...&format=mp4`, uploads to Cloudflare R2 (`video/mp4`), and confirms with Fastify-compatible payloads (`final: true` JPEG flush on pause/stop).
- **Dual Capture Modes**:
  - **Shizuku Mode (Android 14-17)**: Uses shell UID 2000 `DisplayManager.createVirtualDisplay` over AIDL so Samsung/Pixel native screen recorders and Lookout can run at the same time.
  - **Standard Mode**: Android 14-17 compliant `MediaProjection` + Foreground Service without requiring Accessibility Service permissions.
- **Session State & Clock Sync**: RTT-midpoint `ClockOffset` smoothing, 60s-capped `SessionTimerRatchet`, per-session isolated storage (`files/sessions/<sessionId>/`), and clean reset on `Start Recording`.
- **Floating Recording Bar & Quick Settings Tile**: Draggable overlay with customizable themes (`Obsidian`, `Frosted`, `Light`, `Crimson`), sizes, opacity, auto-collapse, and a native Android Quick Settings tile.
- **Hackatime & Lapse Integration**:
  - Chrome Custom Tabs sign-in with Android Keystore AES-GCM token storage.
  - **Publish to Lapse** sheet showing whether a timelapse adds to an existing Hackatime project or creates a new one (unlisted by default).
  - Offline JSONL heartbeat queue (`heartbeats.bulk`), `UsageStatsManager` app tracking, and a local `127.0.0.1:47123` WakaTime loopback proxy for **Termux**, **Acode**, and **AndroidIDE**.
- **Built-In Auto-Updater & FOSS Builds**: Checks GitHub Releases directly, with `dependenciesInfo` stripped for reproducible F-Droid, IzzyOnDroid, and Obtainium installs.

## Credits & Ecosystem

- **[Hack Club Lookout](https://github.com/hackclub/lookout)**, **[Lapse](https://github.com/hackclub/lapse)**, and **[Hackatime](https://hackatime.hackclub.com/)**
- **[Shizuku](https://github.com/RikkaApps/Shizuku)** and **[AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass)**
- **[Termux](https://github.com/termux/termux-app)**, **[Acode](https://github.com/Acode-Foundation/Acode)**, and **[AndroidIDE](https://github.com/AndroidIDEOfficial/AndroidIDE)**

## Support & Contributing

- **Issues & PRs**: See [CONTRIBUTING.md](CONTRIBUTING.md) for local setup and device-testing tips (One UI, Pixel, OxygenOS, HyperOS).
- **Security**: See [SECURITY.md](SECURITY.md) for privacy details and vulnerability reporting.
- **Sponsor**: [GitHub Sponsors](https://github.com/sponsors/partofcosmos-site)

## Build & Test

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

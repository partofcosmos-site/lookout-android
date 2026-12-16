# Lookout Android

Native open-source Android client for **[Hack Club Lookout](https://github.com/hackclub/lookout)**, **[Hack Club Lapse](https://lapse.hackclub.com/)**, and **[Hackatime](https://hackatime.hackclub.com/)**.

[![GitHub Release](https://img.shields.io/github/v/release/partofcosmos-site/lookout-android?style=flat-square)](https://github.com/partofcosmos-site/lookout-android/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-10%E2%80%9317-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/partofcosmos-site/lookout-android/releases)
[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub%20Sponsors-ea4aaa?style=flat-square&logo=githubsponsors)](https://github.com/sponsors/partofcosmos-site)

## About Lookout Android

An unofficial, 100% FOSS native Android client for Hack Club Lookout, Lapse, and Hackatime. Feedback and contributions are welcome via GitHub Issues and PRs.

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

- **GitHub Releases (Direct APK):** Download the latest signed, R8-minified release APK from [GitHub Releases](https://github.com/partofcosmos-site/lookout-android/releases/latest) (requires Android 10+ / API 29+).
- **Obtainium (1-Tap Auto-Updates):** [![Get it on Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-7C3AED?style=flat-square)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/partofcosmos-site/lookout-android)

## Why It Exists

- Official `hackclub/lookout` only ships for macOS, Windows, and Linux.
- Android mobile browsers do not support `MediaDevices.getDisplayMedia()`, so browser screen timelapses do not work on Android, and background camera tabs get suspended when you switch apps or lock the screen.
- Lookout Android brings native **Lookout Clips Mode (6 frames/min H.264 MP4)**, **Shizuku capture** (runs alongside native Android screen recorders), **Camera2 timelapses**, **on-device Media3 editing**, and **Hackatime + local WakaTime loopback tracking** to Android 10-17.

## Features (v4.4.0)

- **Unified Neutral Graphite UI & Adaptive Tablet Layout**: Consistent dark studio interface across phone and tablet screens (Navigation Rail, 2-column Record/Apps/Library/Settings views, real MP4/frame thumbnails, and zero-jank async startup).
- **Lookout Clips Mode (6 fpm)**: Captures 1 frame every 10s, encodes single-IDR H.264 MP4 clips (up to 18 frames / 8 MiB), uploads to Cloudflare R2 (`video/mp4`), and confirms with Fastify-compatible payloads (`final: true` flush on pause/stop).
- **Dual Capture Modes & Auto-Recovery**:
  - **Shizuku Mode (Android 14-17)**: Uses shell UID 2000 `DisplayManager.createVirtualDisplay` over AIDL with automatic MediaProjection-to-Shizuku failover so native screen recorders and Lookout can run concurrently.
  - **Standard Mode**: Android 10-17 compliant `MediaProjection` + Foreground Service (`START_STICKY` LMK recovery) without requiring Accessibility Service permissions.
  - **Camera2 Timelapses**: Front/rear desk and hardware timelapses with Partial WakeLock.
- **Built-In Video Editor (Jetpack Media3)**: Live TextureView scrubbing, trim, multi-cut, crop/rotate, 4-corner privacy redaction masks, and speed export.
- **Floating Recording Bar & Quick Settings Tile**: Draggable, non-focusable overlay with customizable themes (`Obsidian`, `Frosted`, `Light`, `Crimson`), sizes, opacity, auto-collapse, rotation reclamping, and a native Android Quick Settings tile.
- **Hackatime & Lapse Integration**:
  - Chrome Custom Tabs sign-in with hardware-backed Android Keystore AES-256-GCM token storage.
  - **Publish to Lapse** sheet (unlisted by default, with automatic 404 draft recovery) showing whether a timelapse adds to an existing Hackatime project or creates a new one.
  - Offline JSONL heartbeat queue (`heartbeats.bulk`), `UsageStatsManager` app tracking, and a local `127.0.0.1:47123` WakaTime loopback proxy for **Termux**, **Acode**, and **AndroidIDE**.
- **Built-In Auto-Updater & FOSS Builds**: Checks GitHub Releases directly, ships R8-minified signed APKs with `SHA256SUMS.txt`, and strips `dependenciesInfo` for reproducible F-Droid, IzzyOnDroid, and Obtainium installs.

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

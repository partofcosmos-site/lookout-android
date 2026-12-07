# Lookout Android

Native, 100% FOSS Android client for **[Hack Club Lookout](https://github.com/hackclub/lookout)**, **[Hack Club Lapse](https://lapse.hackclub.com/)**, and **[Hackatime](https://hackatime.hackclub.com/)**.

[![GitHub Release](https://img.shields.io/github/v/release/partofcosmos-site/lookout-android?style=flat-square)](https://github.com/partofcosmos-site/lookout-android/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=flat-square)](LICENSE)
[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub%20Sponsors-ea4aaa?style=flat-square&logo=githubsponsors)](https://github.com/sponsors/partofcosmos-site)

## About Lookout-Android
 It is an android unofficial client for lookout, hackclub timelapse monitoring software that is 100% vibecoded. Feel free to contact for further improvement feedbacks.
 
## Why Lookout Android Exists

- Official `hackclub/lookout` ships only for macOS, Windows, and Linux.
- Mobile browsers on Android do not support `MediaDevices.getDisplayMedia()`, making browser screen timelapses impossible on Android, and suspend background camera tabs when switching apps or locking the screen.
- **Lookout Android v3.0** brings native **Lookout Clips Mode (6 frames/min H.264 MP4)**, **Shizuku zero-interruption capture** (coexists with Samsung/Android native screen recorders), **Camera2 hardware timelapses**, and **Hackatime telemetry + local WakaTime loopback proxy** to Android 10–17.

## What's New in v3.0.0

- **Official Lookout Clips Mode (6 fpm)**: Captures 1 frame every 10s, encodes single-IDR H.264 MP4 clips (up to 18 frames / 8 MiB), negotiates `?capturedAt=...&clientInfo=...&format=mp4`, uploads to Cloudflare R2 with `Content-Type: video/mp4`, and confirms with exact Fastify-strict payloads (`final: true` JPEG flush on pause/stop).
- **Zero-Interruption Dual-Mode Capture**:
  - **Shizuku Power Mode** (Android 14–17): Uses shell UID 2000 `DisplayManager.createVirtualDisplay` via AIDL UserService so Samsung/Pixel Native Screen Recorder and Lookout can run simultaneously without killing each other.
  - **Universal Standard Mode**: Android 14–17 compliant `MediaProjection` + Foreground Service with zero Accessibility Service bloat (Play Protect clean).
- **Rock-Solid Session State & Clock Sync**: RTT-midpoint `ClockOffset` smoothing, 60s-capped `SessionTimerRatchet`, per-session isolated storage (`files/sessions/<sessionId>/`), and automatic clean reset on `Start Recording`.
- **Upgraded Hackatime & Lapse Integration**:
  - Chrome Custom Tabs zero-friction sign-in + Keystore AES-GCM token storage.
  - Clarified **Publish to Lapse** sheet showing an explicit badge for **Adding to existing Hackatime project** vs **Will create a NEW Hackatime project**.
  - Offline JSONL heartbeat queue (`heartbeats.bulk`), zero-blind-spot `UsageStatsManager` tracking, and a built-in `127.0.0.1:47123` WakaTime loopback proxy for **Termux**, **Acode**, and local Android editors.
- **Built-In Auto-Updater & FOSS Store Ready**: Checks GitHub Releases natively (`dependenciesInfo` stripped for reproducible F-Droid / IzzyOnDroid / Obtainium builds).

## Built With & Open-Source Shoutouts

Lookout Android stands on the shoulders of awesome open-source communities and mobile coding tools:

- **[Hack Club Lookout](https://github.com/hackclub/lookout)**, **[Lapse](https://github.com/hackclub/lapse)**, & **[Hackatime](https://hackatime.hackclub.com/)** — the open-source timelapse and coding-time ecosystem.
- **[Shizuku](https://github.com/RikkaApps/Shizuku)** & **[AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass)** — non-root privileged virtual display capture.
- **[Termux](https://github.com/termux/termux-app)**, **[Acode](https://github.com/Acode-Foundation/Acode)**, & **[AndroidIDE](https://github.com/AndroidIDEOfficial/AndroidIDE)** — first-class Android coding environments supported by Lookout's Hackatime tracker and loopback proxy.

## Support & Contribute

Lookout Android is free, open-source, and built in public.

- **Star & Share**: [github.com/partofcosmos-site/lookout-android](https://github.com/partofcosmos-site/lookout-android)
- **Sponsor Development**: [GitHub Sponsors](https://github.com/sponsors/partofcosmos-site) (zero platform fees for individual maintainers)
- **Contribute**: Pull requests, bug reports, and device compatibility reports (One UI, Pixel, OxygenOS, HyperOS) are always welcome!

## Build & Test

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

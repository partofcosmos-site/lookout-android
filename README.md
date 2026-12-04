# Lookout Android

Native, 100% FOSS Android client for **[Hack Club Lookout](https://github.com/hackclub/lookout)** and **[Hack Club Lapse](https://lapse.hackclub.com/)**.

## Why Lookout Android Exists

- Official `hackclub/lookout` ships only for macOS, Windows, and Linux.
- Mobile browsers (Chrome, Firefox, Opera on Android) do not support `MediaDevices.getDisplayMedia()`, making browser screen timelapses impossible on Android, and suspend background camera tabs when switching apps or locking the screen.
- **Lookout Android** brings native Android 10–17 `MediaProjection` screen recording and battery-friendly on-demand `Camera2` hardware/desk timelapses directly to Hack Club's official Lookout Credit-Mode R2 upload protocol.

## Features

- **Screen Timelapse Mode (`MediaProjection` + Foreground Service)**: Android 14–17 compliant (`MediaProjection.Callback`, `foregroundServiceType="mediaProjection|camera"`), live notification Pause / Resume / Stop controls.
- **Camera Timelapse Mode (`Camera2` + Partial WakeLock)**: Opens the rear or front lens on-demand per capture and closes it immediately after JPEG capture so multi-hour electronics/CAD builds survive screen-off with minimal heat and battery drain.
- **Official Lookout Credit-Mode Protocol**: Serial `GET /upload-url?capturedAt=...` -> `PUT` presigned Cloudflare R2 -> `POST /screenshots` pipeline with exponential backoff, terminal `409` handling, `final: true` flush before pause/stop, `nextExpectedAt` pacing, and 60s-capped `SessionTimerRatchet`.
- **Deep Links & Compilation Polling**: Handles `https://lookout.hackclub.com/session?token=...` and `lookout://` links (including `onNewIntent`), polls `/status` after stop, and surfaces `videoUrl` + `redirectUrl`.
- **Built-In Auto-Updater & FOSS Store Ready**: Checks GitHub Releases natively (zero proprietary Google Play blobs) and includes `fastlane/metadata/android/en-US/` for **Droid-ify / IzzyOnDroid / Obtainium / F-Droid**.

## Auto-Updates & Distribution

1. **In-App Auto-Updater**: Checks `partofcosmos-site/lookout-android` GitHub Releases automatically on launch and via the **Updates** button.
2. **Obtainium**: Add `https://github.com/partofcosmos-site/lookout-android` for automatic background updates.
3. **Droid-ify / IzzyOnDroid**: Built with zero proprietary dependencies and full Fastlane metadata (`fastlane/metadata/android/en-US/`).

## Build & Test

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

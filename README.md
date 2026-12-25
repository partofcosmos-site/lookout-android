# Lookout Android

Unofficial open-source Android client for [Hack Club Lookout](https://github.com/hackclub/lookout), [Hack Club Lapse](https://lapse.hackclub.com/), and [Hackatime](https://hackatime.hackclub.com/).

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
- **Direct APK**: Grab the latest signed release from [GitHub Releases](https://github.com/partofcosmos-site/lookout-android/releases/latest) (Android 10+ / API 29+).
- **Obtainium**: [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/partofcosmos-site/lookout-android) for auto-updates.

## Why I built it
The official `hackclub/lookout` client only runs on desktop OSes. Mobile browsers on Android don't support `MediaDevices.getDisplayMedia()`, and background camera tabs get killed as soon as you switch apps or lock the screen.

This app brings Lookout Clips Mode (6 frames/min H.264 MP4), Shizuku screen capture (works alongside built-in screen recorders), Camera2 timelapses, on-device Media3 trimming, and Hackatime / local WakaTime loopback tracking to Android 10-17.

## Features (v4.4.0)
- **Phone and tablet layouts**: Navigation rail and two-column views on tablets, with real MP4 frame thumbnails.
- **Lookout Clips Mode (6 fpm)**: Grabs 1 frame every 10s, encodes H.264 MP4 clips (up to 18 frames / 8 MiB), uploads to Cloudflare R2 (`video/mp4`), and flushes cleanly on pause/stop.
- **Dual capture modes**: Shizuku (UID 2000) capture on Android 14-17 plus standard `MediaProjection` fallback.
- **Hackatime + Lapse**: Tracks coding/project time and exports timelapses directly from the device.

## License
MIT ([LICENSE](LICENSE))

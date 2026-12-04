# Lookout Android

Native Android timelapse & proof-of-work client for [Hack Club Lookout](https://github.com/hackclub/lookout) (`lookout.hackclub.com`).

## Features
- **Official Lookout Credit-Mode Protocol**: Full serial capture pipeline (`GET /api/sessions/:token/upload-url?capturedAt=...` -> `PUT` presigned Cloudflare R2 JPEG -> `POST /api/sessions/:token/screenshots`), server-authoritative `nextExpectedAt` scheduling, 3x exponential backoff, terminal `409` handling, and `final: true` flush before pause/stop.
- **Server-Ratcheted Timer**: Monotonic `trackedSeconds` ratchet with a 60-second local interpolation cap matching Lookout's official `useSessionTimer` specification.
- **Native Android Capture**:
  - **Screen Mode**: Android `MediaProjection` + `VirtualDisplay` + `ImageReader` foreground service (max 1920x1080 JPEG @ 85%).
  - **Camera Mode**: CameraX / Camera2 periodic JPEG capture for hardware/desk timelapses.
- **Deep Link & Token Intake**: Accepts `https://lookout.hackclub.com/session?token=...` links or raw session tokens directly.
- **Material 3 Jetpack Compose UI**: Clean dark/light Material 3 interface with live status, capture count, latest thumbnail preview, and Pause / Resume / Stop & Compile controls.

## Build & Test
```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

# Contributing to Lookout Android

Pull requests, bug reports, and device compatibility feedback are welcome.

## Local Setup

1. Clone the repository and open it in Android Studio (JDK 17, Android SDK 36).
2. Run unit tests and build a release APK:

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

## Guidelines

- Keep recording and upload paths self-contained and respectful of Android 14-17 Foreground Service and `MediaProjection` rules.
- Never commit API keys, device tokens, or signing keystores.
- Include your Android version, device model, and capture mode (Standard vs. Shizuku) when reporting bugs.

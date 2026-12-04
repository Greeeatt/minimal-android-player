# Minimal Android Player

A lightweight external video and audio player for Android phones and Android TV, built with Kotlin and AndroidX Media3 (ExoPlayer).

## Features

- Handles `ACTION_VIEW` intents for HTTP, HTTPS, content, file and RTSP URIs.
- Registers MIME filters for `video/*` and `audio/*`, plus common stream and container suffixes.
- HLS, DASH and progressive playback through Media3.
- Minimal, auto-hiding controls: rewind 10 seconds, play/pause, forward 10 seconds and exit.
- Android TV remote support, including direct DPAD seeking and media play/pause.
- Resume positions stored locally (up to 200 recent streams).
- MX Player-compatible result intent with `position`, `duration` and `end_by`.
- For HTTP(S), forwards incoming `headers`, `User-Agent`, `Referer` and `Cookie` intent extras.
- Immersive playback, screen-on behavior, automatic audio-focus handling and noisy-route pause.

## Build

Requirements: JDK 17 and Android SDK platform 36.

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

Release shrinking is enabled. A release APK built locally without a signing configuration is unsigned; sign it with your own private release keystore before distribution. Never commit signing keys or passwords.

## Integration

Launch the activity with `Intent.ACTION_VIEW` and a stream URI. You may set a video/audio MIME type and pass optional extras:

- `position` or `extra_position`: starting position in milliseconds (Int or Long).
- `headers`: string array/list of `Name: value` lines.
- `User-Agent`, `Referer`, `Cookie`: individual HTTP request headers.

On exit or playback completion, the activity returns `RESULT_OK` with action `com.mxtech.intent.result.VIEW` and extras `position` (Int, ms), `duration` (Int, ms), and `end_by` (`user` or `playback_completion`).

## Notes

- Supported codecs and containers depend on the Android device's platform decoders. AVI support is device/codec dependent.
- RTSP servers and transports vary. HTTP request headers are intended for HTTP(S) sources and are not applied to RTSP.
- The app is an external playback target and intentionally has no standalone launcher UI.
- The repository does not include a release signing key.

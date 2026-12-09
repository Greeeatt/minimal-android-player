# Minimal Android Player

A lightweight external audio/video player for Android phones and Android TV. The app has no library or in-app home screen: it only opens media delivered through Intent.ACTION_VIEW.

## Features

- URI schemes: http, https, content, file, and rtsp.
- MIME types: video/* and audio/*; intent filters recognize .m3u8, .mpd, .mp4, .mkv, .avi, and .ts. AVI is accepted as an external URI, but its container is not natively extracted by stock Media3.
- HLS, DASH, RTSP, and progressive playback through AndroidX Media3.
- Immersive full-screen video with FIT scaling and screen-on behavior.
- Five visible control elements only: exit, rewind 10s, play/pause, forward 10s, and a compact timeline/timecode panel.
- Touch and Android TV D-Pad controls. Hidden controls support blind 10-second left/right seeking and media play/pause; the visible timeline supports fine 500ms D-Pad seeking.
- Local resume positions with LRU pruning to 200 recent media URIs. Temporary authorization query parameters are omitted from the preferred storage key, with the full URI retained as a fallback lookup.
- MX Player-compatible result intent: com.mxtech.intent.result.VIEW, with integer position and duration values in milliseconds and end_by.
- HTTP headers accept alternating headers string arrays/lists (name, value, name, value), Name: value lines, maps, and individual User-Agent, Referer, and Cookie extras.

## Build

Requirements: JDK 17 and Android SDK platform 36.

    ./gradlew assembleDebug
    ./gradlew assembleRelease

Debug APK: app/build/outputs/apk/debug/app-debug.apk.

Release minification and resource shrinking are enabled. The release variant built by CI is unsigned; sign it with your own private keystore before production distribution. Never commit signing keys or passwords.

The checked-in Gradle Wrapper uses Gradle 8.14.8 and includes its binary wrapper JAR. The Android Gradle Plugin and Kotlin plugin versions are pinned in the root build script.

## Integrator contract

Start PlayerActivity with Intent.ACTION_VIEW and a media URI. Optionally add a video/* or audio/* MIME type, a position or extra_position extra (Int/Long, milliseconds), and HTTP request headers.

On manual exit, activity pause, or playback completion, the activity sets RESULT_OK with action com.mxtech.intent.result.VIEW and these extras:

- position: current position in milliseconds, as an Int.
- duration: total duration in milliseconds, as an Int (zero when unknown).
- end_by: user or playback_completion.

Opening the launcher icon without a URI immediately finishes without inflating the player UI.

## Notes

- MP4, Matroska/WebM and MPEG-TS playback depends on compatible sample codecs on the device. Stock Media3 does not include an AVI extractor; AVI playback requires a separate decoder/extension or server-side remuxing.
- HTTP request headers apply to HTTP(S) sources; RTSP uses its own transport.
- Predictive Back is handled on Android 13 and newer; older versions use the legacy Back callback.
- The repository does not include a release signing key.
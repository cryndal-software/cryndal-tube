<div align="center">

# Cryndal Tube

**Fast 4K Video & 320 kbps Audio Downloader + Immersive Cryndal Player for Android**

[![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B%20(API%2021)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20%2B%20M3-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0--or--later-E11D48?style=for-the-badge)](LICENSE)
[![Build APK](https://img.shields.io/github/actions/workflow/status/cryndal-software/cryndal-tube/build.yml?style=for-the-badge&label=CI%20Build)](.github/workflows/build.yml)

[Website](https://cryndal.xyz) · [Latest Releases](https://github.com/cryndal-software/cryndal-tube/releases/latest) · [Report Issue](https://github.com/cryndal-software/cryndal-tube/issues)

</div>

---

**Cryndal Tube** by **Cryndal Software** is a modern, lightweight Android video & audio downloader and built-in media player engineered with **Kotlin**, **Jetpack Compose**, **Material Design 3**, **Media3 ExoPlayer**, and **NewPipeExtractor**. Browse trending feeds, search YouTube, share links directly from social apps, download up to 4K UHD video or 320 kbps audio with multi-threaded acceleration, and play local or streamed media inside **Cryndal Player**.

---

## Highlights

| Category | Capabilities |
| :--- | :--- |
| **Multi-Platform Extraction** | YouTube (up to **4K 2160p** & **320 kbps** audio), Facebook Reels & Watch (`/share/r/`, `/share/v/`), Instagram Reels & Posts, TikTok, X / Twitter, and direct web video links |
| **Share-Over-App Popup** | Share any video from YouTube, Facebook, Instagram, or browsers to **Cryndal Tube** for an instant floating **Video / Audio** download sheet without leaving the current app |
| **Home Feed & YouTube Search** | YouTube-style **Recommended Videos** home feed (`Trending`, `Music`, `Gaming`, `Tech`, `Movies`, `News`) plus instant search with **Play** and **Download** actions |
| **Multi-Thread Engine** | Configurable **1x–8x** parallel byte-range downloader over pooled OkHttp HTTP/1.1, on-device **MediaMuxer** track merging, and weighted progress reporting |
| **Background Reliability** | Persistent foreground service (`DownloadService`) with live notification progress bars that keep running even when the app is minimized or closed |
| **Smart File Organization** | Automatically saves videos to `Downloads/Cryndal Tube/` and audio tracks to `Downloads/Cryndal Tube/Audio/` (or matching subfolders inside a custom SAF directory) |
| **Cryndal Player & Audio Studio** | Immersive fullscreen video player + dedicated Audio Studio with gesture controls, audio track switcher, subtitles, PiP, A–B loop, and file-manager launch support |
| **High-Refresh & Lightweight** | Unlocks **90Hz / 120Hz / 144Hz** display refresh rates, pooled Coil image caching, **System / Dark / Light** themes, and R8 shrinking for a compact APK |

---

## Built-In Cryndal Player

Opening any video inside the app—or tapping a video/audio file from your Android File Manager via the **Cryndal Player** launcher entry—opens a full-featured Media3 ExoPlayer experience:

- **Default Immersive Mode:** Launches edge-to-edge in immersive fullscreen automatically (with display-cutout support) so you don't need to press Fullscreen every time.
- **Cinema Gestures:** Double-tap left/right for cumulative `-10s` / `+10s` seeking, swipe horizontally to scrub timeline, and drag vertically on left/right sides for **Brightness** & **Volume** HUD controls.
- **Audio Track Selection:** Switch embedded multi-language audio tracks, mute audio, load an **external audio file**, or switch cleanly to **Cryndal Audio Studio**.
- **Subtitles & Captions:** Toggle embedded caption tracks or import external `.srt` / `.vtt` subtitle files.
- **Streaming Quality Switcher:** Change YouTube playback resolution on the fly (`4K`, `1080p`, `720p`, etc.) while keeping your playback position.
- **Pro Playback Tools:** Playback speed (`0.25x` – `3.0x`), aspect ratio (`Fit`, `Zoom`, `Stretch`, `Fit Width`, `Fit Height`), **A–B Repeat Loop**, Loop 1 / Loop All, Sleep Timer (`10m` – `60m`), Auto / Landscape / Portrait rotation lock, **Picture-in-Picture (PiP)**, Queue sheet, and Screen Lock.

---

## Settings & Auto-Updates

- **Theme Modes:** `System Default` (default), `Dark Studio`, and `Light Clean`.
- **Download Engine:** Toggle multi-threading (`1x` – `8x` threads) and choose preferred audio bitrate (`128` / `192` / `320 kbps`).
- **Custom Storage Folder:** Keep the organized `Downloads/Cryndal Tube` structure or pick any custom folder via Android's Storage Access Framework (SAF).
- **Automatic Update Check:** Checks GitHub Releases silently on startup and displays an in-app update dialog when a newer version is available, alongside manual checking in Settings.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material Design 3 (`androidx.compose.material3`), Adaptive Navigation (`NavigationBar` / `NavigationRail`)
- **Media & Streaming:** AndroidX Media3 (`media3-exoplayer`, `media3-ui`) with custom `CryndalHttpDataSource` & `MergingMediaSource`
- **Extraction & Networking:** `NewPipeExtractor v0.26.5`, `OkHttp 4.12`, `Jsoup 1.19.1`, `Coil 2.7`
- **Minimum SDK:** Android 5.0 (API 21) · **Compile/Target SDK:** 36

---

## Building from Source

Requires **JDK 17+ / 21**, **Android SDK 36**, and **Gradle 9.9.3** (or the Gradle wrapper):

```sh
./gradlew :app:assembleDebug
```

For a minified release build:

```sh
./gradlew :app:assembleRelease
```

APK output paths:
- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release-unsigned.apk`

CI builds run automatically via [GitHub Actions](.github/workflows/build.yml) and upload the `cryndal-tube-debug-apk` artifact on every push to `main`.

---

## Intent Integration (For External Apps)

Other Android apps can trigger Cryndal Tube's floating download popup directly:

```kotlin
val intent = Intent("com.skyble.tube.DOWNLOAD").apply {
    putExtra("url", "https://www.youtube.com/watch?v=...")
    setPackage(packageName)
}
startActivity(intent)
```

Supported incoming intents:
- `ACTION_SEND` (`text/plain`) — Share-sheet popup from YouTube, Facebook, Instagram, TikTok, X, and browsers
- `ACTION_VIEW` (`youtube.com`, `youtu.be`, `m.youtube.com`, `music.youtube.com`, `vnd.youtube`) — Open and resolve links directly
- `ACTION_VIEW` (`video/*`, `audio/*` via `content://` or `file://`) — Registered as **Cryndal Player** in Android file managers
- `com.skyble.tube.DOWNLOAD` & `com.skyble.tube.plugin.DOWNLOAD` — Direct download intent API

---

## Credits & License

Developed by **[Cryndal Software](https://cryndal.xyz)** · Repository: [cryndal-software/cryndal-tube](https://github.com/cryndal-software/cryndal-tube).

Licensed under **GPL-3.0-or-later**. Uses [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (`GPL-3.0-or-later`), [OkHttp](https://square.github.io/okhttp/) (`Apache-2.0`), [AndroidX Media3](https://developer.android.com/media/media3) (`Apache-2.0`), [Coil](https://coil-kt.github.io/coil/) (`Apache-2.0`), and [Jsoup](https://jsoup.org/) (`MIT`). See [LICENSE](LICENSE) and [NOTICE](NOTICE) for full legal notices.

## Brand & Trademarks

Cryndal Tube is a Cryndal Software project. Cryndal Software trademarks, logos, icons and brand assets are not covered by the GPL-3.0-or-later source code license. See [`TRADEMARK.md`](TRADEMARK.md) and the [Cryndal brand repository](https://github.com/cryndal-software/brand) for the brand guidelines and trademark policy.

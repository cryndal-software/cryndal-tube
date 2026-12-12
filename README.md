# Skyble Tube (Cryndal Tube)

Skyble Tube is a standalone Android YouTube video downloader built with Kotlin, Jetpack Compose, Material 3, and Gradle (Kotlin DSL). Videos are saved directly to the device's public `Downloads` folder.

Published by Skyble Software. Website: https://skyble.pages.dev. Contact: skyblesoftware@gmail.com. Organization: https://github.com/skyble-software.

## Features

- Standalone launcher app with adaptive launcher icon (`#0B1020` background)
- Three-tab Jetpack Compose UI: **Download**, **Running**, and **Done** with live progress indicators
- Paste a YouTube link from the clipboard, share from another app (`ACTION_SEND`), open YouTube URLs (`ACTION_VIEW`), or receive `com.skyble.tube.DOWNLOAD` / `com.skyble.tube.plugin.DOWNLOAD` intents
- Stream resolution via bundled NewPipeExtractor 0.24.6 with InnerTube, Piped, and Invidious fallbacks
- Two download paths:
  - `DownloadManager` for single progressive MP4 streams
  - Chunked 4 MB byte-range downloader (`MuxerEngine`) with automatic link refresh and `MediaMuxer` video+audio track joining into a single MP4
- Saves finished videos to the public `Downloads` folder (`MediaStore.Downloads` on Android 10+, public external Downloads on older versions)
- About dialog with website, email, and GitHub links, plus manual GitHub release update check

## Build

Requires JDK 17+ / 21, Android SDK 36, and Gradle 9.3.1:

```sh
./gradlew :app:assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## How Other Apps Call It

```kotlin
val intent = Intent("com.skyble.tube.DOWNLOAD").apply {
    putExtra("url", "https://www.youtube.com/watch?v=...")
    setPackage(packageName)
}
startActivity(intent)
```

Also handles `ACTION_SEND` (`text/plain`), `ACTION_VIEW` for `youtube.com` / `youtu.be` / `vnd.youtube` links, and the legacy `com.skyble.tube.plugin.DOWNLOAD` action.

## License

Licensed GPL-3.0-or-later, bundling NewPipeExtractor 0.24.6 (GPL-3.0-or-later), jsoup (MIT), Rhino (MPL-2.0), JSR-305 (Apache-2.0), and nanojson (Apache-2.0, TeamNewPipe fork). See `LICENSE` and `NOTICE`.

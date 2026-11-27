<p align="center"><img src="docs/public/icon.png" width="96" alt="mi. Edits icon: a magenta clapperboard with a dot" /></p>

<h1 align="center">mi. Edits</h1>

<p align="center">
  <strong>A minimal, gesture-driven Android video and audio editor built around a single control: the Pill.</strong>
</p>

<p align="center">
  <a href="https://github.com/mi-app-hub/mi-edits/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/mi-app-hub/mi-edits?sort=semver"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Material 3 Expressive" src="https://img.shields.io/badge/Material%203-Expressive-E83E8C">
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-green.svg"></a>
</p>

<p align="center">
  <img src="docs/public/images/homepage.jpg" width="240" alt="Your projects, with a project's menu open" />
</p>

**mi. Edits** is a simple, private editor for video and sound, built around one idea: everything you need is in a single Pill at the bottom of the screen. Cut and trim clips on a timeline that moves under your thumb, add music and voiceovers on their own lanes, join clips with transitions, tidy up a recording, and export at the quality you want. Your originals are never changed, and nothing leaves your phone.

**[Website](https://mi-app-hub.github.io/mi-edits)** · **[User Guide](https://mi-app-hub.github.io/mi-edits/user)** · **[Download](https://github.com/mi-app-hub/mi-edits/releases/latest)**

## Highlights
- **One Pill for everything**: Split, Add, Play, Export and Settings, turning into each clip's tools when you select it. Swipe it right to undo, left to redo, up to go back.
- **A timeline for thumbs**: a fixed playhead with the edit sliding under it, pinch to zoom, trim handles, hold to reorder, flick to delete, and a live preview as you scrub.
- **Video**: speed, colour, volume and fades per clip; fade, dissolve and fade-to-black or white transitions; 9:16, 1:1, 4:5, 16:9 or the clip's own shape.
- **Sound**: music, a video's sound, detached clip audio and voiceovers recorded in the app, each on their own lanes.
- **Audio editor**: a big waveform to select, delete, keep or split a region, with fades, volume, speed, pitch and even loudness.
- **Export** with your phone's hardware encoder, in the background: Small, Standard or Best (up to 4K 60); MP4, MOV, WebM, MKV, GIF, MP3, M4A, WAV, FLAC, Opus and OGG.
- **Open with or share** a video or sound from any app to start a project.
- **Material 3 Expressive**: colours from your wallpaper, pure black dark mode, haptics and smooth motion.
- **No accounts, no tracking.** Everything stays on your device.

See everything mi. Edits does in the **[User Guide](https://mi-app-hub.github.io/mi-edits/user)**.

## Install
Download the APK from the **[latest release](https://github.com/mi-app-hub/mi-edits/releases/latest)** and open it on your phone (Android 8.0 or newer, 64-bit). mi. Edits checks for updates itself and shows what's new after each one.

## Build from source
Requires Android Studio, or JDK 17+ with the Android SDK and NDK. FFmpeg isn't in the repository: `ffmpeg/build.sh` builds it once (LGPL only, arm64).

```bash
git clone https://github.com/mi-app-hub/mi-edits.git
cd mi-edits
ffmpeg/build.sh                # build FFmpeg into app/src/main/jniLibs
./gradlew installDebug         # build and install on a connected device
./gradlew testDebugUnitTest    # run the unit tests
```

How the code is organized is in the **[Developer Guide](https://mi-app-hub.github.io/mi-edits/developer)** and [CLAUDE.md](CLAUDE.md). The website lives in [`docs/`](docs) (Next.js); its colours are generated from the app's default accent by `docs/scripts/theme.mjs`.

## More mi. Apps
- [mi. Browser](https://github.com/mi-app-hub/mi-browser): A simple, private browser built around one Pill
- [mi. Notes](https://github.com/mi-app-hub/mi-notes): Notes in folders on one calm page
- [mi. Budget](https://github.com/mi-app-hub/mi-budget): Your purchases, budgets and subscriptions, private on your phone

## License
[MIT](LICENSE). The bundled FFmpeg (LGPL 2.1) and LAME (LGPL), the font and the icons keep their own licenses. mi. Edits collects no personal data: see the [Privacy Policy](https://mi-app-hub.github.io/mi-edits/privacy).

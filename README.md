<p align="center"><img src="docs/public/icon.png" width="96" alt="mi. Edits icon: a magenta clapperboard with a dot" /></p>

<h1 align="center">mi. Edits</h1>

<p align="center">
  <strong>A minimal, gesture-driven Android video, audio and photo editor built around a single control: the Pill.</strong>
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

**mi. Edits** is a simple, private editor for video, sound and photos, built around one idea: everything you need is in a single Pill at the bottom of the screen. Cut and trim clips on a timeline that moves under your thumb, add music, voiceovers, text, stickers and pictures-in-picture, give photos and video the same looks, give every sound the same effects, convert files, and export at the quality you want. Your originals are never changed, and nothing leaves your phone.

**[Website](https://mi-app-hub.github.io/mi-edits)** · **[User Guide](https://mi-app-hub.github.io/mi-edits/user)** · **[Download](https://github.com/mi-app-hub/mi-edits/releases/latest)**

## Highlights
- **One Pill for everything**: Add, Record, Text and Settings, turning into each clip's tools, Split first, when you select it. Swipe it right to undo, left to redo, up to go back.
- **A timeline for thumbs**: a fixed playhead with the edit sliding under it, pinch to zoom, trim handles, hold to reorder, flick to delete, and a live preview as you scrub.
- **Video**: speed, looks, volume (to 200%) and fades per clip; transitions; freeze frame and reverse; a black, blurred or coloured background; 9:16, 1:1, 4:5, 16:9 or the clip's own shape.
- **Over the video**: text, emoji stickers, photo and video pictures-in-picture (green screen, masks, opacity) and captions from .srt files, on their own lane; drag, pinch and turn them on the preview, and animate them in and out.
- **Photo editor**: built-in and your own looks (and .cube files), light, colour, curves, mixer, grading and detail, crop and straighten, and spot edits (linear, radial, brush, or Select Subject: tap a person, pet or thing and it's selected) with their own light, colour, blur and sharpening. Erase: brush over or round something and it's found and filled in from what's around it. Isolate: keep just the subject, the rest see-through. Fill Border: widen a photo and fill the new edges. Enhance: less noise and blur on any photo (a 4K photo stays 4K, just cleaner), and a small one made up to four times the size. All on your phone, with small models (5 to 16 MB) downloaded the first time you use each. The same looks work on video.
- **Sound**: music, a video's sound, detached clip audio and voiceovers on their own lanes, music that dips under speech, and one set of effects everywhere: EQ, pitch, robot, wobble, muffle, boost, compressor, noise reduction, room and presets.
- **Audio editor**: a big waveform with a level meter and transport to select, delete, keep or split a region; a video's sound opens in it too.
- **Projects in folders**: sort your edits into folders from the chips at the top, and move any project with Move to Folder.
- **Gallery and Converter**: browse your phone's photos and videos full screen, edit one or start a video with it in a tap, and delete it to your phone's trash; convert video, sound, pictures, documents and data between formats, on your phone.
- **Export** in the background, all on your phone: Small, Standard or Best (up to 4K 60); MP4, MOV, WebM, MKV, GIF, MP3, M4A, WAV, FLAC, Opus and OGG; a video's sound alone; a single frame as a photo.
- **Open with or share** a video, sound or photo from any app to start a project.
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
- [mi. Sports](https://github.com/mi-app-hub/mi-sports): Live scores for the teams, players and leagues you follow
- [mi. Weather](https://github.com/mi-app-hub/mi-weather): Every detail of the weather where you are, all inside the app

## Thanks
Ideas for the video tools come from [LibreCuts](https://github.com/tharunbirla/LibreCuts) and for the photo tools from [LightCraft](https://github.com/bearcraft-studios/lightcraft-android); the converter's idea (formats as a graph, steps as its edges) from [convert](https://github.com/p2r3/convert). mi. Edits' code is its own.

## License
[MIT](LICENSE). The bundled FFmpeg (LGPL 2.1), LAME (LGPL) and libvpx (BSD 3-Clause), the font and the icons keep their own licenses. mi. Edits collects no personal data: see the [Privacy Policy](https://mi-app-hub.github.io/mi-edits/privacy).

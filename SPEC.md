# mi. Edits: v1 spec

The decisions from the kickoff interview (2026-11-25). **Where this spec and the mi. brand standard (the `mi-brand`
skill) differ, the standard wins** (the user, 2026-11-26): bring this file in line when that happens. Other decisions
change only by asking.

## What it is
An Android video and audio editor in the mi. family. v1 covers video and audio editing. Photo editing and file
conversions come later (FFmpeg is already in, so conversions are mostly a UI on top).

- Android only, Kotlin + Jetpack Compose + Material 3 Expressive, minSdk 26, 64-bit only (arm64-v8a).
- MIT licence. Repo `mi-edits` (local git now; pushed to `github.com/mi-app-hub/mi-edits` when the user says).
  The updater, docs site and store listing come near release.

## Brand
- App colour / default accent: **magenta `#E83E8C`** (added to the accent swatches; seed style Vibrant).
- Icon: a **clapperboard**; mi.'s dot is **"action"**, the moment it starts. Art from the interview's `icons.py`:
  body `rect 12,42 72×44 rx10`, the clapper bar rotated −14° with three cut stripes, and the dot at (78,78) with its halo.
- Launcher label "mi. Edits"; debug build "mi. Edits dev". APK `mi-edits-<version>-release.apk`.

## Engine
- **FFmpeg from v1**, built **LGPL-only** (no x264/x265, so the app stays MIT). Video is encoded with the phone's
  hardware encoder (MediaCodec through FFmpeg). ffmpeg-kit is retired, so we build our own arm64 FFmpeg or use a
  maintained fork.
- The live preview while editing uses Media3 (ExoPlayer and GL effects); FFmpeg handles export and audio processing.
- Expected APK size: roughly 15–30 MB (FFmpeg pushes it past the usual mi. 5 MB, which is accepted).

## Projects
- Reopenable, non-destructive projects. Original files are never changed.
- Media is **referenced**, not copied. If an original goes missing, the clip shows as missing and offers Relink. A
  setting can copy media into the app instead.
- Deleted projects go to **Recently Deleted** (the family's name for it): a setting of 1 week, **30 days (default)** or 90 days (the standard's three). Deleting a project
  never deletes the media.

## Home (start screen)
- Recent projects as a **thumbnail grid** (a video frame, or a waveform for audio; name and duration). A setting
  switches to the list.
- The main bar (standard mi. layout):
  `[Recently Deleted]  ( Search · + · ⋮ )  [Settings]`
- **+** = New edit, which then asks **Video or Audio**.
  - Video: straight to picking clips (no shape question): it takes its first clip's shape, changeable in its settings.
  - Audio: pick a file, or Record.

## The editor Pill (both editors)
Not the home main bar: one **full-width Pill with at most 5 icons**, which turns into the tools for whatever is
selected.
- Nothing selected: **Split · Add · Play · Export · Settings**. Split cuts the clip under the playhead (no need to
  select it); Settings opens the project's panel (cover, name, shape or loudness, Delete Project).
- Something selected: **4 tools + More** (More opens a panel with the rest). An audio clip's Speed panel holds pitch too.
- Gestures on the Pill: **swipe right = undo, left = redo** (also buttons in every panel's corner), **swipe up = back to
  the projects**.
- Panels slide up from the bottom over the Pill; the editor shrinks above them, so the preview and timeline stay usable.
- No top bar. Back closes a panel, then the selection, then the project. A tap anywhere but a clip deselects it.

## Video editor (for social creators)
- The preview on top, the timeline below, the Pill at the bottom. The name bar between preview and timeline is a divider:
  drag it to share the space; the timeline keeps that height (remembered) and scrolls vertically.
- Clips are drawn with a gap at each join, holding a round transition button; trim handles sit outside the clip.
- Timeline: **one magnetic main video track** (clips snap together with no gaps) plus **multiple audio layers**:
  music, voiceover and detached clip audio each on their own lanes, never crowding the music lane.
- Scrubbing: **fixed centre playhead**; drag the timeline under it; pinch to zoom.
- Gestures (each also has a button): drag clip edges to trim, long-press to reorder, flick a selected clip off to
  delete (with Undo), two-finger tap to undo.
- Aspect ratio: chosen at the start, changeable while editing.
- Clip tools: **Split · Speed · Filter · Volume** + More (Transition, Delete, Duplicate, Crop, Detach Audio,
  Replace…).
- v1 features:
  - **Transitions:** the basics: cut, fade, dissolve (crossfade), fade through black/white.
  - **Filters & colour:** adjustment sliders only (no preset looks).
  - **Speed:** constant per clip, 0.25×–4×.
  - **Music & voiceover:** audio files on the phone, audio taken from another video, detached clip audio, and
    narration recorded in the app.
- Not in v1: text and titles, stickers, captions, PiP and layers, speed ramps.

## Audio editor (quick fixes)
- The same layout and Pill: a big zoomable waveform, drag to select a region, the Pill shows its tools.
- **Single track.**
- v1: trim, cut, split; fades, volume, normalize; speed and pitch; record in the app.

## Export
- Simple presets: **Small (720p) / Standard (1080p) / Best (source, up to 4K 60fps** where the encoder supports
  it), with a size estimate.
- Video formats: **MP4** by default; also MOV, WebM, MKV and GIF.
- Audio formats: **MP3** by default; also M4A, WAV, FLAC, Opus and OGG.
- Saved to `Movies/mi. Edits` (video) or `Music/mi. Edits` (audio) by default. A setting changes the folder or asks
  every time.
- Exports **keep running in the background**, with a progress notification (tap to open, Cancel).

## Build order
1. Shell: home, projects, Recently Deleted, settings, the FFmpeg build, the editor Pill.
2. Video editor.
3. Audio editor.

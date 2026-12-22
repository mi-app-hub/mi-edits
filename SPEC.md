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
- Media is **copied in** (the user, 2026-12-15: links to the phone's files could stop being readable): every photo,
  video and sound added is copied into the app, so a project never loses its files; it takes more space. A project
  made before that has its files copied in the first time it's opened.
- Deleted projects go to **Recently Deleted** (the family's name for it): a setting of 1 week, **30 days (default)** or 90 days (the standard's three). Deleting a project
  never deletes the media.

## Home (start screen)
- Recent projects as a **thumbnail grid** (a video frame, or a waveform for audio; name and duration). A setting
  switches to the list.
- The main bar (standard mi. layout):
  `[Recently Deleted]  ( Search · + · ⋮ )  [Settings]`
- **+** = New edit, which then asks **Video or Audio**.
  - Video: straight to picking clips (no shape question): it takes its first clip's shape, changeable in its menu.
  - Audio: pick a file, or Record.

## The editor Pill (both editors)
Not the home main bar: one **full-width Pill with at most 5 icons**, which turns into the tools for whatever is
selected.
- Nothing selected: **Add · Record · Play · Fit · Settings** (the user, 2026-11-29). Record opens the recorder; Fit zooms
  the timeline to show the whole edit around the playhead. Split leads a selected clip's tools.
- The project's menu (the Pill's Settings, a panel in the Pill like the others, or holding it on the home page; one menu
  for both; no ⋮ in the editor's top bar, the user, 2026-12-15): shape (video, only in the editor: the user, 2026-11-28) or Even
  Out Loudness (audio), Open (home) or Export (editor: moved from the Pill, the user, 2026-11-29), Rename, Delete
  Project.
- Something selected: **4 tools + More** (More opens a panel with the rest). An audio clip's Speed panel holds pitch too.
- Gestures on the Pill: **swipe right = undo, left = redo** (also buttons in every panel's corner), **swipe up = back to
  the projects**.
- Panels open in the Pill. Add, Record, Adjust and Settings cover the editor's bottom with nothing behind moving; Speed,
  Volume and More bring the timeline up (over the preview, never shrinking it) so what's being changed stays above the
  panel; the rest shrink the editor above them. With a panel open, the timeline and preview behind it stay usable: a tap
  on empty space doesn't close it (the user, 2026-12-15).
- The top bar: back, the project's name (tap to rename), Save. Undo, redo and Fit sit beside the time over the timeline. Back closes a
  panel, then the selection, then the project. A tap anywhere but a clip deselects it.

## Video editor (for social creators)
- The preview on top, the timeline below (on a slightly different ground, from the time row down), the Pill at the
  bottom. The bar between preview and timeline (export progress at the start, the time centred over the playhead) is a divider:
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
- The same layout and Pill: where the video's preview is, an overview of the whole recording's waveform (what's played,
  the timeline's window, the playhead; tap or drag to scrub); the time centred under it; then a big zoomable waveform,
  drag to select a region, the Pill shows its tools.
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

## Universal editor (decided 2026-12)
- Three editors (Video, Audio, Photo) tied together: a photo on (or over) a video opens in the photo editor, a sound on a
  lane opens in the audio editor, and Done brings the edit back, as one undo.
- Shared effects: one engine of looks (a colour table per look) for photos and video; one set of sound effects (EQ,
  pitch, robot, wobble, muffle, boost, compressor, noise reduction, room, width, voice) with built-in presets for every
  place that edits sound. Every place that edits a kind of media gets all of its effects.
- Photo editor Pill: Looks · Adjust · Crop · Masks · Settings; masks linear, radial and brush; your own Looks and .cube
  import. Save writes a new copy; the original is never changed.
- Home: chips Projects · Gallery; tapping a gallery item quick-edits it (kept as a project). New Edit: three tiles in a
  row. The Converter has its own page on the home bar's left edge; Recently Deleted moved to the home ⋮ menu.
- Audio editor: overview and ruler, centred time, level meter, transport (start, −5s, play, +5s, loop), big waveform;
  Pill Add · Record · Effects · Fit · Settings.
- Video overlays (text, stickers, photo/video picture-in-picture, captions from .srt) on their own Overlays lane above
  the main track, with a frame on the preview to drag, pinch and turn; Pill Edit · Style · Animate · Mask · More (green
  screen, opacity, layer order).
- Video extras: freeze frame, reverse, a blurred or coloured background, music ducking under speech, 200% volume, Save
  Frame and Sound Only export.

## Build order
1. Shell: home, projects, Recently Deleted, settings, the FFmpeg build, the editor Pill.
2. Video editor.
3. Audio editor.

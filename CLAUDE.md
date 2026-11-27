# mi. Edits: code standard

Kotlin, Jetpack Compose (Material 3 Expressive). Code is in `app/src/main/java/com/jlees/miedits/`. It follows the
mi. brand standard (the `mi-brand` skill) and `SPEC.md` (the product decisions). Where they differ, the standard wins
(the user, 2026-11-26); other decisions change only by asking. The shared
pieces in `ui/common/`, `ui/OverlaySheet.kt`, `ui/Dialogs.kt` (ModalFrame), `ui/settings/SettingsKit.kt` and
`data/Store.kt` are copied from mi-notes / mi-browser until they move to a shared `mi-design` library.

## 1. A feature is one package

| Package | Owns |
|---|---|
| `projects/` | the saved format (`Project.kt`), `Timeline.kt` (where clips sit, and every edit as a pure `Project -> Project` function), `ProjectRules.kt` (home list, Recently Deleted, names, clocks), `ProjectsStore` |
| `editor/` | `EditorState` (the open project, undo/redo, selection, playhead, open tool), `EditorScreen`, `TimelineView` (every timeline gesture; `TimelineDraw` draws it), `EditorPill` (the full-width 5-icon Pill), `ToolPanels`, `Preview` (Media3 CompositionPlayer), `Recorder`, `AddMedia` (picked or recorded files into the open project, Relink) |
| `export/` | `ExportPlan.kt` (project + choices → the ffmpeg command, pure and tested), `ExportService` (foreground service, notification, saving to the gallery/folder/file) |
| `media/` | `Ffmpeg` (runs the bundled binary), `MediaFiles` (probing, permissions, thumbnails, own copies and recordings), `Waveform` |
| `home/`, `deleted/` | the home page (grid/list, main bar) and Recently Deleted (never "Trash": the family's name) |

Files opened with or shared to mi. Edits (`projects/Incoming.kt`'s pure `incoming()` rule, tested; only other apps'
`content://` files) become a new project (`EditsViewModel.receive`), and the launcher shortcut's New Edit asks Video or
Audio. Shared files are always copied in: another app's permission to read them lasts only until mi. Edits closes.

`onboarding/Walkthrough.kt`: the hands-on tour (home: the Pill's swipes and +; editor: scrub, pinch, select), shown
once, replayed from About.

Shell: `data/` (Settings, JsonStore/Saver, Backup: `.mieditsdata` = data.json + mi. Edits' own media), `logic/` (accents), `ui/` (App, sheets, dialogs, `ui/settings/` one file per section), `update/` (GitHub updates, What's New: copied from mi-browser).

The website is `docs/` (Next.js, copied from mi-browser's; colours from `docs/scripts/theme.mjs`'s seed): `npm run deploy` there publishes it to GitHub Pages. About's User Guide and Privacy Policy link to it.

## 2. The project format is the contract
- A project only points at media (`content://` uris kept with a persistable permission, or `file://` for mi. Edits'
  own copies and recordings in `files/media/`). Nothing ever changes a user's file.
- Change it only by adding fields with defaults; enums keep their `@SerialName`s.
- Timeline rules live in `Timeline.kt` as pure functions with tests (`TimelineTest`). The main track is magnetic;
  transitions overlap (`transitionAfter`, capped at half of either clip; a cut is `Transition(CUT, 0)`).

## 3. ffmpeg
- Built by `ffmpeg/build.sh` (LGPL only, arm64, MediaCodec + LAME) into `app/src/main/jniLibs/arm64-v8a/libffmpeg.so`
  (git-ignored: run the script after cloning). `ffmpeg/patches/` holds our fixes, applied by the script:
  `mediacodec-no-dummy-frame.patch` (Android's Codec2 encoders end the real encode after FFmpeg's header probe).
- It runs as a separate process. Picked files are copied into the cache for each run (`Ffmpeg.Inputs`): a child
  process can't read MediaProvider's handles. MKV is encoded as MP4 and remuxed (MediaCodec gives H.264 headers only
  with the first frame).
- 16 KB pages: ffmpeg is linked with `-z max-page-size=16384`. Libraries stay compressed (`useLegacyPackaging = true`):
  ffmpeg must be unpacked at install to run, and AGP won't unpack uncompressed ones. Check a build with
  `llvm-readelf -lW <lib>.so` (every LOAD 0x4000) and `zipalign -c -P 16 -v 4 <apk>`.
- Every number in a command goes through `n()` (a dot, whatever the locale).
- An export runs off the main thread from start to finish (copying picked files can take a while); `Inputs` copies stop when interrupted (`runInterruptible`), so Cancel works mid-copy. A waveform's peaks are kept on disk (`cache/waves/`), so a file is decoded (and copied) once.
- ffmpeg's log goes to logcat in debug builds only: it names files and their metadata (a phone video's location).
- A GIF leaves sound out of the graph entirely: ffmpeg 7 asserts on sound sent only to a null sink.
- `build.sh` builds only the decoders, encoders, (de)muxers and filters in its lists: a new filter in `ExportPlan.kt`
  goes on its `FILTERS` list too. No GPL filters (ffmpeg's `eq` is GPL; colour uses `lutyuv`, `hue`,
  `colorchannelmixer`). Colour comes before scale/pad, so the letterbox stays black.

## 3b. Preview
- Media3 `CompositionPlayer` (`editor/Preview.kt`): every `EditedMediaItem` needs `setDurationUs` (the whole file).
  A player that fails (it times out releasing the old one on slow phones) is replaced at the next sync, and a resized
  surface is cleared and set again, or the picture stays black. `clearVideoSurface()` with no surface throws: always
  clear the exact old surface.
- Effects order: colour matrices (sliders, the transition `Dip`) before `Presentation`; a colour matrix last fails
  ("width -1"). Effects get the whole preview's time, so `Dip` subtracts its clip's start.
- Transitions: each clip gives up half of each transition at its ends, so the preview runs as long as the timeline. `Dip` fades to white for Fade to White (the matrix's last column: Media3 multiplies by `vec4(rgb, 1)`). Sound fades aren't previewed.
- The preview pauses when the app stops (`LifecycleEventEffect(ON_STOP)`); the recorder stops and keeps its file.

## 4. Look
- Only the home bar's + is the vivid accent (`UiConfig.mainAction`, the icon's `#E83E8C` by default), shaped by the
  Corners setting (`RoundedCornerShape(ui.radius.dp)`: round, soft or square). Everything else
  uses the scheme's roles, tinted rather than neutral (mi-brand, 2026-11-26): settings icon circles
  `secondaryContainer`, heading and sub-page symbols `primary`, the tonal close buttons, the swipe-edit `primaryContainer`,
  an open Pill tool a `primaryContainer` circle, a screen's or panel's one main action a filled `primary` Button.
  Confirmation titles name the action ("Empty Recently Deleted?", "Delete Forever?"), never "Are you sure?". Permission
  asks say Not Now / Allow. Settings: one file per section (`ProjectsSettings.kt`, `DeletedSettings.kt`…).
- The editor Pill is full width with at most 5 icons, 28dp in 52dp round buttons. Its swipes (right undo, left redo, up
  back to the projects) are in `EditorPill.kt`; every editor panel is an `EditorPanel` (bottom panel, as mi. Notes'). The editor's
  content grows from the tapped card while its Pill grows out of the home bar's Pill (`morphToward`, as the sheets'
  search Pill); the bar's Pill hides meanwhile, so there's one Pill on screen.
- `TimelineView` inside the video's scrolling area: it consumes nothing until it knows what a drag is, and leaves
  vertical drags (not flicking a selected clip) to the scroll; taps it handles are consumed (the editor deselects on the
  rest). Timeline thumbnails are per file, over all of it (`thumbTimes`): trims never decode again.
- Every timeline gesture has a button too (More: Trim to Playhead, Move Left/Right, Delete) and the timeline has screen-reader actions (next/previous clip, a second forward/back).
- The sheet search Pill's morph reads its own place once per frame (`restNow`): reading it live in the layer flashed a
  full-width Pill on the first frame.

## 5. Privacy
- No accounts, analytics, crash reporting or ads. The one connection is GitHub (api.github.com and its downloads): the
  update check (at launch, at most every 12 hours; Settings › About › Check for Updates), What's New's release notes,
  and an update's APK when the user taps Install. Nothing about a project or its media is ever sent.
- Media never leaves the phone: editing, previewing and exporting all run on it. ffmpeg's log names files and their
  metadata, so it's logged in debug builds only.
- `PRIVACY.md` and the website's privacy page (`docs/src/app/privacy/page.tsx`) must stay true: a new connection or
  permission goes in both.

## Project rules
- Run `./gradlew :app:testDebugUnitTest` before calling anything done.
- Test on the `mi_edits_test` emulator only (`ANDROID_SERIAL=emulator-5610`), never the user's phone; shut it down
  afterwards.
- Commit or push only when asked. Never commit `keystore.properties` or `*.jks`.

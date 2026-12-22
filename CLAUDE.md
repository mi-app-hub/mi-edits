# mi. Edits: code standard

Kotlin, Jetpack Compose (Material 3 Expressive). Code is in `app/src/main/java/com/jlees/miedits/`. It follows the
mi. brand standard (the `mi-brand` skill) and `SPEC.md` (the product decisions). Where they differ, the standard wins
(the user, 2026-11-26); other decisions change only by asking. The shared
pieces in `ui/common/`, `ui/OverlaySheet.kt`, `ui/Dialogs.kt` (ModalFrame), `ui/settings/SettingsKit.kt` and
`data/Store.kt` are copied from mi-notes / mi-browser until they move to a shared `mi-design` library.

## 1. A feature is one package

| Package | Owns |
|---|---|
| `projects/` | the saved format (`Project.kt`), `Timeline.kt` (where clips sit, and every edit as a pure `Project -> Project` function; `mediaUris`/`mapUris`: every file a project points at, clips, sounds and overlays, for cleanup, backup and Relink), `Overlays.kt` (text, stickers, pictures-in-picture and captions: the model, their timeline rules, animation and `.srt` parsing), `ProjectRules.kt` (home list, Recently Deleted, names, clocks), `ProjectsStore` |
| `editor/` | `EditorState` (the open project, undo/redo, selection, playhead, open tool), `EditorScreen`, `TimelineView` (every timeline gesture; `TimelineDraw` draws it), `EditorPill` (the full-width Pill: Add, Record (on while the recorder's open; tapped again, put away), Text (a video), Settings, alike in both (Fit beside the time in both, the user, 2026-12-20), or the selection's tools, Split first; both editors play from their transport row over the timeline, `AudioTools.TransportRow`), `WaveOverview` (the audio editor's whole-recording waveform, where a video's preview is), `ToolPanels`, `Preview` (Media3 CompositionPlayer), `Recorder`, `AddMedia` (picked or recorded files into the open project, overlays and captions, Relink), `ClipJobs` (freeze frame, reverse, Save Frame), `AudioTools` (the audio editor's ruler, level meter and transport), `LookEffects`/`SoundEffects`/`BackdropEffect` (looks, sound effects and the background in the preview) |
| `effects/` | what's shared between editors: `Look` + `Lut` (one colour table for the photo renderer, Media3's `SingleColorLut` and ffmpeg's `lut3d`), `Looks` (built-in and saved looks, `.cube` import), `Masks`, `Sound` (`SoundFx` and its presets, as ffmpeg filters), and their panels (`LookPanel`, `LooksPage`, `SoundPanel`). Every place that edits a kind of media gets all of its effects (the user, 2026-12-08) |
| `photo/` | the photo editor (`PhotoEditorScreen`, its tools), `PhotoRender` (decode, look, masks and their own detail and blur, crop, on the CPU), `PhotoExport`, `Models` (the on-phone models, run with LiteRT: which file each is lives in the `models` release's `models.json`, so they're replaced without an app update; downloaded on first use, checked by SHA-256), `Segmenter` (Select Subject, MediaPipe's MagicTouch: a tap in, a mask PNG in `files/media/` out, which the project points at like any media; and Erase's Find Objects: a stroke over something marks it, a loop round it is tapped inside and the answer that fills it and stays off the loop's line wins, kept to where the strokes reach), `Retouch` (Erase, MI-GAN at 512 on the painted part and as much round it, put back at full size; Enhance, Real-ESRGAN in overlapping 128 px pieces (`enhancePlan`: a small photo comes out up to 4× bigger, a big one its own size, read at half and averaged back down; 20–30% of the photo mixed back in so it never looks painted): both a new picture in `files/media/` that `Clip.base` points at, drawn instead of the untouched original, so Undo works) |
| `overlay/` | drawing overlays (`OverlayRender`: one picture for the preview and the export), the preview's layer and its gestures (`OverlayLayer`), a video overlay's player (`OverlayVideo`, green screen as a GL effect), their panels, `Snapshot` (a frame with everything over it) |
| `gallery/`, `convert/` | the home page's Gallery (the phone's photos and videos from MediaStore: the grid, `GalleryViewer` full screen with Info, Edit (always a new project, never in place), New Video and Delete (MediaStore's delete request: Android asks)), and the Converter (formats as a graph, `route` the cheapest path; ffmpeg, image, PDF, text and zip steps) |
| `export/` | `ExportPlan.kt` (project + choices → the ffmpeg command, pure and tested), `ExportService` (foreground service, notification, saving to the gallery/folder/file) |
| `media/` | `Ffmpeg` (runs the bundled binary), `MediaFiles` (probing, permissions, thumbnails, own copies and recordings), `Waveform` |
| `home/`, `deleted/` | the home page (grid/list, main bar) and Recently Deleted (never "Trash": the family's name) |

Files opened with or shared to mi. Edits (`projects/Incoming.kt`'s pure `incoming()` rule, tested; only other apps'
`content://` files) become a new project (`EditsViewModel.receive`; one photo becomes a photo project), and the launcher
shortcut's New Edit asks Video, Audio or Photo. Shared files are always copied in: another app's permission to read them lasts only until mi. Edits closes.

`onboarding/Walkthrough.kt`: the hands-on tour over a light practice copy with sample projects (hold, the Pill's swipes,
search, opening a project, the timeline's drag, pinch and tap, undo/redo, swiping up back), as mi. Notes'. Nothing real
is touched; shown once (`walkthroughSeen`), replayed from About.

`ui/ProjectMenu.kt`: the one project menu (shape and Background, or an audio project's Loudness chips, Open or Export, Rename, Duplicate (`duplicateOf`: a
project of its own, new ids, its media shared: a file is only cleaned once no project uses it), Repair (`projects/Repair.kt`:
every file read again and the project made to agree with it and today's rules, what changed said; its thumbnails,
waveforms and preview copies made again; one edit when it's open), Delete Project), an `EditorPanel`
sliding up from the bottom with the screen dimmed (`scrim`), opened by holding a project on the home page, the editor
Pill's Settings (`Tool.SETTINGS`: `ProjectMenuContent(compact)` in the Pill, a panel like the others; the editor's top bar has
no ⋮, the user, 2026-12-15). A video's menu adds Background and Save Frame.

Shell: `data/` (Settings, JsonStore/Saver, Backup: `.mieditsdata` = data.json + mi. Edits' own media), `logic/` (accents), `ui/` (App, sheets, dialogs, `ui/settings/` one file per section), `update/` (GitHub updates, What's New: copied from mi-browser).

The website is `docs/` (Next.js, copied from mi-browser's; colours from `docs/scripts/theme.mjs`'s seed): `npm run deploy` there publishes it to GitHub Pages. About's User Guide and Privacy Policy link to it.

## 2. The project format is the contract
- A project points at media in mi. Edits' own folder (`file://`, `files/media/`): everything added is copied in
  (`keptCopy`: Add, an overlay, Relink; the user, 2026-12-15, more space for projects that never lose a file), and
  recordings are made there. A project from before still linking to the phone's files (`content://`) has them copied in
  when opened (`EditsViewModel.copyInLinks`, `EditorState.remapUris`: its undo history too, not an edit). Copies in
  progress hold off cleaning (`MediaFiles.unpacking`). Nothing ever changes a user's file.
- The preview's player timing out letting go of its last player (Media3's, on a busy phone, as an edit rebuilds it:
  `timedOut`) is quietly given a fresh one, a few times in a row; only a real failure says "The preview can't play a
  clip here". That message, every second timeout, was what users saw (2026-12-15).
- Change it only by adding fields with defaults; enums keep their `@SerialName`s.
- Timeline rules live in `Timeline.kt` as pure functions with tests (`TimelineTest`). The main track is magnetic;
  a transition is centred on its cut (`transitionAfter`, capped at either clip's length; a cut is `Transition(CUT, 0)`).

## 3. ffmpeg
- Built by `ffmpeg/build.sh` (LGPL only, arm64, MediaCodec, LAME and libvpx (BSD)) into `app/src/main/jniLibs/arm64-v8a/libffmpeg.so`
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
- Pictures (a photo clip, an overlay's PNG) are read once and held from memory (`hold()`: `fps`, then `loop`, so the
  held frames' times stay whole, and `fps` again last: `setpts` leaves the rate unknown, and on a phone (ffmpeg 7 rebuilding
  its filters mid-export) a transition beside a photo failed, "frame rate (30/1) do not match … (1/0)", 2026-12-17; every
  xfade's two sides are put on the frame's rate first too), a photo drawn and fitted once, at the frame's size: decoding a 3840 px JPEG per frame was
  most of an export. The blurred background is blurred at an eighth of the frame and skipped when the clip already fills
  it (2026-12-09: an 11 s 1080p export went from 32 s to under 5 s on the emulator).
- Decoding is ffmpeg's own, on the CPU: a Pixel's HEVC decoder (through the NDK) started on a 10-bit HDR clip and never
  gave a frame, every export at 0% (2026-12-15); don't bring the MediaCodec decoders back. Each clip is brought down to
  the size the frame shows it at before its look and detail (an overlay video to its size), never worked on at 4K.
- Video is encoded by ffmpeg's own encoder (`mpeg4`, half again the bitrate for the same look), Export and the
  Converter alike, never the phone's: each maker's MediaCodec encoder is its own, and a Pixel's took frames and never
  gave one back (every export sat at 0%, 2026-12-15; the user: "just use ffmpeg"). WebM is libvpx's VP8 (`webmVideo`,
  built in by `build.sh`, real-time only, so `-lag-in-frames 0`): the phone's VP8, even Android's own named
  (`c2.android.vp8.encoder`), hung at 0% on a Pixel (the user, 2026-12-19).
- A run whose output stops moving on for 2 minutes (45 s before its first output) is stopped (`Ffmpeg.run`'s
  watchdog, `STALLED`). (The phone's encoders went 2026-12-19, and with them the retry on ffmpeg's own after one hung
  and the watching of the file's growth, `total_size`, that only they needed: the structure audit 2026-12-21.) High Performance off (Settings › Performance, `logic/Performance.kt`)
  gives ffmpeg two threads for its filters, encoder and each input's decoder (`leanArgs`; background work always: the
  decoders took every core, the speed audit 2026-12-20). An export holds a partial wake lock while it runs (WAKE_LOCK:
  the screen off, the processor slept and the export paused), and the watchdog times on `uptimeMillis`. A transition's sound crossfades on equal-loudness curves (`qsin`).
- While a project exports, its editor shows the export (progress, Close: back to the projects, it carrying on; Cancel) over everything and takes
  no edits; its home tile and row show the progress ("Preparing… 120 MB" while the picked videos are read in). A picked
  video that's only in the cloud (Google Photos) is downloaded by its app as it's read in, nothing coming until it's
  done: the export says "Downloading a video…" for as long as that takes, never gives up on it. Cancel frees the
  project at once whatever's under it and cancels that download (`Inputs.abort`: the open's `CancellationSignal`). Settings › Export › Delete After Export moves it to Recently
  Deleted once saved (`EditsViewModel.exported`, with Undo).
- Cancel stops ffmpeg at once (a child coroutine destroys the process); its log reader must never throw: an exception on
  that bare thread crashed the app on every Cancel. Always `destroyForcibly()` (SIGKILL): `destroy()` is a SIGTERM,
  which ffmpeg takes as "finish up", and one blocked in a hung hardware encoder never exits (a Pixel, 2026-12-14: the
  watchdog and Cancel left it at 0% for good).
- A picked video that may be only in the cloud (`MediaFiles.inCloud`: the photo picker's from a cloud app, Google
  Photos' `mediakey` links) is copied in when it's added ("Downloading from the cloud…"), so it's downloaded once, not
  at every export.
- An HDR clip (a Pixel's HLG) goes through the export as its own signal, 8-bit, and the export keeps its HDR label (the
  encoder takes its frames' label), so the phone shows it as the original. Among anything that isn't HDR (photos,
  overlays, other clips) it's made normal first (`exportPlan(hdrCube =)`: the preview copies' `toSdr`, Media3's and
  Android's own conversion) and the whole export labelled BT.709: one HLG-labelled file showed every photo and overlay in
  it in HDR's colours (the user, 2026-12-17). Every `rotate` fills with `black@0` each frame: `c=none` left each frame's
  remains under the next, and a keyframed turn smeared a trail of every angle it passed. Labelling it SDR (2026-12-16) made exports
  look faded and was undone at once (the user: improving must never break what works). Converting HDR is the preview
  copies' job alone (below).
- Exports carry none of the source's tags (`-map_metadata -1`: a phone video's date and place). A project made from a
  Gallery item keeps its `originalTakenAt`; with Settings › Export › Edited Copies Dated on When Taken (the default) the
  export is dated then (`creation_time`, a photo's EXIF date, MediaStore `DATE_TAKEN`). New projects are dated when exported.
- A failed export says why, on its card (`Exports.failed`, `ExportFailed`: Copy Details, Close): ffmpeg's specific error
  lines, not its sign-off ("Conversion failed!", threads' return codes), no file names or paths (`whyFailed`), or the
  error before ffmpeg (release builds keep no log; "Couldn't export" alone gave nothing to go on).
- A photo comes in through `STILL_IN` (`scale=out_range=tv` first): a JPEG's full range carried through the whole
  track and was labelled video's, crushed blacks and clipped whites, videos too. Each video clip's chain ends held to
  exactly its length, its frames numbered evenly (`tpad` stop 1, `setpts=N/(fps*TB)`, `trim`): a held start or a
  framing's ground left its last frame where the next `fps` rounded it away, a frame short at every transition.
- A GIF leaves sound out of the graph entirely: ffmpeg 7 asserts on sound sent only to a null sink.
- A GIF's palette is made frame by frame (`palettegen=stats_mode=single`, `paletteuse=new=1`): one palette for the whole
  video held every frame until the end, wrote nothing, and the watchdog stopped it at 0% (2026-12-17).
- Every video export ends labelled (`[vtag]`): BT.709 and TV range (`SDR_LABEL`), or for an HDR-only one HDR in full
  (`hdrLabel`: BT.2020, HLG's transfer or PQ's, `hdrPq`; its range alone left it unlabelled whenever the first frame came
  from a plain source, an opening's black or a framing's ground, and an HLG video showed washed out, the audit
  2026-12-19): unlabelled, players took the range for full and black showed dark grey (the user, 2026-12-17).
- Frame rate: Export's Frame Rate (Auto, just that: its number made the chip too wide; 24, 30, 60; not for a GIF, `ExportOptions.fps`, `frameRate(chosen =)`); Auto
  is the clips' own, at most the quality's cap. A phone's file says 120 in its timescale (`r_frame_rate`) while its
  frames come about 26–30 a second: the rate read is the frames'.
- Speed audit, 2026-12-20, what stays: the preview's colour tables worked out off the main thread before each rebuild
  (`LookCache.warm`); a transition's frames loaded only as the playhead nears it (`OtherFrames.want`, from
  `TransitionSide.prefetch`), at most 48 MB of them, the longest unwanted let go, none read from a 4K original while its
  copy is being made; each overlay over the preview its own composable (`OverlayItem`: a keyframed one recomposes
  alone), text's picture held through a size drag, photos' pictures cached and drawn a second early; the timeline's
  time map kept per project and zoom and searched by halving (`lastUpTo`), bubbles checked against row neighbours, words
  measured only where they fit; the editor screen and Pill not rebuilt by a drag's steps (`toolsKey`); the projects file
  encodes only changed projects; preview copies made in order, the open project's first, unused ones trimmed after 30
  days or past 4 GB (`Proxies.trim`); quick cuts cancelled when no longer wanted and all forgotten with deleted files;
  caches let go out of sight (`onTrimMemory`); the home page not drawn under the open editor.
- Speed (the user, 2026-12-17: an 18 s edit with keyframes and transitions took a minute): a framed or keyframed clip's
  black or colour ground is a `color` source of its own (`grounded`, laid on with `shortest=1`), never the clip split and
  painted (the split frame was copied every frame); a photo's one frame keeps the painted one (a source of its own
  ended it first). A keyframed clip is turned (hypot canvas, see-through) only when a keyframe turns it: every keyframe
  holds a turn, 0 when never turned. Measured on a Mac, two threads, 17 s of a Pixel's HLG: 12.7 s to 8.8 s. Tried and
  left: `zoompan` (crops at whole, even pixels: a slow zoom steps), cheaper scale and LUT flags (under 10%).
- The export card says the time left (`timeLeft`, from the pace so far, once 5% and 3 s are done; to the second, the
  user, 2026-12-20) and, finished, how
  long it took (`Saved.tookMs`).
- `build.sh` builds only the decoders, encoders, (de)muxers and filters in its lists: a new filter in `ExportPlan.kt`
  (or `effects/Sound.kt`'s `soundFilters`) goes on its `FILTERS` list too (`FfmpegBuildTest` checks).
- A video over the video plays from its preview copy once made (Proxies, as a clip's) and scrubs in Media3's
  scrubbing mode (`setScrubbingModeEnabled` while `ed.scrubbing`): from its phone file, a dragged playhead left it on
  one frame till the finger stopped (the user, 2026-12-20). Playing, it starts once the playhead moves (not in a
  lead-in), a little ahead (`SYNC_LEAD_MS`); small drift is made up by playing 8% faster or slower, only drift past
  `SYNC_SEEK_MS` is sought, then left `SYNC_SETTLE_MS` to settle: seeking at every 0.3 s of drift it never caught up
  (each start let the playhead get away), didn't play, lagged and slowed the editor. Video effects are set only when it
  has some (an empty list still ran every frame through Media3's effects). A video over the video has a clip's Pill and More (the user, 2026-12-19) plus what's an overlay's: Pill Split, Speed,
  Adjust, Sound, More, its Style a page of its Adjust named Framing (as a clip's, the user, 2026-12-20; `OverlayPage`), pinned at the left of the
  chips with its icon and a divider, as Auto was (`PinnedChip`), so it reads as the overlay's own and not a look; under
  it a second row, Position (size, turn: any number of whole turns, typed in or dragged past either end, the track moving on a turn, so two keyframes can spin it round, the user, 2026-12-20; opacity, Center in Frame), Crop (its shapes, and by hand on the preview while it's open,
  `overlayCropping`: its whole picture shows, dimmed round the part kept, a corner crops with the picture staying put
  (`recropped`: its place and size follow the part kept), a finger inside moves the picture under it, two fingers zoom
  it keeping its shape and move it, step by step from where it is (worked out from where it began, the finger left after a pinch put the zoom back); the user, 2026-12-20: as a clip's, not a slider per edge) and Green Screen; More Trim Start, Trim End, Duplicate, Freeze Frame (a photo over the video where it was,
  the video split round it: `freezeOverlayAt`), Reverse (`reverseClip` on its stretch), Mirror (`crop.flipH`: the
  export's `hflip` after its crop, the preview's view turned round, Save Frame's too), Detach Sound
  (`detachOverlayAudio`: onto a lane, the video marked `audioDetached`, its volume kept: muted, Unmute played it
  twice), Mask. A split (Freeze Frame's too) keeps its way in on the first half and its way out on the second; Freeze
  never pushes anything past the end of the edit; Reverse keeps its keyframes on their pictures (`reversedKeys`, a
  clip's too). Position's sliders are where it is at the playhead, set there (`placedAt`: keyframed, its own fields
  aren't what shows); with Mirror on, Crop's Left and Right are the sides as seen. Its preview view is one fixed size
  (the screen's width, its file's shape), scaled and moved to its size and crop: resized at every step of a pinch or a
  crop slider, a paused player with effects drew its frames again, the video ran through and stopped on the wrong frame
  (the user, 2026-12-19). Its speed (`Overlay.speed`, the pitch kept) runs its file faster over its stretch: `sourceAt` is where its
  file is at a moment, used by trimming, splitting, the preview's player (`setPlaybackSpeed`), Save Frame and its
  waveform; the export reads `len × speed` of it with `setpts` and `atempo`. Its crop (`Overlay.crop`'s edges, shares
  of its picture) gives it its shape everywhere (`pictureAspect`): the preview lays the picture out bigger and moves
  it so only the kept part shows (live, no player restart), the export `crop`s before scaling.
- Overlays go on after the main track is joined (lowest row first), each from a PNG drawn by `OverlayRender` (text,
  stickers, photos) or its own input (videos: `chromakey`, a mask PNG through `alphamerge`, `rotate`), moved in time with
  `setpts` and animated with `fade`/`scale`/overlay expressions matching `Overlays.kt`'s `animAt`.
- Reverse runs per 2-second piece (ffmpeg holds a whole piece to reverse it), encoded with ffmpeg's own `mpeg4`, not
  MediaCodec: the hardware encoder stalled on a reversed piece's burst of frames (emulator, 2026-12-08). Pieces join with
  the `concat` demuxer. No GPL filters (ffmpeg's `eq` is GPL; colour uses `lutyuv`, `hue`,
  `colorchannelmixer`). Colour comes before scale/pad, so the letterbox stays black.

## 3b. Preview
- Media3 `CompositionPlayer` (`editor/Preview.kt`): every `EditedMediaItem` needs `setDurationUs` (the whole file).
  A player that fails (it times out releasing the old one on slow phones) is replaced at the next sync. The picture is a
  TextureView whose buffer stays the frame's size (`HeldSurface`; reset in `onSurfaceTextureSizeChanged`, as TextureView
  resizes it with the view, and at every frame and when the window's shown again, `HeldTextureView`: Android remakes a
  TextureView's layer after the app was away and sets its buffer to the view's size, telling no one, and a Pixel's
  preview came back cut down and zoomed, 2026-12-16), scaled to the view: resizing the preview (the divider dragged while playing, a panel
  opening) never hands the player a new surface, which stalled playback on every frame of a drag. Not a SurfaceView with
  a fixed buffer: that's a layer of its own under the window, and squeezed small by a tall panel on a Pixel it showed
  the video behind the whole editor (2026-12-14). A new shape or quality re-attaches once. The preview keeps at least
  120dp: a tall panel shrinks the timeline (it scrolls) instead. `clearVideoSurface()` with no surface throws: always
  clear the exact old surface.
- Overlays are drawn over the player in Compose (`overlay/OverlayLayer.kt`), cut off at the frame's edges as the
  export cuts them (the selected one's dashed frame and corner handle drawn uncut over them, so a handle past the edge
  can still be held), not by it: the composition is built from
  the project without them, so an overlay edit never rebuilds it (a rebuild racing a surface resize drew the picture at
  the old size). A video overlay plays in an ExoPlayer of its own in a non-opaque `TextureView`, kept in step with the playhead.
- A photo in the main track: the sequence is built from its items (`Builder(items)`) before
  `experimentalSetForceAudioTrack(true)`; Media3 refuses it on a sequence given explicit track types (`PreviewTest`).
- Android's regex engine (ICU) needs a literal `}` escaped; the JVM's doesn't, so unit tests won't catch it.
- A gesture or effect that outlives a composition (`pointerInput(key)`, `LaunchedEffect(Unit)`) must read callbacks and
  values through `rememberUpdatedState`: captured directly, they stay the first ones (sliders changed the wrong
  setting, drafts never drew). `PhotoEngineTest` checks every photo setting, look and spot edit changes the picture.
- HDR video (a Pixel records HLG 10-bit) is tone-mapped to SDR for the preview (`Composition.setHdrMode`, OpenGL):
  Media3's colour table refuses HDR, and every Adjust on one said "can't play a clip here" (2026-12-15). That needs
  `GL_EXT_YUV_target`, as any effect on HDR does (the emulator lacks it: test HDR on a phone). Asked for only when the
  project has HDR video (`MediaFiles.isHdr`, read once per file): asked for always, other things failed on it too.
- No picture under the playhead (sound going on past the last clip, a clip of sound alone): the preview is black, as the
  export is (drawn over the player: a Media3 gap held the last frame).
- The edit lasts till the last of anything, what's over the video included (`duration`; the user, 2026-12-20: it stopped
  where the clips did, text still to come). The preview's composition is built without its overlays (an overlay edit
  never rebuilds it) but keeps one stand-in for how far they reach, and its clips' sequence ends with a gap to there:
  ended with the clips, the player stopped and the playhead with it. The export pads the picture with black and the
  sound (`apad`: a video overlay's sound is mixed onto it, which ending at the clips cut it off).
- A photo clip and a photo over the video have Adjust too (Framing, looks, the basics; the user, 2026-12-20): Pill
  Split, Edit, Adjust, More (a photo overlay's Style is its Adjust's Framing page: Position and Green Screen; its crop is
  the photo editor's). A photo clip's look is drawn live like a video's: its baked picture without it and a
  `Presentation` first (`pictureList(still)`: a colour table first on a photo failed, "width -1"); a photo overlay's is
  drawn again by `OverlayRender.photo` at each change.
- Live colour (as the photo editor's, the user, 2026-12-15): with Adjust open on a clip, that clip's look in the preview is
  a `LiveLook` (LookEffects.kt), read on the GPU at every frame (its colour table re-uploaded when it changes, its detail
  as uniforms); a change sets it off the main thread and redraws the paused frame (`experimentalRedrawLastFrame`), so
  nothing is rebuilt, before or after letting go (the clip's look is left out of what's compared for a rebuild). As
  LibreCuts puts its colour on the player's view rather than re-rendering, but with the whole look. That clip plays as a
  piece of its own while it's live (`previewRuns(apart)`).
- The main track's picture effects are one list, the same instances for every item (Preview.kt's `picture`): Media3
  rebuilds its effects at a change of item whenever the next one's list differs (`List.equals`), and that stall dropped
  the frames after it (a transition's second half never showed, 2026-12-15). So each effect works out from a frame's time
  which clip it belongs to: `timelineLook` (each clip's colour table, mirroring and detail; the live one's), the fit
  (`BackdropEffect`, framing and keyframes), `TransitionSide` (every join). Shared by pieces of one size only: kept
  across a change to a picture of another size, Media3 hung there (`picture(c)`, keyed by width × height).
- Preview copies (`media/Proxies.kt`, as editors' proxies and LibreCuts'): each video a copy in `cache/proxies/`, at most
  1280px, ffmpeg's `mpeg4` with a whole picture every 10 frames and no B-frames, 8-bit BT.709, made one at a time in the
  background (waiting for an export) and played once ready (`Proxies.ready`, the preview rebuilt onto it). A phone keeps
  a whole picture every second or two, so a run of half-second clips was decoded from the one before at every clip and
  stalled the preview and the timeline (2026-12-15); a phone's 10-bit HEVC plays on the emulator from its copy too. The
  export always reads the original. An HDR video's copy is made normal (`MediaFiles.sdrCube`: `Lut.hdrToSdr`, Media3's
  and Android's own conversion, measured against a Pixel's thumbnail of the same frame; through `lut3d` on 8-bit RGB,
  tetrahedral) and labelled BT.709 (`setparams`: ffmpeg's encoder takes the frames' own label); left as HLG's signal and
  labelled SDR it looked faded, and labelled HLG the preview took it for HDR. The copy's name carries `Proxies.VERSION`
  (`.p3.mp4`), so a copy made the old way is made again. Copies go with their media (`Traces.forgetFiles`). While a project's are being made
  the top bar says so under its name ("Making preview copies · 1 of 2", a thin bar: `Proxies.pending`, each one's
  progress), never over the picture, which plays meanwhile. Made once: a copy on disk is used as it is after a restart.
  The timeline's pictures and a cover the file can't give come from the copy (`Proxies.copyOf`, on disk before `ensure`
  has run): a phone's 4K HDR file read while the preview had the decoder gave nothing, and the emulator's decoder hangs
  on it; an empty result is never kept (the user, 2026-12-16: the timeline's pictures never came).
- Loop on the whole edit lays it end to end in the composition (`laps`, up to 20), so it plays straight on past its
  end; every effect and the playhead read their time within one lap. Media3's own repeat seeks to the start and stopped
  a moment each time (the user, 2026-12-15); it now happens only after the last lap.
- Transitions in the preview: each half blends with the other clip's frames (drawn with its look and framing then); a
  fade through a colour needs none; until they've loaded the picture is the clip's own, so at the middle it becomes the
  next clip. A split clip (one file, continuous, same speed, look and sound) plays as one item through its transition.
- A transition's sound (`Transition.sound`): Blend (`acrossfade` over it), Keep First (the next clip's from where it ends),
  Next Right Away (the next clip's from where it starts), the switch a 20 ms blend. In the preview, a video with
  transitions plays its main track's sound from two sound-only tracks taking turns (`soundPieces`: each piece run on past
  its ends into its own file, faded with `GainProcessor`'s equal-power fades on its own clock), its pictures silent, so
  the two sounds overlap and fade as the export's.
- Effects order: colour matrices (sliders) before `Presentation` (or `BackdropEffect`, which fits
  the clip into the frame with a colour or the clip blurred around it); a colour matrix last fails
  ("width -1"). The transition's shader (`TransitionSide`, a custom GL program) comes after the fit, so a wipe covers the
  whole frame. Effects get the whole preview's time, so it subtracts its clip's start.
- Transitions sit centred on the cut and never change the timing (`Timeline.kt`'s `extension`/`handles`): each clip runs
  half the transition past its cut, into its own footage beyond its trim (held on its first or last frame where there's
  none), so nothing overlaps and the preview runs as long as the timeline. Splits with no transition between them play as
  one Media3 item (`previewRuns`), so a split never stutters. In the preview each side blends its own frame with the other
  clip's frames (`editor/TransitionEffect.kt`: `TransitionFrames` decodes them about 12 a second, at most 10 a half, small (a 360 px short side, 16-bit) and kept by size (full-size frames held ~100 MB a transition), with the clip's look;
  `TransitionSide`'s shader): a Fade or Dissolve crosses between the two, and only Fade to Black/White pass through a
  colour. The export xfades them, offset half the transition before the cut, the sound continuing under it. Two Media3
  sequences laid over each other (`MultipleInputVideoGraph`) stalled and dropped the second sequence's pictures
  (2026-12-09). The shader writes alpha 1 itself: a photo's frames can come through with alpha 0.
- The timeline (`TimelineDraw.kt`'s `TimeMap`): every clip at its own length, and between each two a fixed gap that
  stands for their transition, crossed by the playhead in the transition's time (slowly for a long one) or at once at a
  cut. Everything that puts time on screen goes through it (drawing, hit tests, scrubbing, flings, moving sounds and
  overlays, the ruler, waveforms across a gap). A paused frame inside a transition is drawn again once its other
  frames have loaded (`TransitionFrames.loaded`). The preview's sound switches at the cut (the export crossfades it).
- A selection's loop seeks (the whole edit's: laps, above).
- Media3 1.11 never starts playback on a piece with under about half a second left (androidx/media #3453, #3452; still
  open, 1.12's release candidate too): it says it's playing, the picture never moves, and the sound's own tracks run the
  playhead on past the end (a run of jump cuts, the user, 2026-12-16). Played into, short pieces are fine. So Play (and
  a move while playing, and a region's loop) goes through `PreviewPlayer.playFrom`: `safeStart` finds the latest moment
  before the playhead where every track's piece has 700 ms left (`composition(bounds =)` gives each track's piece ends),
  the player starts there muted, the picture held as it was (`leadCover`) and the playhead waiting, and shows itself
  on reaching it. Paused mid lead-in, it goes back. Tried and not enough: per-stream progression (crashed at a change of
  file), a smaller sound buffer, seeking again, all-keyframe copies, every clip's sound alike. With nowhere like that within
  4 s (a run of jump cuts not yet rendered as one), it starts from the start of the piece the playhead is in: a piece
  played from its start starts, however short (from inside one, a third of Plays froze on the emulator). Still stalled
  (READY, playing, the picture still 0.7 s), `unstall` moves it on to the next piece's start; pausing and playing again
  or seeking to the same place never got it going. The playhead stops at the end, whatever a track does.
- No piece is clipped from exactly its file's start (`item`: a microsecond in): a short first piece from 0 didn't start.
- Quick cuts rendered (`media/QuickCuts.kt`, "render preview", the user, 2026-12-16): each stretch of jump cuts (video clips
  of one size joined by plain cuts, one under a second; never against a blending transition, so its sound is one plain
  piece) made into one file from the clips' preview copies, each clip's speed, pitch, volume, fades and sound effects
  baked in as the export makes them (`soundChain`), and exactly its frames and samples counted from the stretch's start
  (no drift over many cuts). Played as one piece (`composition(quick =)`; in a project with transitions its sound is one
  `SoundPiece(file =)`); colour, mirroring, framing and keyframes stay live, worked out from the timeline's time. Made one
  at a time once its copies are ready, keyed by what's in it (an edit is a new file; till it's made, the lead-in), the
  oldest past 40 let go. ffmpeg 7's MPEG-4 encoder refuses concat's microsecond timebase: an `fps` after it.
- A stall is also the picture stuck while the sound runs the position on (`PreviewPlayer.unstall`: no new frame on the
  preview's view, `frameShown`, for `PICTURE_STALL_MS` within the clips; a very short first clip with an opening and a
  transition, on a Pixel: the playhead moved over a frozen black picture, the user, 2026-12-20): moved on to the next
  piece's start, as a position stall is.
- Play waits, greyed, till the preview has landed where the playhead is (`EditorState.previewReady`: the player READY
  after the last seek it was sent, `sentTo`; 3 s at most), so a quick pan and Play never plays from where it was. While
  the scrubbing player shows a drag, the preview follows whenever the finger rests 150 ms, so letting go there finds it
  ready. Lifting a finger slides it: the playhead's last 150 ms of movement, if under 12dp, is let go (it stays on a
  keyframe or edge it caught), and only a flick (300dp/s) glides on, along the clips with the
  gaps between them left out (`TimeMap(p, z, 0f)`): it carries straight on through cuts, where the drawn map's gaps held
  the time still and a run of jump cuts ate its speed (the user, 2026-12-17). Only the finger catches, on edges and keyframes.
- The export over the editor (`ExportProgress.kt`): everything centred, its progress a line round the card's own edge
  from the top, clockwise; it glides between ffmpeg's steps at the pace it's going (never back); getting ready, an arc
  goes round. It says what it's doing (`Job.preparing` before encoding: reading files, drawing photos and overlays,
  colours; `Job.doing` after: `exportStep`, the clip or transition at its progress with its overlays and where that is,
  then saving), so a hang says where it is (the user, 2026-12-17); one height whatever it says (the headline's slot, two
  lines for the step), the finished card the same. Saved while it was watched, it stays (`Exports.saved`), the line all the way round: Close (to the
  projects) and Open Video (`openSaved`: the phone's default app; with none, Android's list without mi. Edits, which
  takes videos in too). The top bar's Export (once Save, saving in one tap) and Settings' Export open the export menu.
- Scrubbing has its own player (`ScrubPlayer`: ExoPlayer in its scrubbing mode, silent), shown over the preview while
  `EditorState.scrubbing` (the playhead dragged, or gliding after) and the clip under the playhead has its copy: that clip
  with its look, mirroring and framing at that moment, the same effects. The preview's player isn't sent after every move
  meanwhile; it lands where the scrub stopped, and the scrub picture goes half a second later. A transition's blend shows
  once it has landed.
- Scrubbing with a clip, sound or overlay selected, its first moment and last frame hold the playhead for 24dp of the
  finger past them (`TimeMap.heldAt`, a tick as it lands), so it stops on its edge instead of running on into the next
  clip (the user, 2026-12-16); a keyframe right there wins.
- Files added (Add, an overlay) come in under the import screen (`ImportProgress`, `EditorState.importing`): copied in
  with their progress (`copyIn`'s, interrupted by Cancel), read, then added; no edits meanwhile (the user, 2026-12-17:
  editing while a long video came in lagged). Background ffmpeg work (preview copies, quick cuts: `Ffmpeg.run(background
  = true)`) takes two threads at a lower priority (`nice`), so the editor stays smooth while it runs.
- The timeline's ruler is pinned to the top of what's in view, however far down it's scrolled (`pinnedTop`: the whole
  scroll, so it never moves, over the ground), and the timeline has no overscroll: its stretch moved the ruler (the user,
  2026-12-20). A menu open on something selected scrolls its row to just under the ruler (in a panel that lifts the timeline;
  a spacer under the last row lets any row get there), and the panel may grow till only that row shows (`least`: its
  height, so a clip's room is more than a sound's). A trimmed edge dragged within 12dp of the playhead lands on it, a tick.
- A panel's handle is 32dp; pulling it brings the Pill's top down with the finger, its foot and tools staying put and the
  panel cut off from the top where it is (`LocalPanelPull`); past 64dp, or a
  flick, it closes, else it springs back (closing from where it was let go, never jumping back up first: the user, 2026-12-21;
  the next panel, or one it hands over to, opens whole).
- Moving a clip (hold, drag): the others spring to where they'd be with it dropped there, its landing place outlined
  (`dropIndex`). Any drag (a clip, a sound, an overlay, a handle, a region) held near the timeline's side scrolls it
  (`EDGE_SCROLL`, `scrollPx` added to the finger's place).
- Pausing never seeks: the scrub loop skips the seek to where playback stopped (one after every pause flushed the
  player, and the next Play waited for it to buffer); any other move, however small, seeks. Scrubbing pauses, and Play
  stops a timeline fling. The timeline's scrolling area keeps the main track in view.
- The preview pauses when the app stops (`LifecycleEventEffect(ON_STOP)`); the recorder stops and keeps its file.

## 4. Look
- Only the home bar's + is the vivid accent (`UiConfig.mainAction`, the icon's `#E83E8C` by default), shaped by the
  Corners setting (`RoundedCornerShape(ui.radius.dp)`: round, soft or square). Everything else
  uses the scheme's roles, tinted rather than neutral (mi-brand, 2026-11-26): settings icon circles
  `secondaryContainer`, heading and sub-page symbols `primary`, the tonal close buttons, the swipe-edit `primaryContainer`,
  an open Pill tool a `primaryContainer` circle, a screen's or panel's one main action a filled `primary` Button.
  No button is bare text (the user, 2026-12-17): `SoftButton` (tonal; the error's container for Delete and Cancel
  Export) everywhere a text button was, and a dialog's or card's main action filled in the accent (`DialogAction(main =)`);
  a notice's own Undo stays text on its dark pill.
  A dialog's or card's two buttons sit at its left and right edges, one alone at the end (`M3.kt`'s `EdgesOrEnd`, the
  export cards; the user, 2026-12-17: a departure from mi-brand's actions-at-the-end, to bring there once approved).
  Confirmation titles name the action ("Empty Recently Deleted?", "Delete Forever?"), never "Are you sure?". Permission
  asks say Not Now / Allow. Settings: one file per section (`ProjectsSettings.kt`, `DeletedSettings.kt`…).
- Android 8 (API 26–27) doesn't apply a variable font's axes as set, so there each weight is its own file
  (`res/font/gsf_*.ttf`, as mi. Weather's; `ui/common/Ui.kt`'s `gsf`, overlay text's `OverlayRender.typeface`).
- Look & Feel › App Icon (Dark or Light, every mi. app's): `AppIcon.kt`, as mi. Notes'. The home-screen entry is one of
  two `<activity-alias>`es (`AppIconDark`, `AppIconLight`; icons `mipmap/ic_launcher`, `ic_launcher_light`), both opening
  `LaunchActivity` (`Theme.NoDisplay`, never a visible theme, or the app seems to open twice), which hands on to
  `MainActivity` in its own task: Android closes the task an entry opened when that entry is turned off. `applyAppIcon` (run off the main thread whenever the setting changes, Reset and Restore too)
  turns the picked one on first and republishes the New Edit shortcut. Never give `MainActivity` a LAUNCHER filter.
- A slider (`LookSlider`, every one in both editors) is one line (its thumb held at the track's ends; a value past them, a pinch's, shows in its number), its name, track and value (the user, 2026-12-15:
  panels took the room the photo needed to be edited); it snaps to its default with a tick (`default`), and its value
  tapped is typed in (`ValueEntry`, a dialog: the user, 2026-12-15, tried a bar over the keyboard and went back; whatever it
  shows, "120%", "1.5×", worked back by halving, `valueFor`). Every slider anywhere has the same round thumb on a 6dp rail (Settings' and
  the Gallery's Material ones through `SliderThumb`/`SliderTrack`, the EQ faders too). A panel's
  grip is 32dp. Explanations are an ⓘ (`InfoButton`, `PanelHeader(info =)`), not lines under a setting. Sound (the Pill's, once Volume; a clip's, a sound's, a video over the video's) is the volume on
  top, then its effects laid out as Adjust's looks (`SoundPanel`, the user, 2026-12-16): the groups as chips, square tiles,
  several effects at once (`SoundFx.mix`: each one's amount; picked one filled, those on ringed, as the photo
  editor's settings; the user, 2026-12-17), each with its Amount (scaling its settings in `resolved`: EQ and levels
  added, the rest the most any asks), or its own sliders (`SoundPreset.controls`: Pitch from the middle, Wobble's Amount and Frequency, Bass and Treble from the
  middle); no EQ faders. Effects no longer offered (High, Deep, Louder, Quieter…) stay in `RETIRED_PRESETS` so old
  projects play as they did, and the panel shows one folded into today's as that one, sounding the same (`upgraded`: a
  wobble applied before an update showed as nothing, the user, 2026-12-16). Retiring or renaming an effect needs both. A panel may cover the whole preview rather than scroll (`panelMax`), never the time, the
  transport and the timeline's least (`TIMELINE_LEAST`, 72dp: the ruler and a lane). A selection's effects are in Sound, not a separate Effects (the audio editor's whole sound keeps
  Effects); its Fade In and Fade Out are two more tiles in Boost & Cut (`SoundFades`: the sound's alone; the preview plays
  them, `fades`), no Fades tool and no rows of their own.
  The Pill is the same for the same kind of thing (the user, 2026-12-17, 2026-12-19): a video clip Split, Speed, Adjust,
  Sound, More; a photo clip Split, Edit, More; a sound Split, Speed, Edit (the audio editor), Sound, More; anything over
  the video Split, what makes it (a video's Speed, Adjust and Sound, a photo's or text's Edit, a sticker's Sticker),
  Style (a video's in its Adjust instead), More. An overlay's Style has its size, turn, opacity (a picture's green screen, a video's Crop); its More only
  Trim Start, Trim End, Duplicate and Mask; Forward and Backward went: an overlay held and dragged up or down a row
  changes its stacking, row by row as they show (`placeOverlay`: what's in its way to a free row; past the bottom, under them all).
  Transitions are bubbles on the timeline (the user, 2026-12-19: "little transition bubbles on either side" of a clip):
  one in each gap between clips (a join, `Selection.Join`), one just before the first clip and after the last, as far out as
  a join's (half a gap; always shown). A selected clip's or overlay's bubbles fade away (a join's while either clip beside it
  is selected, `joinAlpha`; untappable while faded) and come back when it's let go, so its edges are easy to grab (a
  finger 16dp inside an edge or 8dp past its handle takes it, before any bubble; the user, 2026-12-19: far out they
  looked bad, over the handles they were in the way, sliding aside looked odd; moving up or down would land on the
  overlay rows, keyframes or sound lanes), and at an overlay's start and end (always, but none where another overlay on its row sits: back to back,
  as captions are, they covered the next one's words; a tap on an overlay's own bar beats a bubble at its edge)
  (`endBubbles`, `Selection.Edge`). Tapped, the Transition panel: its kind and Length. The video's ends are its opening
  from black (`Project.opening`) and closing to black (`Project.closing`; `clipEdge`, `setClipEdge`, `edgeIn`: held to
  the clip's length, half each on a lone clip): the export xfades with a black `color` source over the clip's own time
  (the length never changes), the preview's `TransitionSide` blends with black (`TransitionEdge`, `uBlack`). An
  overlay's In and Out (its old Animate) are `animIn`/`animOut` with their own lengths (`animInMs`, `animOutMs`).
  No button bounces (the user, 2026-12-19: "remove the bounce from the button presses"): no press scale, no pop. More is two rows (`ActionStrip(rows = 2)`); what can't be done now is dimmed (Move Left at the start). Add
  has no Text, Voiceover or Record (the Pill's). Export covers the editor (`Room.OVER`) with all the room under the top
  bar, never scrolled. A video's Adjust has no Auto (the user, 2026-12-16: didn't like how it looked); the photo editor keeps it. A dialog opened from inside a
  panel is `WindowModal` (a window of its own: a ModalFrame there is clipped to the Pill). Panels name the kind of thing
  ("Clip", "Sound"), never a file's name; the timeline shows no names either (sounds their waveform, a picture-in-picture
  its picture, text its words).
- The video editor's preview never goes below 30% of the screen (at least 220dp); a panel taller than the room left
  covers the timeline instead (`LocalPanelMax`, `contentFloor`: menus needn't keep every layer in view, the user,
  2026-12-15). Undo and redo sit left of the time over the timeline, always (dimmed when there's nothing), Fit at its right (the
  user, 2026-12-15: not in the top bar, not on the Pill). Adjust (or an overlay's Style,
  Mask) opened with the playhead outside what's selected moves it in, so the preview shows what's changing.
- Panels stay short and show all of themselves (the user, 2026-12-09): nothing in a menu scrolls up and down (a panel
  that does looks finished when it isn't); rows of choices scroll sideways (looks, `ActionStrip`'s icon tiles, chips,
  `Swatches`), as every panel's do. A 44dp header, one slider at a time in Adjust (a row of its settings over it), and a
  surface a step above the editor's (`surfaceContainerHigh`, a hairline on top) so a panel reads as its own layer. The
  editor makes room as `roomFor` says (`Room`, the user, 2026-12-15): OVER (Add, Record, Adjust, Settings: the panel covers
  the bottom, nothing behind moves), TIMELINE (Speed, Volume, More, Transition: nothing shrinks; the time, transport and timeline are
  lifted over the preview just enough that the selected row, `TimelineView.onSelectedRow`, sits above the panel), FIT
  (the rest: the editor shrinks above it; Export and the overlay looks tools slide the timeline away so the preview
  stays). A panel closing keeps its room till the Pill is back to its size (nothing behind moves as it goes); the
  Pill's resting size is the least it's measured with nothing open (`restPx`: read as it shrank, it moved everything). With a
  panel open a tap never deselects (the panel stays, what's behind stays usable). The recorder is a menu
  like the others: another one opened replaces it. A row's "None"/"Off" choice is set apart by `NoneDivider` (Chips and ActionStrip do it).
- Under the time over the timeline, small, the selected clip's, sound's or overlay's length to the hundredth ("2.43 s",
  `spanLength`; the user, 2026-12-20), laid over the room below the time (offset, not in the layout): nothing moves.
- Projects are read one by one (`projects/Upgrade.kt`'s `readProjects`, the projects file and a backup alike): one this
  version can't read (a newer one's) is kept as it was and written back untouched, never hiding the rest; each is
  brought up to today's (`upgraded`): a 0.1.0 project (no key past 0.1.0's) has its sounds moved with the clips once
  transitions are centred (`withCentredTransitions`), the first version's colour sliders become the look they show as
  (`withLooks`, the export too), every item its own id and keyframes in order (`withOwnIds`). The audit, 2026-12-20.
- Older projects keep working: `FormatCompatTest` holds a project saved in each earlier shape (`yesterday`: before
  2026-12-20) that must open, repair, edit and export as before; a change to a rule or a limit adds to it. Every change
  has a unit test that fails without it (the user, 2026-12-20); logic in a gesture or a panel lives in a pure function
  (`keptZoomed`/`keptPanned` for crop mode, `turnTrack`, `placeClipAt`) so it can be.
- A clip's framing is edited from how it shows (`placeClipAt`: a smooth join's borrowed curve included), never from
  its own keyframes alone: on a joined clip, Zoom wrote the turn its own curve had and the Turn slider jumped.
- Nothing is made shorter than `MIN_CLIP_MS` (a quarter second, about 8 frames; overlays the same): trims, splits and
  speed-ups (`setSpeed` caps the speed by it) all stop there (the user, 2026-12-20; it was 0.1 s, and speed went past it). Repair takes out only what's
  under `GONE_MS` (0.1 s, the old least), so an older project's short clips stay.
- The editor's top bar says what the project is under its name (`projectFacts`: "0:42 · 12 clips · 2 sounds · 9:16"),
  or that its preview copies are being made.
- The editor Pill's tools have a word under each (`PillTool.caption`; screen readers hear the full `label`). A clip's,
  sound's or overlay's More panel has Delete in its header, always in reach; sounds have Duplicate too. The video
  editor's timeline starts as small as it goes (the preview gets the room); a panel opening takes the timeline's unused
  room before the preview's.
- The audio editor is the video editor's sound (the user, 2026-12-20): crossfades at its joins (the join's Pill tool and
  panel say Crossfade; the preview plays its sound from the two tracks that take turns, `soundPieces`, the first padded
  to the edit's end), pitch, volume keyframes, and layers: Add › Audio Layer puts a sound on a lane under the main track
  (`addAudio`), held and dragged between lanes, mixed in the preview and the export, drawn in `WaveOverview` too; a
  layer's Pill is a clip's (no Edit: it's in the audio editor). Its main track is a fixed height at the top
  (`audioMainHeight`: room for the keyframe strip and two layers, more scroll under the pinned ruler), so a first
  keyframe never moves it (a first layer makes it a little shorter, to show it). Its level meter is a bar alone, no
  words, green, yellow (past `METER_YELLOW_DB`, -18) and red (past `METER_RED_DB`, -6) along its length (`levelAt`: the
  mix's loudness over 100 ms centred on the playhead, so a spike shows as it's heard (300 ms behind it lagged), every
  sound at its volume, keyframes and fades, from the waveforms' 10 ms peaks averaged as power; it falls back quickly):
  the loudest sample of 50 ms read near the top for any phone recording (the user, 2026-12-20). Its scale squeezes the
  quiet end (`METER_SCALE`, IEC 60268-18's kind: a phone's hiss at -40 dB near the bottom), and paused it reads nothing.
  Its panels make room as the video's do (`roomFor`, the user, 2026-12-20): Add, Record, Settings, Export slide over it,
  nothing moving; Speed, Sound, More, Crossfade lift its time, meter, transport and timeline over the overview on a
  spring, so what's selected sits above the panel; squeezed by every panel, it moved rigidly. Its Pill has no whole-sound
  Effects (each clip's and layer's Sound has them, the user, 2026-12-20); a project with some from before keeps the tool.
  Also as the video's (the consistency pass, 2026-12-20): a divider on its time bar (dragged, the overview and timeline
  share the room; `audioOverviewDp`), the selected row scrolled under the ruler in a panel that lifts it, a layer's Dip Under Speech (under the main track), the Crossfade panel's None and Crossfade
  as tiles, a region's Pill Split first with no Play. What stays its own: hold on the main track selects a region (a
  video's reorders; More's Move Left and Right do it in both), no opening or closing bubbles (no picture: a clip's fades).
  The audit of these changes (2026-12-20): an audio clip with no sound plays from the two sound tracks (an item taking
  out picture and sound crashed the editor; Relink never makes one); a video's sound opened in the audio editor offers
  no crossfades or keyframes (`EditorState.forSound`: its pieces go back as sounds, which hold neither); an audio project
  of layers alone exports over silence; a dipped sound's key is padded (`apad`), so it plays on past the clips; the
  overview's saved height is held to the room (`overviewHeight`); the main track's height takes no account of layers, so
  a drag onto a new lane never moves it; region, sound and overlay trims go through the time map; no flick to delete in
  the audio editor (its tall track sits in a scroll: any drag up or down on the selected clip, to scroll, deleted it;
  More's Delete there), a video's needs half the distance as well as speed (`flickDeletes`); the lift for a panel is worked out and
  animated outside composition (`liftOnSpring`, `liftPx`), the overview's waveforms recorded once per edit, the meter
  read only as it's drawn (with each sound's Louder or Quieter); Detach Sound waits while the volume changes over keyframes
  and otherwise takes the volume that plays (`volumeAt`, every keyframe holds one). The second pass: a trimmed sound's
  or overlay's end is measured from the side of a cut's gap it's drawn on (`trimDelta`); a trimmed edge snaps to the
  playhead in time, not on screen (`edgeSnap`: a cut's gap draws one moment 22dp wide); the room under the timeline's rows that lets the bottom one come
  up under the ruler shrinks with the scroll after a panel closes (`roomUnder`), never taken away at once; an audio
  project with no sound in its clips plays a silent track as long as the edit; `keptSelection` (pure) clears an overlay's
  gone bubble rather than moving it onto the video's opening; one export check for the top bar and the menu
  (`exportBlocker`, `openExport`).
- The photo editor is laid out as the others (the user, 2026-12-20): the top bar back, the name over its facts
  (`photoFacts`: "4032×3024 · 2 spot edits") and Export, no ⋮; under the photo a row with undo and redo at the left and
  Compare at the right (as the other editors' time row: in the header they took too much room); the Pill AI · Adjust ·
  Crop · Spot Edits · Settings (over a video, Done). AI holds the tools that run a model on the photo, a square tile each
  (`SquareTile`, as the looks' and sounds'), none picked at first (`AiPage`, `aiPages`: a photo project's Erase, Isolate, Enhance,
  Fill Border; a photo on a video's timeline Erase; one over the video none). Erase turns the Pill into an erase bar, as
  other photo editors' (`eraseTools`, drawn by `EraseBar` in place of the Pill's tool row: `EditorPill(bar =)`): the
  brush's size over Close pinned at the left, Find Objects (the default) or Paint Only right in the middle, and pinned at
  the right Done, which is Erase once something's marked (a Pill tool in the accent's lighter fill, `PillTool.filled`,
  set apart from an open tool's darker one) and Done again once it's erased; Close and the last in slots of one width
  (`ERASE_SLOT`), so the modes stay centred and nothing moves as Done and Erase change places; erasing goes on till Close or Done, the Pill
  small so the photo's big to paint on. Find Objects (Erase's and Isolate's, `Segmenter.find`): each stroke adds to what's marked, looked at on its own and
  added to what was found (`Marking`, `previous`), never starting it afresh; while marking, Undo and Redo go a stroke at a
  time (`MarkHistory`, `EditorState.steps`: the editor's Undo takes a tool's steps first). A tap or a
  loop is Select Subject's own answer, the whole thing wherever it reaches (the user, 2026-12-20: Spot Edits' was far
  better; cut down to the loop, what poked out of it was half erased); brushed over, only what the brush reaches.
  Isolate (`Retouch.isolate`) is the erase bar with its action Isolate: what's marked kept, the rest see-through (a
  PNG `Clip.base` points at, the model's soft edge), cropped round it (`keptCrop`, a crop: spot edits stay put), one
  undo; Erase keeps a picture's see-through parts, and a JPEG export puts white behind them. Spot Edits has no presets
  (Darken Sky and the like went, the user, 2026-12-20): Select Subject, Select Background, Gradient, Oval, Brush. Marking
  is in the accent (`cs.primary`), never red, and the AI's apart from the spot edits' (the user, 2026-12-20): Erase's and
  Isolate's an outline round what's marked over a very faint fill (`markPixels`, `MaskOverlay(ai =)`), the stroke being
  drawn solid with a soft glow, kept to the photo; a spot edit a plainer tint (`SPOT_TINT`). A tap marks too (Find
  Objects takes the whole thing). While a model works, its animation covers all of the photo that shows (zoomed in,
  past the view's sides and behind the Pill, as `ZoomedClip` draws it) and its pill (what, Cancel) sits at the foot of
  the view at its own size, never inside the photo (the user, 2026-12-20). A Pill tool dims with one `graphicsLayer`
  whose alpha changes: `Modifier.alpha(1f)` drops its layer, and Erase, dimmed while Find Objects ran, lost its fill. Enhance's button says Enhanced on its own output (`Retouch.isEnhanced`; an Erase
  or Fill of it keeps the mark, `carried`, or Enhance ran over its own output after them). Fill Border shows the photo in
  its frame to pinch out (as Crop's Border) with the shapes and the button. Select Subject and Background stay Spot
  Edits' (in AI they moved you there). A spot edit is placed or painted with the Pill small too (the user, 2026-12-20: in
  the panel its brush and hints left the photo tiny): added, or its pencil tapped, the Pill is `spotTools` in `ModeBar`
  (Erase's bar, any number of modes): Close, Add or Remove (the brush on the selection; not Paint and Erase, which read as
  the AI's Erase) or Invert (a shape), Done, with only the brush's
  size and softness (an oval's Feather) over it; Done opens the panel with its look; choosing a new one shows only the
  choices; the first time Spot Edits opens on an install, a note says it's an advanced part most won't need, still
  being made easier (`SPOT_EDITS_NOTE`, once: Settings' `spotEditsNoted`, kept through Reset). Revert to Original (Settings, `revertPhoto`, `asOriginal`: one undo) takes every edit and AI result away:
  the photo's own file (`Clip.uri`) is never changed, and the editor's history goes when it closes. The cleaner keeps
  what the open editor's undo history points at (`EditorState.historyUris`), and an AI result is written hidden and
  renamed once whole (`Retouch.save`; an empty one was kept as the picture and the photo never showed); a half-written
  one goes at the next clean (`cleanable`). Hardly any words: the tiles and the buttons say it. Adjust is a video's Adjust with every section: Auto pinned, then Looks first
  (`PhotoAdjust`), Reset in its header. Settings is the project's menu as a panel in the Pill (`ProjectMenuContent`,
  compact), as the other editors'. Every panel has its header (AI, Adjust, Crop, Spot Edits, Export).
- Crop is Google Photos' (the user, 2026-12-20): the ratios the whole width (no Reset: Undo), then a square tile each
  for Straighten, Rotate, Perspective, Mirror and Flip (top to bottom, the user, 2026-12-20; one that's changed the
  photo ringed, Mirror's and Flip's as seen, `mirroredAsSeen`, `upsideDownAsSeen`; they scroll sideways). Rotate,
  Mirror and Flip act at once (`rotatedClockwise`, `flippedAsSeen`, `flippedVerticallyAsSeen`: the kept part and the
  perspective turn and mirror with it; a photo turned a quarter flips its other flag). Straighten and
  Perspective (`CropMode`) turn the Pill into a bar with X and ✓ pinned at its ends: Straighten's a slider alone
  (`StraightenBar`, no name or number; the Pill's swipes off over it, `EditorPill(sliderBar =)`, or they took the drag),
  Perspective's Cancel, Reset, Done with a handle at each corner of the photo (`PerspectiveOverlay`, `movedCorner`: on
  the photo, and convex, every corner under 170°, `convexCorners`; past 180° the picture folded in on itself). A mode's changes are one gesture: ✓ ends it as one undo, X sets the crop back first.
  Perspective is `Crop.keystone` (the turned picture's four corners, drawn out to the whole of it by
  `cropMatrix`'s `setPolyToPoly`, before straightening and cutting): every place that draws a photo's crop has it.
- The photo editor audit (2026-12-20), what stays: a stroke is laid onto the strokes there as it began (`withStroke`:
  the first move came before the mask was drawn again, and each new stroke took the one before away); a busy flag is
  cleared however its job ends (`AiWork.whileBusy`: Cancel's CancellationException left Erase greyed for good); each
  `AiWork.run` clears only itself (a token), and every AI start checks `AiWork.clip` (Select Subject too, Enhance and
  Fill again after a download); a crop mode's X is `EditorState.cancelGesture` (the gesture undone, nothing to undo);
  leaving the editor ends any gesture (an Erase or Isolate already running carries on and lands as an edit, in the saved project or the editor gone back to, as Enhance and Fill do; Cancel stops it); Export ends a mode first; a straightened crop is cut from the straightened whole
  photo, as the frame shows it (`cropMatrix`); an export reads the photo large enough that its crop reaches the size its
  chip says (`exportReadEdge`, `photoExportSize`); a chosen ratio holds when the photo can't follow (`draggedCrop`);
  Rotate turns the ratio chip (`turnedRatio`); Enhance keeps an isolated photo see-through, Fill Border refuses one
  (`Retouch.seeThrough`); the white copy under a JPEG is only for real transparency, inside the out-of-memory guard;
  the marking's colour is drawn one at a time, the newest next; model checks off the main thread; Fill Border on the
  graphics chip where it's proven; stale graphics-chip copies cleaned at launch; screen readers can nudge the crop
  frame, the perspective corners and a gradient or oval (`nudgedCrop`, `nudgedCorner`, `nudgedMask`), hear the AI's
  status, and press Compare.
- The changes audit after it (2026-12-20), what stays: what Find Objects found is forgotten only once a run is done
  with it (Back, Export or a swipe mid-erase took it away); Fill Border's see-through check runs inside its `AiWork.run`
  (a second tap waits); its graphics-chip model is opened inside the guard that closes it; Enhance keeps transparency
  only when a pixel is see-through (`seeThroughPixels`); a crop mode's X also sets back what an ended gesture left
  (`cropAtOpen`); the ratio chip follows the photo's turn however it's turned (Undo and Redo too); a tap while marking
  counts at once (no double tap there: it held every tap back; two fingers zoom); Redo brings back whatever was undone
  last, a tool's step or the photo's (`EditorState.undoneFrom`), and a tool's new step clears the photo's Redo
  (`clearRedo`); a Pill tool's action fill is `PillTool.filled`, not `on` (read as selected), dimmed with it; tiles are
  buttons to a screen reader, Crop's saying "changed"; only the AI's label is a live region, not its percentage; panels
  that show the playhead's value read it through `derivedStateOf` (they rebuilt at every frame of playback); the
  cleaner and a copy starting take turns (`MediaFiles.startUnpacking`); a restored backup keeps `spotEditsNoted`; the
  privacy pages' model sizes are checked against models.json by a test.
- The usability audit (2026-12-21), what stays: portrait only (the manifest's `screenOrientation`; the user: the editors
  aren't laid out sideways, "not support it"; Rotate Screen went, its field kept for old settings); the recorder's
  Discard is in the error colours and sets the take aside behind "Recording discarded · Undo" (`discardedTake`: it sat
  where Close was), no ticks on its plain taps; the microphone turned down for good opens the app's settings, as the
  Gallery's access does (`MediaFiles.answeredUnasked`, `openAppSettings`); the Export panel's button over another
  project's export says Cancel Export; deleting for good says the copies and recordings go (`GONE_FOR_GOOD_MEDIA`); empty
  pages say why under a chip and point at + (`homeEmpty`, `galleryEmpty`, `EmptyState(hint =)`); a sheet's ⋮ menu takes
  Back first; your own look has a Delete tile while chosen; a Repair from the home page has Undo; tiles that are on are
  ringed and `selected` (ActionStrip); titles are headings (`asHeading`); slider names wrap and widen with the text
  size; Erase's and Isolate's marking is described as a brush, with "Mark what's in the middle" for screen readers
  (`maskSpoken`, `tapMark`); the AI sweep holds still with Remove animations (`aiSweep`); the Pill's spoken Back says
  where it goes (`backLabel`); a dialog's one main action is filled. `UsabilityAuditTest` (Compose's test rule under
  Robolectric) checks each, and copy in the maker's voice never says we, us or our.
- The second structure audit (2026-12-21), what stays: the Gallery viewer's state is its own (`gallery/ViewerState`, held as
  `vm.gallery`, as the Converter's `vm.convert`), an editor's or the viewer's Pill a `PillPlace`; the editor's growing is one
  rule (`grownAt`: drawn by `grownFrom`, followed by `opennessFor`, tested as the viewer's `viewerOpennessFor` is); the
  editor's and viewer's layers share `LandingCopy` and `PillMorph`; `shortDate` is with the clocks (`ProjectRules`, a
  `now`); one New Folder dialog (`askNewFolder`) and one default name (a blank one is the next "Folder N"); one
  keyframe-times rule (`keyMoments` reads `allKeyMoments`) and one overlay-rows rule (`overlayRows`); one off-thread save
  (`saveProjectsNow`, its thread returned); size caps with the other file helpers (`data/Store.kt`'s `readCapped`,
  `copyCapped`); installing an update is `Updater`'s (`handOver`, `onResumed`), the network `Updates`'; where an export
  goes and its date are tested rules (`destinationFor`, `exportDateOf`); the preview rebuilds exactly when its
  `PreviewKey` changes; cards and tiles keep their places one way (`placedIn`, `windowBounds`); the Gallery's delete is
  `gallery/`'s (`rememberGalleryDelete`, `rememberPendingDelete`); the timeline drops pictures by `thumbsToDrop`; a
  photo overlay's write-back is `withOverlayPhotoEdited`. Tests share `mainSrc`, reset shared state after each, and
  wait on threads rather than sleeping. `StructureAudit2Test`.
- The changes audit (2026-12-22), what stays: after a delete the viewer goes on from the photo showing (`afterDelete`
  reads `viewingUri`); a swipe down on the Pill while recording does nothing, so the recorder springs back whole
  (`swipeDownFor`); an editor inside the video's that kept its edits as the app was left saves the video again on Done
  (`KeptAway`), so an edit undone after coming back stays undone. Fix rounds now take only what a person would notice;
  Lows are logged in `plans/audit-log.md`, not fixed (the user, 2026-12-22: each round's fixes were feeding the next).
- The second usability audit (2026-12-21), what stays: the Gallery's viewer is a pane screen readers hear open (its
  name), the picture's tap is a named action (Show or hide the controls), a photo or video it can't show says so
  (`CantShow`), its top bar sits on a gradient and its seek row on a capsule (white words readable over any picture),
  the seek bar says its time, a tile says what and when (`tileSpoken`), Info's labels widen with the text; Delete moves
  to the phone's trash on Android 11+ (`createTrashRequest`, restorable for 30 days; `Gallery.deletedNotice`) and the
  viewer goes on to the next one (`viewedAfterDelete`); an update's download says so for as long as it takes
  (`Notices.working`), is never started twice, and "Update downloaded" comes before an installer opened on return;
  moving a project says where (`movedNotice`), folder chips count their projects (`folderCounts`), Move to Folder's
  rows are radio buttons and the folder's card keeps its folder as it fades; ⋮'s Folders and View are the projects
  page's alone; a suggested name is selected so typing replaces it (`ClearableField(selectAll =)`); hints name "the
  menu", never "⋮", and a narrowed search says so; the export card's headlines shrink to fit and are headings
  (`Txt(shrinkTo =)`); the Pill's tools are "selected" only when on, capped at their slot, carry the Pill's swipes as
  actions (`LocalPillActions`), and the stand-in Pill's are a picture only; a Pill panel's handle closes it with a tap,
  the top bar's Export closes Export, a swipe down on the Pill follows the finger; panels are announced (`paneTitle`);
  action tiles widen with the text; Warp Audio is a switch; spoken names are Title Case. `UsabilityAudit2Test`.
- The structure audit (2026-12-21), what stays: each rule in one place, tested: Fill Border's room (`fillRoom`), a
  spot edit's strength at a pixel (`maskStrength`), the timeline's rows in dp and px (`TimelineRows`, layout, gestures
  and drawing), where an overlay or a sound goes moved a row or lane (`overlayRowTarget`, `laneTarget`: the drag and
  the screen reader alike), whether an AI result still applies (`aiResultApplies`; Erase and Isolate run on the app's
  scope as Enhance and Fill do, `EditsViewModel.retouch`, so leaving the editor never drops one), what Reset keeps
  (`Settings.reset`), a model being up to date (`AiModel.upToDate`), the panel left open after a selection
  (`toolAfterSelection`), the crop's ratio (`withRatio`, beside the other crop rules), sound codecs for Export and the
  Converter (`audioCodecArgs`), the preview copies' and quick cuts' encoding (`PREVIEW_ENCODE`, the export's `RATE` and
  `sec`), an error's words without paths (`logic.withoutPaths`), sizes by the phone (`Formatter.formatShortFileSize`);
  old Adjust sliders become a look only as a project is read (`withLooks`), nowhere else; the walkthrough uses the
  app's `MorphingPill`. `StructureAuditTest`.
- The ponytail audit (2026-12-21), what stays: one piece each for what was pasted twice: the panel lift
  (`rememberRowLift`, both editors), waveform loading (`rememberWaves`), the export and import cards (`card`,
  `edgeRing`), a frame saved as a photo (`frameFile`), a clip's file time at a moment (`clipKeyTime`, everywhere), the
  selected item's span (`selectedSpan`), a fade's gains (`fadeGains`), a video overlay's sound in the export
  (`mixOverlaySound`, `Overlay.heard`), a picture on white for JPEG (`Bitmap.onWhite`), the box round what's marked
  (`Retouch.alphaBox`), Fill Border drawn by `PhotoRender.placed`/`framed(fill = false)`, a side sheet's open rule
  (`sheetOpens`, the walkthrough's too), the cleaner's damaged-store check (`storeDamaged`). Settings has no
  `rotateScreen` (unknown keys are ignored as a backup is read).
- The bugs audit (2026-12-21), what stays: nothing is saved on leaving the app before everything's loaded (`saveNow`
  waits for `ready`: left during the splash, an empty list was written over the projects and the cleaner deleted every
  recording); each export run has its own working folder (`Exports.runDir`), clears only its own job (`Exports.ended`)
  and stops the service only if it's the newest, so a cancelled run winding down never breaks the next; an editor opened
  inside the video's (a photo over it, a sound) keeps its edits in the store as the app is left (`keepWhileAway`); Delete
  After Export is written at once; a cancelled first graphics-chip check gives no verdict (`gpuVerdict`); Find Objects
  waits for the photo being read (`awaitValue`) and its found mask stays while an AI run goes on (`mayForgetFound`);
  `panAreas` is read leniently (`PanAreas`: a newer version's place left out, never the whole settings file); a backup
  carries projects this version can't read, and their media (`dataJson`, `fileLinks`); a copy given up on rebuilds the
  preview (`waiting`); a late add goes to the editor open on that project now (`addTarget`); the Gallery's delete and the
  photo's Save as keep what they asked through the screen being made again (`rememberSaveable`, `PhotoOptionsSaver`); an
  update downloaded while the app's away goes to the installer once it's back (`Updates.handOver`, `onResumed`).
  `BugsAuditTest`.
- The second speed audit (2026-12-21), what stays: the timeline's keyframe times worked out once per project
  (`allKeyMoments`), one diamond moved to each on screen, one path reused for every item drawn (`scratch`,
  `roundRectPath`), its labels from memory (`clockLabel`, `speedLabel`), overlay rows and lanes grouped once per change,
  and pictures of files no longer used let go (`thumbsInUse`); closing a project stops its preview copies and quick cuts
  (`Proxies.stop`, `QuickCuts.stop`; the copy being made is cancelled too) and their file checks run off the main thread;
  a Select Subject mask is read once (`PhotoRender.foundMask`); the home page under an open editor or viewer draws no
  covers (`LocalCoverHold`) and pans no names (`homeCovered`); the closed editor's and viewer's layout and tools are let
  go (`forgetEditorLayout`, `forgetViewerLayout`); tiles and cards keep their layout and are measured when wanted
  (`galleryBounds()`, `cardBounds()`); Photo Tools' rows are read off the main thread (`modelRow`); a Pill opened over
  another's reads its morph where it's drawn; Android 8.0's full-size frames are let go once scaled; the Gallery's list
  goes when the app's out of sight. `SpeedAudit2Test`.
- Motion (the ux-motion review, 2026-12-21): every duration through `Motion.enter`/`exit` (they take a `delay`) or a
  spring; Settings goes back a level faster than it goes in; a found setting's flash is brief (150 in, 300 held, 400
  out); the walkthrough's fingertip eases and pauses rather than moving at one speed. Remove animations needs nothing of
  ours beyond the endless ones (`ReducedMotion`): Compose scales every animation by Android's own setting.
- The Gallery's viewer is shaped as an editor (the user, 2026-12-21): only the picture grows out of its tile and shrinks
  back into the tile of the one showing (`landingAt`: scaled to cover the tile and cut to it, its corners the tile's;
  the top bar fades by `barsIn`, the black behind with the swipe; the user: the whole screen flying back, its name bar
  too, looked wrong), the pager's other pages empty while it moves (a video's TextureView isn't cut by the clip); a swipe up moves the picture's
  bottom with the finger (`viewerOpennessFor`); paged to one off the grid's screen, the grid scrolls to it, and a tile
  scrolled away is forgotten (`galleryPlaces`), so it never lands on another; its tile copy landing, and
  its Pill (`EditorPill` with no `EditorState`: no undo, `backTo` "Back to the gallery") turns into the home bar's on
  the way (`MorphingPill`, `vm.viewerPill`, `viewerTools`). Pill: Info (a panel in the Pill, as the editors'), Edit
  (an editor growing out of the tile), New Video, Delete; a swipe up takes it home with the finger, down puts Info away.
  A Pill that's hidden while the morphing one stands in takes no touches (a drag there
  as it closed stopped the close and left it on screen for good; the editors' too). A tap on the picture hides the bars, the Pill and a video's controls (`videoControlsShown`: they also step aside for
  Info). The home bar and edge buttons hide by `vm.outOfHome()` (an editor or the viewer). Tiles report their place
  (`vm.galleryPlaces`, read by `galleryBounds()`); empty files (0 bytes) aren't listed, and a tile Android can't thumbnail is read here.
- Folders (the user, 2026-12-21, as mi. Notes'): `Folder` (id, name) kept in `ProjectsStore.folders` (its own file,
  `folders`, in the backup too), a project's `folder` (none: All Projects only). The projects page's chip row is the
  folders (All Projects, each folder held for Rename or Delete Folder, + New Folder); its title names the folder
  showing; Video/Audio/Photo is ⋮'s Show. A project's menu has Move to Folder; a new project is made in the folder
  showing; deleting a folder keeps its projects, with Undo (`FolderGone`); moving one isn't an edit (keeps its place),
  and a project's folder is the store's (`ProjectsStore.save` keeps it: moved from the open editor's menu, its next edit
  put it back, the audit 2026-12-21). No two folders share a name (`folderName`, typed, renamed or restored: "Trip 2");
  a new one is offered the first free "Folder N" (`newFolderName`). Show's empty page says how to see the rest.
- Compare (held, or the photo held) shows the original: the photo's own file (`Clip.uri`, never changed), whatever's
  been done (an AI result, colour, crop, spot edits; the user, 2026-12-20: it showed the edited picture without its
  colour), zoomed as the photo is when they're the same shape (`sameShape`), else whole.
- Zoomed in, the photo editor draws the part on screen at the photo's own resolution (`PhotoRender.renderPart`, every
  position-based step measured against the whole photo), drafts included: no soft whole-photo draft over it.
- The photo is edge to edge (as wide as the screen, unless too tall); Crop and Spot Edits bring it 20dp in, so their
  handles and brush aren't taken for the system's back swipe. Anything drawn over a zoomed photo (a mask's tint) is drawn
  at the zoomed frame in a Canvas: a layout `size` is capped at its parent's, which shrank and moved it.
- Opening and closing a project is mi. Notes' note: `App`'s one value `grow` (0 in its card, 1 the screen) lays the
  editor out scaled from its card's picture (`vm.cardBounds()`, live: an edited project moves up the list) to the screen,
  its content giving way to the card's ground and a copy of the card fading in as it lands (composed only while it
  lands: left at rest, see-through, it took the back arrow's taps). A swipe up on the Pill drives `grow` with the finger
  (`opennessFor`). The real Pills (the bar's and the editor's) hide while it moves; `MorphingPill` goes between the
  editor's Pill at rest (measured against the unscaled page, `pillAtRest`: never riding the shrinking editor) and the
  bar's. An editor over the video editor slides its content in (`NESTED_IN`) while its Pill fades in over that one's in
  the same place (`EditorPill.fromHome = false`), and lifts away with a swipe up (`closingLift`). A value a spring
  carries past its end never reaches a shape: a negative corner throws (a Pixel crash, 2026-12-14).
- The editor Pill is as wide as its tools (80dp each, the whole width for five or six and for a panel, at once for a panel; it glides
  between, the user, 2026-12-19), at most 6 tools (six, a video overlay's, share the width: `crowded`). When its set
  changes (`ToolRow`), a tool in both glides to its new place, a new one grows in where it goes (from 60%, fading in),
  one that's gone shrinks away where it was (worked out as it's composed: a frame later left a blank Pill; a going one does nothing
  and isn't read out: its tap ran the last selection's action); Play to
  Pause just changes. The Pill that turns into the home bar's and back lays its tools out the same way
  (`ToolRowAtRest`): spread evenly, they jumped a few dp at the handover. Places are measured from the Pill's middle, not as shares of its width (a staying tool drifted as
  the width glided), and the tools and the width share one spring, no overshoot, about 0.4 s (`toolMotion`); 28dp in 52dp round buttons. Its swipes (right undo, left redo, up
  back to the projects) are in `EditorPill.kt`; every editor panel is an `EditorPanel` (bottom panel, as mi. Notes'). The editor's
  content grows from the tapped card while the Pill morphs out of the home bar's (above); one Pill on screen.
- `TimelineView` inside the video's scrolling area: it consumes nothing until it knows what a drag is, and leaves
  vertical drags (not flicking a selected clip) to the scroll; taps it handles are consumed (the editor deselects on the
  rest). Timeline thumbnails are per file, over all of it (`thumbTimes`): trims never decode again. Project covers are kept in memory
  and on disk (`cache/covers/`, `MediaFiles.cover`), so the home page shows them at once after a restart. What's selected
  on the timeline is drawn square-cornered so its trim handles join it flush.
- Every timeline gesture has a button too (More: Trim to Playhead, Move Left/Right, Delete; a sound's or overlay's Move to
  Playhead) and the timeline has screen-reader actions (next/previous clip, a second forward/back; the selected sound's
  or overlay's Move to playhead, a lane or row up or down). Sounds held and dragged change lane too; on a lane they never
  overlap (`moveAudio`: a clash goes to a lane with room; trims stop at a neighbour); a sound can be Reversed.
- Relink (`relinked`, pure): photos for photos, videos for videos, sounds for sounds; a cut kept inside the new file. An
  overlay's missing file shows Missing on the timeline, with Relink in its More. A panel open on one kind of thing
  closes when another kind is picked (`selectionKind`).
- The sheet search Pill's morph reads its own place once per frame (`restNow`): reading it live in the layer flashed a
  full-width Pill on the first frame.

## 4b. The other mi. apps
Settings › About › More mi. Apps, one row at the end of Help & Feedback that opens the list under itself
(`ui/settings/AboutSettings.kt`'s `OTHER_APPS`; icons `res/drawable/ic_family_*.xml`, verbatim copies of each app's
`ic_launcher_foreground.xml`, re-copied whenever one changes;
packages in the manifest's `<queries>`), the docs homepage (`docs/src/app/page.tsx`'s `OTHER_APPS`, icons in
`docs/public/apps/`, each app's `docs/public/icon.png` at 192px) and the README list every other app in mi-brand's family table, released or not, linking
`mi-app-hub.github.io/mi-<app>` and `github.com/mi-app-hub/mi-<app>`. When the table changes, change all three.

## 4c. Feedback
About › Report a Bug and Suggest a Feature open the GitHub issue forms in `.github/ISSUE_TEMPLATE/` with the version
filled in (`logic/Feedback.kt`, tested by `FeedbackTest`; from mi-brand's `scaffold/feedback`). Nothing is sent until
the person submits the form on GitHub.

- Problems (`logic/Problems.kt`, the mi-brand standard's §10 "Problems", the user, 2026-12-17): a crash is written down
  (`CrashCatcher`, files/crash.txt) and shown at the next launch; a failure of the app's own work (an export, a convert,
  a reverse, the preview unable to play, a file it can't open) shows `ProblemDialog` with its error, Close and Report,
  which opens the Report a Bug form filled in (`Feedback.problemReport`: title, what, the last steps from `Breadcrumbs`,
  the error, version, phone). `Problems.scrub` takes out paths, links, addresses and file ids; nothing is sent unless
  the person submits it on GitHub (PRIVACY.md "Bug reports"). `Ffmpeg.lastFailure` is the last failed foreground run's
  log, for the details. Connection or storage trouble stays a notice: it isn't a bug.

## 4c2. Framing (free crop and turn: `Clip.place`, a `Placement`)
- A clip zoomed, moved and turned freely within its frame (Framing: Zoom, Across, Down, Turn, Center in Frame), which keeps its shape; turned any number of times (never
  brought back within -180..180: spun between keyframes, the user, 2026-12-20), also from its Adjust's Framing page
  (Zoom, Turn; pinned first as an overlay's page is; `clipFraming`: drawn live as the sliders move, as two fingers' is); zoomed out, the background shows round
  it. Video: two fingers on the preview (the selected clip, else the one at the playhead; not while an overlay is
  selected), the project's Background round it; Reset Framing in More. Photo: no fingers (the user, 2026-12-20: Crop's
  Border is its slider and shapes alone, Fill Border's page the same, no hint popping up; a photo framed by them before
  keeps Reset Framing there), the
  border's fill round it (colour, or the photo blurred), or AI › Fill Border (`Retouch.fillBorder`: MI-GAN fills the room,
  the geometry drawn into a new picture, crop and framing start again; not with spot edits, whose places would move).
- Moved, a clip goes as far as its zoom lets its edge reach the frame's (`Placement.moved`: `reach = max(1.5, 0.5 + z/2)`):
  a fixed limit stopped a picture zoomed far in before its far side could be framed (the user, 2026-12-17).
- One gesture keeps its own running value and stores it `snapped()` (quarter turns within 4°, its own size within 5%,
  the middle within 2.5%: a pull you feel, a haptic tick as each lands, `Placement.settled`; the middle lines show while
  two fingers hold it centred): snapping the running value held a slow turn at 0 for good. In a video it moves live:
  while fingers are down the player isn't rebuilt, so the preview's still of the playhead's frame (`live`) is drawn
  zoomed, turned and moved by a graphics layer, the player catching up on letting go: the still is the TextureView's
  own picture as the fingers land (`tv.bitmap`, instant; a frame decoded from a phone's 4K file came after the gesture),
  moved by the difference from where it was. When what's built fits by `BackdropEffect` (any clip framed, or a
  background that isn't black) the fingers instead drive the preview itself (`LiveFraming`: the clip as they have it,
  read at every frame, the paused frame drawn again; let go of at the next rebuild), so it shows exactly what's exported,
  cut by the framing and uncut as it zooms out (the user, 2026-12-17: the moved still showed the clip uncut while
  panning); a first framing on a project with neither keeps the still, which is the whole picture then. A clip already framed has its whole picture decoded ahead (`whole`, from its
  preview copy: the 4K file's very frame took longer than a quick pinch), so zooming back out shows what the framing had
  cut off at once; one that comes while the fingers are already down is swapped in then. A framed clip shows Background and Reset Framing over the
  preview, as icons (Background also over any clip or photo that doesn't fill the frame, and in a clip's More: the
  project's one setting, Black, Blur or Color; the user, 2026-12-17, found no way to change it on a photo of another shape) (a paint bucket, a picture turning back; named for screen readers). A photo's border is black unless picked.
- AI fill works on a copy 1536 px across, filling a 512 window at a time, the one knowing most first, each keeping only
  a 96 px band beside what's known (`nextFillWindow`, `nearKnown`): a wide gap filled at once grew rocks and smears. The
  fill is brought up under the photo, which stays at its own resolution.
- Drawn in four places, alike: the preview's `BackdropEffect` (each frame pixel back through the move, turn and zoom),
  the export's `placed` (only the part in view cut out, then zoomed, turned see-through, laid over the background:
  `placedPart`), the transitions' other frames (`TransitionFrames.fit`), and `PhotoRender.placed` for a photo project.
  A photo on a video's timeline is drawn without it (`baked`): the video draws it in its frame.

## 4c3. Keyframes (`projects/Keyframes.kt`)
- Modelled as OpenShot's and MLT's engines do: a property is a curve of points (`Keyframe`: a moment, values for any
  `Prop`s, an `Ease`: smooth, straight or hold, from it to the next), not a value; no keyframes is the item's own field.
  A clip's framing (`Clip.keys`: X, Y, SCALE, ROTATION over `place`) and an overlay's place, size and turn
  (`Overlay.keys`). A new property to animate is one more `Prop` and the line that reads it where the item is drawn.
- A keyframe's time is the item's own footage (`Clip.keyTime`, `Overlay.keyTime`: ms into its file; a text's from its
  start, its `inMs` moved with trims): trims, splits and speed changes never move one, and both halves of a split keep
  the whole curve, so a cut is seamless (`KeyframesTest`).
- Everything reads it through one place: `Clip.placeAt`, `Overlay.at(t)` (preview `BackdropEffect`, per frame;
  `OverlayLayer`; `Snapshot`; `TransitionFrames`), and every edit writes through one: `placedAt` (into the keyframe at the
  playhead, a new one if it has keyframes and none is there; the item's own field when it has none). The export's
  expressions (`keyExpr`: nested `if(lt(t,…))`, eased the same) are checked against the curve itself by evaluating them.
- Export: a keyframed clip is fitted, turned (`rotate`, hypot-sized), zoomed (`scale` `eval=frame`) and laid on its
  background with `overlay` expressions (`placedKeyed`); a keyframed overlay's picture is drawn at the largest it gets
  (`largest`, unturned if its turn is keyframed) and scaled, turned and placed over time. The preview's text is drawn
  once at its largest too, and scaled.
- Besides framing, a keyframe holds an overlay's opacity and volume and a clip's volume (`Prop.OPACITY`, `Prop.VOLUME`;
  the user, 2026-12-20): the Opacity and Volume sliders write into the keyframe at the playhead once it has keyframes
  (`placedAt`, `setClipVolumeAt`); a smooth join borrows only framing (`FRAMING`). The preview: an overlay's alpha and
  its player's volume follow `at(t)`; a clip's volume an `Envelope` gain on its sound. The export: `volume=eval=frame`
  (`volumeExpr`), and keyed opacity through `blend` with `T` (a picture's PNG drawn opaque for it). Each keyframe's ease
  (Smooth, Straight, Hold) is set in Framing (`KeyEase`, `easeKeyAt`) when the playhead's on one.
- Keyframes are always shown, as diamonds in a strip under their clip or overlay (`KEY_STRIP`, there while any on that
  track has keyframes: outside the bar, so a swipe along a clip never grabs one; the user, 2026-12-17); the selected
  one's in the accent. Only the selected one's are held and dragged to move them in time (others can't be moved by accident) (`moveKey`: kept on
  the item and a frame off its neighbours, the playhead with it, one undo); tapped, the playhead goes to it.
- A smooth join (`Clip.linkNext`, the Transition panel's Framing: Smooth, offered when both clips are keyframed): the
  last keyframe before the cut and the first after are one stretch of one curve (`framingKeys`: each clip borrows its
  neighbour's, at its moment on the timeline in its own time), so a zoom carries on across a cut or through a transition.
  Everything that draws framing reads `framingKeys` (the composition, transitions' frames, scrubbing, `clipPlaceAt`; the
  export through `withLinkedKeys`); edits write the clip's own.
- UI: a diamond left of Fit over the timeline (`KeyButton`, shown while the selected clip or overlay is under the
  playhead), filled on a keyframe (no notice) (tap: removed; the last removed leaves it as that one had it), outlined otherwise (tap:
  one made of how it is now). The selected thing's keyframes are diamonds along its timeline bar (`drawKeys`); scrubbing,
  the playhead catches on them (10dp, a tick). A clip or overlay tapped with the playhead outside it brings the playhead
  to its nearer edge (`playheadInto`), so the preview shows what's being edited; two fingers frame the clip on screen.

## 4d. Speed (Settings › Performance › High Performance, on by default)
- On: the photo models on the graphics chip where this phone's runs them right (LiteRT GPU delegate), and every core
  for them, exports and photo drawing. Off: two cores, no graphics chip: cooler, less battery, slower.
- `Models.checkGpu`: a model's first run on a phone runs on both and compares (same answer within 3%, at least 20%
  faster), and keeps the verdict in `files/models/<id>.gpu` per model file. It's marked "trying" first: a graphics
  driver that takes the app down is never tried again. Any failure there falls back to the processor. The graphics
  chip's models live on one thread (`Models.gpuThread`). Enhance's pieces are shared by every core and the graphics
  chip, each taking the next as it's free.
- Enhance reads a photo as small as its blur says (`Retouch.blurOf`: its sharpest edges' width; sharp at half, soft
  down to a quarter) so the model rebuilds the edges, and mixes 15–30% of the photo back (less was painterly). It
  won't run on its own output (that painted it), and Cancel over the photo stops it; deleting its project stops it too.
- Warp Audio (Speed, per clip or sound): the pitch follows the speed, as a tape's: one resample (`asetrate` in the
  export; in the preview `SpeedParameters(…, shouldMaintainPitch = false)`: stretched and then pitched by Sonic, it
  sounded processed).
- A video's Adjust is the basics (`VIDEO_SECTIONS`, `LookPanel(basic = true)`): Looks, then Light, Color, Effects and
  Detail's main settings; the photo editor keeps all. In the preview a clip with a look is brought down to 1280px before
  its effects (`shrunk`): at a phone's 4K they ran per frame at 4K and playback stalled.

## 5. Privacy
- No accounts, analytics, crash reporting or ads. The one connection is GitHub (api.github.com and its downloads): the
  update check (at launch, at most every 12 hours; Settings › About › Check for Updates), What's New's release notes,
  an update's APK when the user taps Install, and the photo tools' models (Select Subject, Erase, Isolate, Enhance, Fill Border) from the
  `models` GitHub release (a prerelease with no APK, so the update check never takes it for a version): the first time each
  is used and the user agrees, and a check of its `models.json` at most once a day when one is used (a newer model is
  offered, "Update Erase?", and the old one keeps working until they agree). They don't ship in the app (the user,
  2026-12-09). Replacing a model, or one needing new code (a new `format`): `models/README.md`; `models/publish.sh`
  uploads. The `.tflite` files aren't in git. Settings › Photo Tools (`ui/settings/PhotoToolsSettings.kt`) shows each
  model, downloads, updates or deletes it. They live only in `files/models/` (`allowBackup="false"`, not in the app's
  own Backup), so uninstalling or Wipe All Data removes them. Nothing about a project or its media is ever sent.
- Erase and Fill Border have one model, MI-GAN (`erase`, 16 MB). Big-LaMa was a High Quality choice for a day and went
  (the user, 2026-12-20: hardly better and about 13 times as slow); `Models.dropRetired` takes a retired model's files
  off the phone at launch. Only spot edits that change something keep Fill Border from running (`fillBlockers`; an
  untouched selection blocked it).
- The privacy audit (2026-12-20), what stays: PRIVACY.md and the site name every photo tool that downloads a model
  (Select Subject, Erase, Isolate, Enhance, Fill Border; a test checks `AiPage` against both) and github.com's downloads
  as well as api.github.com; GitHub's answers are read to a cap (`Updates.readCapped`, `MAX_ANSWER`; a backup's entries share its `copyCapped`) and an update only
  from a 200 answer, capped (`MAX_APK`), kept whole or not at all (`savedWhole`); a failed export's bug report carries only its details, never the card's message, which names the project (`exportReport`; every way an export fails has nameless details; 2026-12-21); a backup takes only files whose real path is in the media folder (`ownMedia`); an export's notification shows no project name on the lock screen
  (`privateAs`); a restored backup's `file://` links always land in the media folder (`restoredUri`), never wherever a
  backup said.
- Media never leaves the phone: editing, previewing and exporting all run on it. ffmpeg's log names files and their
  metadata, so it's logged in debug builds only.
- `PRIVACY.md` and the website's privacy page (`docs/src/app/privacy/page.tsx`) must stay true: a new connection or
  permission goes in both.

## Project rules
- Run `./gradlew :app:testDebugUnitTest` before calling anything done.
- Test on the `mi_edits_test` emulator only (`ANDROID_SERIAL=emulator-5610`), never the user's phone; shut it down
  afterwards.
- Commit or push only when asked. Never commit `keystore.properties` or `*.jks`.

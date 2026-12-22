"use client";

import { Footer } from "@/components/footer";
import { Navbar } from "@/components/navbar";
import { useHighlight } from "@/hooks/useHighlight";
import { motion } from "framer-motion";
import {
  ArrowLeftRight, AudioWaveform, Captions, ChevronRight, Crop, Eraser, Film, FolderOpen, Hand, Image as ImageIcon, Images, Layers,
  LayoutGrid, Mic, MousePointer2, MoveHorizontal, Music, Palette, PictureInPicture2, Plus, Repeat, Scissors, Search,
  Settings2, Share2, SlidersHorizontal, Snowflake, Sparkles, Trash2, Type, Undo2, Unlink, Upload, ZoomIn,
} from "lucide-react";
import { DeviceMockup } from "@/components/device-mockup";


export default function UserDocs() {
  useHighlight();
  const fadeInUp = {
    initial: { opacity: 0, y: 20 },
    whileInView: { opacity: 1, y: 0 },
    viewport: { once: true },
    transition: { duration: 0.6 }
  };

  return (
    <main className="min-h-screen bg-surface-container-low text-on-surface transition-colors duration-300 overflow-x-hidden">
      <Navbar />

      <div className="pt-24 sm:pt-32 pb-20 px-6">
        <div className="max-w-4xl mx-auto">
          <motion.div {...fadeInUp} className="mb-16 text-center sm:text-left">
            <h1 className="text-4xl sm:text-6xl font-extrabold tracking-tighter mb-6">
              The Complete <span className="text-primary italic">User Guide</span>
            </h1>
            <p className="text-lg sm:text-xl text-on-surface-variant leading-relaxed font-medium">
              Every gesture, tool and setting in mi. Edits.
            </p>
          </motion.div>

          <section className="space-y-24 sm:space-y-32">

            {/* Projects and the home Pill */}
            <motion.div id="projects" {...fadeInUp} className="space-y-12">
              <Heading icon={<LayoutGrid size={24} />} title="Projects" />
              <div className="grid lg:grid-cols-2 gap-12 items-center text-center sm:text-left">
                <div className="space-y-6">
                  <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                    Your edits, newest first, as covers or a list. A project only points at your files: your originals are
                    never changed, and deleting a project never deletes them.
                  </p>
                  <div id="home-pill" className="space-y-4 inline-block text-left w-full">
                    <GuideItem icon={<Plus size={18} />} title="+" desc="Start a new edit: Video, Audio or Photo. Video goes straight to picking clips; Audio picks a sound or records one; Photo picks a photo. Holding mi. Edits' icon on your home screen offers New Edit too." />
                    <GuideItem icon={<ChevronRight size={18} />} title="Swipe the Pill" desc="Right for the Converter, left for Settings. Hold it, or tap search, to find a project by name. Recently Deleted is in the Pill's ⋮ menu." />
                    <GuideItem icon={<MousePointer2 size={18} />} title="Tap or Hold a Project" desc="Tap to open it; hold it for its menu: Open, Rename and Delete Project, and Loudness for audio (a video's shape is in the editor's Settings). In the list, swipe a row left to delete it. A deleted project waits in Recently Deleted, with Undo." />
                  </div>
                </div>
                <DeviceMockup src="/images/homepage.jpg" color="blue" />
              </div>
              <div id="open-with" className="text-left">
                <GuideItem icon={<Share2 size={18} />} title="Open With and Share" desc="Open or share a video or sound from Files, Photos or any app with mi. Edits and it becomes a new project. mi. Edits keeps its own copy, since the other app's permission ends when mi. Edits closes." />
              </div>
            </motion.div>

            {/* The editor Pill */}
            <motion.div id="editor-pill" {...fadeInUp} className="space-y-8">
              <Heading icon={<Hand size={24} />} title="The Editor Pill" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                One Pill along the bottom, never more than five buttons. With nothing selected it holds Add, Record, Play,
                Fit and Settings; select something and it turns into that thing&apos;s tools (Split first), with More for the rest.
              </p>
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Undo2 size={18} />} title="Swipe Right or Left" desc="Undo or redo. The undo and redo buttons beside the project's name do the same." />
                <GuideItem icon={<ChevronRight size={18} className="-rotate-90" />} title="Swipe Up" desc="Back to your projects. Back closes a panel first, then the selection, then the project." />
                <GuideItem icon={<Mic size={18} />} title="Record" desc="Opens the recorder; tap its big button to start. In a video, the video plays while you record a voiceover, which lands where you started." />
                <GuideItem icon={<Type size={18} />} title="Text" desc="In a video, the Pill's middle button adds text at the playhead. Play, back and forward 5 seconds, loop and to the start are in the row over the timeline, in both editors." />
                <GuideItem icon={<MoveHorizontal size={18} />} title="Fit" desc="Zooms the timeline out (or in) to show the whole edit, leaving the playhead where it is." />
                <GuideItem icon={<Settings2 size={18} />} title="Settings" desc="The project's menu, a panel in the Pill like the others: its shape and background or loudness, then Export, Save Frame, Rename, Duplicate, Repair and Delete. Duplicate makes a copy to try something out on; Repair reads the project's files again and puts right anything an older version left wrong. Tap Settings again to put it away; the project's name at the top renames it, and under it is what the project is (its length, clips, sounds and shape)." />
                <GuideItem icon={<Scissors size={18} />} title="Split" desc="Select a clip and Split leads its tools: it cuts at the playhead." />
              </div>
            </motion.div>

            {/* Timeline */}
            <motion.div id="timeline" {...fadeInUp} className="space-y-8">
              <Heading icon={<Film size={24} />} title="The Timeline" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                The preview on top, the timeline below on its own slightly different ground. The playhead stays in the
                middle, with the time right above it, and the edit slides under it; the ruler&apos;s marks follow every pan
                and pinch.
                Drag the bar between them to give either more room; the timeline keeps that height and scrolls. Each clip
                shows its own sound as a waveform along its bottom, until you detach it onto a lane of its own.
              </p>
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<MoveHorizontal size={18} />} title="Drag" desc="Move through the edit; it carries on after a flick, and the preview follows live." />
                <GuideItem icon={<ZoomIn size={18} />} title="Pinch" desc="Zoom in for single frames or out to see it all." />
                <GuideItem icon={<MousePointer2 size={18} />} title="Tap a Clip" desc="Select it and see its tools. A tap anywhere else lets go." />
                <GuideItem icon={<Scissors size={18} />} title="Trim" desc="Drag the handles outside a selected clip, or use More › Trim Start to Playhead and Trim End to Playhead." />
                <GuideItem icon={<ArrowLeftRight size={18} />} title="Reorder" desc="Hold a clip and drag it, or use More › Move Left and Move Right." />
                <GuideItem icon={<Trash2 size={18} />} title="Flick to Delete" desc="Flick a selected clip up or down off the track, with Undo. More › Delete does the same." />
                <GuideItem icon={<Undo2 size={18} />} title="Two-Finger Tap" desc="Undo (Settings › Gestures › Two-Finger Undo)." />
              </div>
            </motion.div>

            {/* Transitions and clip tools */}
            <motion.div id="transitions" {...fadeInUp} className="space-y-8">
              <Heading icon={<Layers size={24} />} title="Transitions and Clip Tools" />
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<ArrowLeftRight size={18} />} title="Transitions" desc="Tap the round button in the gap between two clips: None, Fade, Dissolve, Fade to Black or White, Wipe, Slide, Circle, Zoom or Pixelize, how long, and Apply to All." />
                <div id="clip-tools">
                  <GuideItem icon={<SlidersHorizontal size={18} />} title="Clip Tools" desc="Speed (0.25× to 4×, the pitch kept), Adjust (the same Looks and light and colour controls as photos), Volume (up to 200%, its sound's effects, and Dip Under Speech for music), and in More: Freeze Frame, Reverse, Mirror, Detach Sound, Duplicate, Move Left and Right, Delete. A transition is the bubble between two clips; the bubbles before the first and after the last fade the video in from and out to black." />
                </div>
              </div>
            </motion.div>

            {/* Over the video */}
            <motion.div id="overlays" {...fadeInUp} className="space-y-8">
              <Heading icon={<Type size={24} />} title="Text, Stickers, Overlays and Captions" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                Add › Text, Sticker, Overlay (a photo or video over your video) or Captions (a subtitle file, .srt). Each sits
                on a row above the main track: hold one to slide it along, or up and down a row to put it in front of or behind the
                others; drag its edges to trim it. Selected, it shows a frame on the preview: drag it to move it (it snaps to the
                middle), pinch to size and rotate it, or drag the corner handle. Tap a selected text again to change its words.
              </p>
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Type size={18} />} title="Edit and Style" desc="Text and stickers: Edit changes the words or sticker; Style has colour, what's behind the words (shadow, box), font, alignment, size, rotate and opacity. A caption's style can go to every caption at once." />
                <GuideItem icon={<ImageIcon size={18} />} title="Photos and Videos Over the Video" desc="Edit opens a photo in the photo editor. Adjust has the same Looks and light and colour as a clip, and Framing, pinned first: Position (size, rotate, opacity, Center in Frame), Crop (a shape, or drag a corner on the preview; drag inside to move the picture, pinch to zoom it) and Green Screen. A video also has Speed and Sound." />
                <GuideItem icon={<Sparkles size={18} />} title="Coming On and Going Off" desc="Tap the bubble at either end of it on the timeline: Fade, Rise, Slide or Zoom, and how long it takes." />
                <GuideItem icon={<PictureInPicture2 size={18} />} title="More" desc="Trim Start, Trim End, Duplicate, Move to Playhead and Mask (rounded corners or a circle); a video also Freeze Frame, Reverse, Mirror and Detach Sound; Relink when its file is missing. Delete is at the top." />
                <GuideItem icon={<Captions size={18} />} title="Captions" desc="Each line of a subtitle file becomes a caption along the bottom, on a row of its own." />
              </div>
            </motion.div>

            {/* Photos and looks */}
            <motion.div id="photos" {...fadeInUp} className="space-y-8">
              <Heading icon={<ImageIcon size={24} />} title="Photos" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                The photo editor&apos;s Pill: AI, Adjust, Crop, Spot Edits and Settings. Undo, Redo and Compare (hold to see the
                original) sit under the photo. Save writes a new copy to your gallery;
                your original is never changed. A photo on a video&apos;s timeline (or over it) opens in the same editor, and Done
                brings you back.
              </p>
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Eraser size={18} />} title="AI" desc="The tools that run a model on your photo. Erase turns the Pill into an erase bar: brush over something (Find Objects finds all of it, Paint Only takes just what you paint), tap Erase, and keep going till you tap Done or Close. Tap something or draw round it and the whole thing is found, as Select Subject finds it. Isolate marks things the same way and keeps only them: the background goes see-through (white in a JPEG) and the photo is cropped round what's left. Enhance takes out noise and blur and makes a small photo bigger. Fill Border shows the photo in its frame: pinch it smaller or pick a shape, then Fill Border imagines the room round it from the photo. They run on your phone; Undo goes back." />
                <GuideItem icon={<SlidersHorizontal size={18} />} title="Adjust" desc="Auto, then Looks: sixteen built-in looks with an Amount, your own (Save as Look) and .cube files you import, the same on photos and video clips. Then light (exposure, contrast, highlights, shadows, whites, blacks), colour (temperature, tint, vibrance, saturation), curves, colour mixer, grading, and detail (clarity, texture, dehaze, sharpen, vignette, grain). Double-tap a slider to reset it." />
                <GuideItem icon={<Crop size={18} />} title="Crop and Border" desc="Drag the corners, or pick a ratio. Straighten turns the Pill into a slider (X puts it back, ✓ keeps it); Rotate turns a quarter; Perspective gives you the four corners to drag anywhere, to set a slanted photo square; Mirror flips it left to right, and Flip top to bottom. Then Border: a frame round the photo or a shape to fit it into (1:1, 4:5, 9:16, 16:9), filled with a color, the photo blurred, or the photo mirrored out past its edges." />
                <GuideItem icon={<Layers size={18} />} title="Spot Edits" desc="Change just part of the photo: select a subject or the background by tapping it, or start from a Gradient, Oval or Brush. The Pill shrinks while you place or paint it on the photo; Done, then fine-tune its light and colour (the pencil places it again). The + adds another. Select Subject and Select Background find what you tap." />
              </div>
            </motion.div>

            {/* Sound */}
            <motion.div id="sound" {...fadeInUp} className="space-y-8">
              <Heading icon={<Music size={24} />} title="Music and Voiceover" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                Add › Music, Sound from a Video or Voiceover puts a sound at the playhead, on a lane under the video. Music,
                voiceovers and detached clip sound each keep to their own lanes.
              </p>
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Mic size={18} />} title="Voiceover" desc="Records from the microphone while the panel is open; Stop keeps it. Leaving the app stops it too, keeping what was recorded." />
                <GuideItem icon={<MoveHorizontal size={18} />} title="Move a Sound" desc="Hold it and slide it along its lane, or up and down to another lane (sounds on a lane never overlap). Tap it for Volume, Fades, Effects and More: Move to Playhead, Reverse, Duplicate; Edit opens it in the audio editor, and Done brings the edit back to the video." />
              </div>
            </motion.div>

            {/* Sound effects */}
            <motion.div id="effects" {...fadeInUp} className="space-y-8">
              <Heading icon={<AudioWaveform size={24} />} title="Sound Effects" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                The same effects everywhere there&apos;s sound: an audio clip or the whole sound in the audio editor, a video
                clip&apos;s own sound, a sound on a lane, and a video over the video. Built-in presets in three groups: Clean Up
                (Voice, Podcast, Radio, Warm, Bright, Music), Voices (High, Deep, Robot, Wobble, Underwater, Megaphone, Phone,
                Lo-Fi, Hall, Cave) and Boost &amp; Cut (Bass Boost, Less Bass, Treble Boost, Less Treble, Louder, Quieter). Then a
                in four sections: Presets, EQ, Voice (Voice Clarity, Noise Reduction, Pitch, Robot, Wobble) and Level & Space (Boost, Even Out, Muffle, Room, Stereo Width).
                Everything but noise reduction and room plays live; those two are in the export.
              </p>
            </motion.div>

            {/* Audio editor */}
            <motion.div id="audio-editor" {...fadeInUp} className="space-y-8">
              <Heading icon={<AudioWaveform size={24} />} title="The Audio Editor" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                The whole recording at a glance where a video&apos;s preview would be: what&apos;s played so far in the
                accent, the part the timeline shows as a window, and the playhead. Tap or drag it to move through the
                recording. Below it, the time (Fit at its right shows the whole edit), a level meter (green, yellow, then red when it&apos;s near its limit), the transport (to the start, back and forward five seconds, play,
                and loop the selection or all of it), then one big waveform. Hold and drag on it to select a region, then Delete it, Keep only it, or Split at its
                edges. Tap a piece for Volume, Fades and Speed and Pitch (pitch in semitones, apart from speed); the diamond keyframes
                its volume. Tap the bubble between two pieces to crossfade them. Add › Audio Layer puts a sound on a layer of its
                own under the main track, played over it: hold and drag a layer to move it in time or to another layer, and turn on Dip
                Under Speech in its Sound to duck it under the main track. Drag the bar with the time up or down to share the room
                between the overview and the timeline. The
                project&apos;s menu (Settings on the Pill, or hold it on the home page) sets its Loudness: As Recorded, or Even Out on export.
              </p>
            </motion.div>

            {/* Export */}
            <motion.div id="export" {...fadeInUp} className="space-y-8">
              <Heading icon={<Upload size={24} />} title="Export" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                Export is in the project&apos;s menu (Settings on the Pill). Pick a quality (Small 720p, Standard 1080p, Best up to 4K 60) and a format, and see about how big it will
                be. Video: MP4, MOV, WebM, MKV or GIF, or Sound Only. Audio: MP3, M4A, WAV, FLAC, Opus or OGG. Save on the top
                bar exports with the usual settings in one tap; Save Frame in the menu saves the frame at the playhead as a photo. An export keeps running
                while you use other apps, with a notification to follow or cancel it, and goes where Settings › Export ›
                Save To says.
              </p>
              <p className="text-base text-on-surface-variant leading-relaxed font-medium">
                The preview plays a dissolve as a dip through black, and plays sound without its fades; the export has them exactly.
              </p>
            </motion.div>

            {/* Video extras, gallery, converter */}
            <motion.div id="more" {...fadeInUp} className="space-y-8">
              <Heading icon={<Images size={24} />} title="Gallery, Converter and More" />
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Images size={18} />} title="Gallery" desc="The top of the home page switches between Projects and Gallery, your phone's photos and videos (filter by Photos or Videos; pinch for bigger or smaller tiles). Tap one to see it full screen; its Pill has Info, Edit (makes it a project: nothing goes back to your gallery unless you export it), New Video (starts a video with it) and Delete (moves it to your phone's trash on Android 11 and newer, where it can be restored for 30 days; Android asks first). Swipe the Pill up and it flies back into its tile. Settings › Projects › Opens To picks which page comes first." />
                <GuideItem icon={<FolderOpen size={18} />} title="Folders" desc="The chips over your projects are All Projects and your folders, each with how many it holds; + makes a new one, and holding a folder renames or deletes it (its projects stay, and Undo brings it back). Hold a project and choose Move to Folder. ⋮ › Show picks Video, Audio or Photo projects only." />
                <GuideItem icon={<Repeat size={18} />} title="Converter" desc="Swipe the home Pill right (or tap its left button): pick a file and what to turn it into (video, sound, picture, document or data formats). It's done on your phone, never on a server." />
                <GuideItem icon={<Snowflake size={18} />} title="Freeze Frame and Reverse" desc="More on a clip: hold the playhead's frame as a photo, or play the clip backwards (a reversed copy; your file is untouched)." />
                <GuideItem icon={<Palette size={18} />} title="Background" desc="In the project's menu (or the Background button over a framed clip): Black, Blur (the clip itself, blurred, fills the frame) or a Color, around a clip of another shape." />
                <GuideItem icon={<Repeat size={18} />} title="Framing and Keyframes" desc="Two fingers on the preview zoom, move and rotate a clip in its frame, or use Adjust › Framing (Zoom, Horizontal, Vertical, Rotate, Center in Frame); Reset Framing over the preview puts it back. To animate a clip or anything over it, select it, put the playhead where it starts and tap the diamond beside the time: then move the playhead and change it, and each change makes a keyframe there. A keyframe holds where it is, its size and rotation (any number of turns), an overlay's opacity, and a clip's or video's volume. With the playhead on a keyframe, Framing sets how it goes on to the next: Smooth, Straight or Hold. Tap a filled diamond to take its keyframe away." />
                <GuideItem icon={<Images size={18} />} title="Menus" desc="Add, Record, Adjust and Settings open over the editor without moving it. Speed, Volume and More bring the timeline up so what you're changing stays in sight. With a menu open, the timeline behind it still works: tap another clip and the menu follows it." />
              </div>
            </motion.div>

            {/* Missing media and Recently Deleted */}
            <motion.div id="missing" {...fadeInUp} className="space-y-8">
              <Heading icon={<Unlink size={24} />} title="Missing Media and Recently Deleted" />
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Unlink size={18} />} title="Missing" desc="A file that was moved or deleted shows as Missing on the timeline. Select it, then More › Relink to pick it again; its cuts stay." />
                <div id="recently-deleted">
                  <GuideItem icon={<Trash2 size={18} />} title="Recently Deleted" desc="Deleted projects stay 1 week, 30 days or 90 days. Tap one to restore it; swipe it left to delete it for good. Your media files are never deleted." />
                </div>
              </div>
            </motion.div>

            {/* Settings */}
            <motion.div id="customization" {...fadeInUp} className="space-y-12">
              <Heading icon={<Settings2 size={24} />} title="Settings" />
              <SettingsSection title="Projects" icon={<FolderOpen size={18} />}>
                <SettingItem title="Layout" desc="Projects as a grid of covers or a list." />
                <SettingItem title="Kept Media" desc="How much space mi. Edits' own copies and recordings take. They go once no project (in Recently Deleted too) uses them." />
              </SettingsSection>
              <SettingsSection title="Export" icon={<Upload size={18} />}>
                <SettingItem title="Save Videos, Audio and Photos To" desc="Each kind on its own: the gallery (Movies, Music or Pictures, in a mi. Edits folder), a folder you pick, or Ask Every Time. Audio and photos follow videos until you choose. Android 8 and 9 always ask." />
                <SettingItem title="Edited Copies Dated" desc="A photo or video edited from the Gallery is saved dated When Taken (the original's date, the default) or When Exported. New projects are always dated when exported. Only the date is kept: an export never carries over the original's place or other details." />
              </SettingsSection>
              <SettingsSection title="Look & Feel" icon={<Palette size={18} />}>
                <SettingItem title="Theme" desc="Light, Dark (the default), or System." />
                <SettingItem title="Pure Black" desc="True black backgrounds in dark mode, for OLED screens." />
                <SettingItem title="Accent Color" desc="Adaptive (your wallpaper's colors, Android 12+), Gray, Blue, Green, Red, Orange, Yellow, Purple or Magenta (the default)." />
                <SettingItem title="App Icon" desc="Dark (the default) or Light, for mi. Edits' icon on your home screen. Some launchers take a moment to show the new one." />
                <SettingItem title="Font Size" desc="The app's text size, from 80% to 120%." />
                <SettingItem title="Font" desc="Standard (Google Sans Flex), Rounded, or your phone's own font." />
                <SettingItem title="Pan Overflowed Text" desc="Text that doesn't fit slides to show the rest, in the places you pick." />
                <SettingItem title="Corners" desc="Square, Soft or Round." />
                <SettingItem title="List Spacing" desc="Compact, Normal or Airy." />
                <SettingItem title="List Style" desc="Table (the default) or Cards, for the project list and Recently Deleted." />
                <SettingItem title="Status Bar" desc="Show or hide the phone's status bar." />
                <SettingItem title="Gesture Haptics" desc="A tick when a swipe passes the point where it acts." />
              </SettingsSection>
              <SettingsSection title="Gestures" icon={<Hand size={18} />}>
                <SettingItem title="Long Press to Search" desc="Hold the home Pill to search your projects." />
                <SettingItem title="Two-Finger Undo" desc="Tap the timeline with two fingers to undo." />
              </SettingsSection>
              <SettingsSection title="Recently Deleted" icon={<Trash2 size={18} />}>
                <SettingItem title="Keep Deleted Projects" desc="1 Week, 30 Days (the default) or 90 Days." />
                <SettingItem title="Empty Recently Deleted" desc="Delete every project in Recently Deleted for good. Your media files stay." />
              </SettingsSection>
              <SettingsSection title="Backup & Reset" icon={<Search size={18} />}>
                <SettingItem title="Back Up" desc="Save your projects, mi. Edits' own recordings and copies, and your settings to one .mieditsdata file. Your own media files aren't in it: on another phone, relink them." />
                <SettingItem title="Restore" desc="Add the projects from a backup (ones you already have stay as they are) and use its settings." />
                <SettingItem title="Reset All Settings" desc="Every setting back to its default; your projects stay." />
                <SettingItem title="Wipe All Data" desc="Delete every project, recording and setting and start fresh. Your own media files stay." />
              </SettingsSection>
            </motion.div>

          </section>
        </div>
      </div>

      <Footer />
    </main>
  );
}

function Heading({ icon, title }: { icon: React.ReactNode, title: string }) {
  return (
    <div className="flex items-center justify-center sm:justify-start gap-3">
      <div className="p-2 rounded-xl bg-primary-container text-on-primary-container">{icon}</div>
      <h2 className="text-2xl sm:text-3xl font-bold tracking-tight">{title}</h2>
    </div>
  );
}

function GuideItem({ icon, title, desc }: { icon: React.ReactNode, title: string, desc: string }) {
  return (
    <div className="flex gap-4">
      <div className="shrink-0 w-10 h-10 rounded-xl bg-surface-container-high border border-outline-variant flex items-center justify-center text-on-surface-variant/80">
        {icon}
      </div>
      <div>
        <h4 className="font-bold text-lg leading-tight mb-1">{title}</h4>
        <p className="text-on-surface-variant font-medium leading-relaxed">{desc}</p>
      </div>
    </div>
  );
}

function SettingsSection({ title, icon, children }: { title: string, icon: React.ReactNode, children: React.ReactNode }) {
  const id = title.toLowerCase().replace(/\s+/g, '-');
  return (
    <div id={id} className="space-y-6 scroll-mt-28">
      <div className="flex items-center gap-2 pb-2 border-b border-outline-variant">
        <div className="text-primary">{icon}</div>
        <h3 className="font-bold text-xl tracking-tight uppercase text-xs tracking-[0.2em] opacity-50">{title}</h3>
      </div>
      <div className="grid sm:grid-cols-2 gap-6">
        {children}
      </div>
    </div>
  );
}

function SettingItem({ title, desc, id: given }: { title: string, desc: string, id?: string }) {
  const id = given ?? `setting-${title.toLowerCase().replace(/\s+/g, '-')}`;
  return (
    <div id={id} className="p-6 rounded-2xl bg-surface-container-high border border-outline-variant shadow-sm hover:border-primary/40 transition-colors scroll-mt-28">
      <h4 className="font-bold text-sm mb-2">{title}</h4>
      <p className="text-xs text-on-surface-variant leading-relaxed font-medium">{desc}</p>
    </div>
  );
}

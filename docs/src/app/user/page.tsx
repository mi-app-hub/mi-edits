"use client";

import { Footer } from "@/components/footer";
import { Navbar } from "@/components/navbar";
import { useHighlight } from "@/hooks/useHighlight";
import { motion } from "framer-motion";
import {
  ArrowLeftRight, AudioWaveform, ChevronRight, Film, FolderOpen, Hand, Layers, LayoutGrid, Mic, MousePointer2,
  MoveHorizontal, Music, Palette, Plus, Scissors, Search, Settings2, Share2, SlidersHorizontal, Trash2, Undo2, Unlink,
  Upload, ZoomIn,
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
                    <GuideItem icon={<Plus size={18} />} title="+" desc="Start a new edit: Video goes straight to picking clips; Audio picks a sound or records one. Holding mi. Edits' icon on your home screen offers New Edit too." />
                    <GuideItem icon={<ChevronRight size={18} />} title="Swipe the Pill" desc="Right for Recently Deleted, left for Settings. Hold it, or tap search, to find a project by name." />
                    <GuideItem icon={<MousePointer2 size={18} />} title="Tap or Hold a Project" desc="Tap to open it; hold it for Open, Rename and Delete Project. In the list, swipe a row left to delete it. A deleted project waits in Recently Deleted, with Undo." />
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
                One Pill along the bottom, never more than five buttons. With nothing selected it holds Split, Add, Play,
                Export and Settings; select something and it turns into that thing&apos;s tools, with More for the rest.
              </p>
              <div className="grid sm:grid-cols-2 gap-6 text-left">
                <GuideItem icon={<Undo2 size={18} />} title="Swipe Right or Left" desc="Undo or redo. Every panel also has undo and redo buttons in its corner." />
                <GuideItem icon={<ChevronRight size={18} className="-rotate-90" />} title="Swipe Up" desc="Back to your projects. Back closes a panel first, then the selection, then the project." />
                <GuideItem icon={<Scissors size={18} />} title="Split" desc="Cuts the clip under the playhead, with nothing to select first." />
                <GuideItem icon={<Settings2 size={18} />} title="Settings" desc="The project's cover, name (tap to rename), shape or loudness, and Delete Project." />
              </div>
            </motion.div>

            {/* Timeline */}
            <motion.div id="timeline" {...fadeInUp} className="space-y-8">
              <Heading icon={<Film size={24} />} title="The Timeline" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                The preview on top, the timeline below. The playhead stays in the middle and the edit slides under it.
                Drag the bar between them to give either more room; the timeline keeps that height and scrolls.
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
                <GuideItem icon={<ArrowLeftRight size={18} />} title="Transitions" desc="Tap the round button in the gap between two clips: None, Fade, Dissolve, Fade to Black or Fade to White, and how long." />
                <div id="clip-tools">
                  <GuideItem icon={<SlidersHorizontal size={18} />} title="Clip Tools" desc="Speed (0.25× to 4×, the pitch kept), Filter (brightness, contrast, saturation, warmth, tint), Volume, and in More: Transition, Detach Audio, Duplicate, Delete." />
                </div>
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
                <GuideItem icon={<MoveHorizontal size={18} />} title="Move a Sound" desc="Hold it and slide it along its lane. Tap it for Volume, Fades, Speed and More." />
              </div>
            </motion.div>

            {/* Audio editor */}
            <motion.div id="audio-editor" {...fadeInUp} className="space-y-8">
              <Heading icon={<AudioWaveform size={24} />} title="The Audio Editor" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                One big waveform. Hold and drag on it to select a region, then Delete it, Keep only it, or Split at its
                edges. Tap a piece for Volume, Fades and Speed and Pitch (pitch in semitones, apart from speed). The
                project&apos;s Settings can Even Out Loudness on export.
              </p>
            </motion.div>

            {/* Export */}
            <motion.div id="export" {...fadeInUp} className="space-y-8">
              <Heading icon={<Upload size={24} />} title="Export" />
              <p className="text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">
                Pick a quality (Small 720p, Standard 1080p, Best up to 4K 60) and a format, and see about how big it will
                be. Video: MP4, MOV, WebM, MKV or GIF. Audio: MP3, M4A, WAV, FLAC, Opus or OGG. An export keeps running
                while you use other apps, with a notification to follow or cancel it, and goes where Settings › Export ›
                Save To says.
              </p>
              <p className="text-base text-on-surface-variant leading-relaxed font-medium">
                The preview plays a dissolve as a dip through black, and plays sound without its fades; the export has them exactly.
              </p>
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
                <SettingItem title="Copy Media" desc="Keep a copy of every added file in mi. Edits, so projects work even if the original is moved or deleted. Off by default: projects point at your files." />
                <SettingItem title="Kept Media" desc="How much space mi. Edits' own copies and recordings take. They go once no project (in Recently Deleted too) uses them." />
              </SettingsSection>
              <SettingsSection title="Export" icon={<Upload size={18} />}>
                <SettingItem title="Save To" desc="Gallery (Movies, Music or Pictures, in a mi. Edits folder), a folder you pick, or Ask Every Time. Android 8 and 9 always ask." />
              </SettingsSection>
              <SettingsSection title="Look & Feel" icon={<Palette size={18} />}>
                <SettingItem title="Theme" desc="Light, Dark (the default), or System." />
                <SettingItem title="Pure Black" desc="True black backgrounds in dark mode, for OLED screens." />
                <SettingItem title="Accent Color" desc="Adaptive (your wallpaper's colors, Android 12+), Gray, Blue, Green, Red, Orange, Yellow, Purple or Magenta (the default)." />
                <SettingItem title="Font Size" desc="The app's text size, from 80% to 120%." />
                <SettingItem title="Font" desc="Standard (Google Sans Flex), Rounded, or your phone's own font." />
                <SettingItem title="Pan Overflowed Text" desc="Text that doesn't fit slides to show the rest, in the places you pick." />
                <SettingItem title="Corners" desc="Square, Soft or Round." />
                <SettingItem title="List Spacing" desc="Compact, Normal or Airy." />
                <SettingItem title="List Style" desc="Table (the default) or Cards, for the project list and Recently Deleted." />
                <SettingItem title="Status Bar" desc="Show or hide the phone's status bar." />
                <SettingItem title="Rotate Screen" desc="Turn mi. Edits sideways with your phone." />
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

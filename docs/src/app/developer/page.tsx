"use client";

import { Footer } from "@/components/footer";
import { Navbar } from "@/components/navbar";
import { useHighlight } from "@/hooks/useHighlight";
import { motion } from "framer-motion";
import { Boxes, Clapperboard, Cpu, FolderOpen, Hammer, LayoutGrid, MonitorPlay, TestTube2 } from "lucide-react";
import { GITHUB_URL } from "@/site";

export default function DeveloperDocs() {
  useHighlight();
  const fadeInUp = { initial: { opacity: 0, y: 20 }, whileInView: { opacity: 1, y: 0 }, viewport: { once: true }, transition: { duration: 0.6 } };

  return (
    <main className="min-h-screen bg-surface-container-low text-on-surface transition-colors duration-300 overflow-x-hidden">
      <Navbar />
      <div className="pt-24 sm:pt-32 pb-20 px-6">
        <div className="max-w-4xl mx-auto">
          <motion.div {...fadeInUp} className="mb-16 text-center sm:text-left">
            <h1 className="text-4xl sm:text-6xl font-extrabold tracking-tighter mb-6">
              The <span className="text-primary italic">Developer</span> Guide
            </h1>
            <p className="text-lg sm:text-xl text-on-surface-variant leading-relaxed font-medium">
              How mi. Edits is built: Kotlin, Jetpack Compose and Material 3 Expressive, Media3 for the preview and an
              LGPL-only FFmpeg for export. The full code standard is <a className="text-primary hover:underline" href={`${GITHUB_URL}/blob/main/CLAUDE.md`}>CLAUDE.md</a>.
            </p>
          </motion.div>

          <section className="space-y-20">
            <Block id="building" icon={<Hammer size={24} />} title="Building">
              <p>Requires Android Studio (or JDK 17+ with the Android SDK and NDK). FFmpeg isn&apos;t in the repository: build it once.</p>
              <Code>{`git clone ${GITHUB_URL}.git
cd mi-edits
ffmpeg/build.sh                # FFmpeg 7.1, LGPL only, arm64 (into app/src/main/jniLibs)
./gradlew installDebug         # build and install on a connected device
./gradlew testDebugUnitTest    # run the unit tests`}</Code>
              <p>The debug build installs beside the release app as &ldquo;mi. Edits dev&rdquo;. Release APKs are named mi-edits-&lt;version&gt;-release.apk.</p>
            </Block>

            <Block id="packages" icon={<Boxes size={24} />} title="Packages">
              <ul className="list-disc pl-6 space-y-2">
                <li><strong>projects/</strong>: the saved format (<code>Project.kt</code>), every edit as a pure <code>Project → Project</code> function (<code>Timeline.kt</code>), the home list and Recently Deleted rules, and the store.</li>
                <li><strong>editor/</strong>: the open project&apos;s state and undo history, the editor screen, the timeline (gestures and drawing), the editor Pill, its panels, the preview and the recorder.</li>
                <li><strong>export/</strong>: the export plan (a project and choices in, the ffmpeg command out: pure and tested) and the foreground service that runs and saves it.</li>
                <li><strong>media/</strong>: running ffmpeg, probing files, thumbnails, waveforms and mi. Edits&apos; own copies and recordings.</li>
                <li><strong>home/</strong>, <strong>deleted/</strong>, <strong>onboarding/</strong>, <strong>update/</strong>, and the shell: <strong>data/</strong> (settings, JSON storage, backup), <strong>ui/</strong>.</li>
              </ul>
            </Block>

            <Block id="format" icon={<Clapperboard size={24} />} title="The Project Format">
              <p>
                A project points at media in mi. Edits&apos; own folder (<code>file://</code>): every file added is copied in
                (and a project made before that has its files copied in when it&apos;s opened), and recordings are made
                there. Nothing ever changes a user&apos;s file. The
                format changes only by adding fields with defaults, and enums keep their saved names, so older and newer
                versions read each other&apos;s projects and backups.
              </p>
            </Block>

            <Block id="ui" icon={<LayoutGrid size={24} />} title="UI Reference">
              <p>The pieces every screen is built from, and where they live (most are mi.&apos;s shared kit, copied from mi. Notes):</p>
              <ul className="list-disc pl-6 space-y-2">
                <li><strong>The main bar</strong> (<code>home/HomePill.kt</code>): Recently Deleted, the Pill (search, +, ⋮), Settings. The + is the accent itself, shaped by the Corners setting.</li>
                <li><strong>The editor Pill</strong> (<code>editor/EditorPill.kt</code>): five 52dp tools; swipes for undo, redo and back. It grows out of the home bar&apos;s Pill.</li>
                <li><strong>Editor panels</strong> (<code>editor/EditorPanel.kt</code>, <code>ToolPanels.kt</code>): bottom panels with a handle, undo and redo, and a close button.</li>
                <li><strong>The timeline</strong> (<code>editor/TimelineView.kt</code> gestures, <code>TimelineDraw.kt</code> drawing).</li>
                <li><strong>Sheets</strong> (<code>ui/OverlaySheet.kt</code>, <code>ui/common/SheetParts.kt</code>): Settings and Recently Deleted, with their search Pill.</li>
                <li><strong>Settings rows</strong> (<code>ui/settings/SettingsKit.kt</code>): <code>Item</code>, <code>SwitchItem</code>, <code>ChoiceItem</code>, <code>SliderItem</code>, <code>ExpandItem</code>.</li>
                <li><strong>Dialogs and notices</strong> (<code>ui/Dialogs.kt</code>, <code>ui/common/M3.kt</code>, <code>ui/common/UndoBar.kt</code>): <code>ModalFrame</code>, <code>DialogCard</code>, the Undo pill.</li>
                <li><strong>Lists</strong> (<code>ui/common/SwipeActionRow.kt</code>, <code>Ui.kt</code>&apos;s <code>listRow</code>): Table or Cards, swipe to act.</li>
              </ul>
            </Block>

            <Block id="files" icon={<FolderOpen size={24} />} title="Who Owns Each File">
              <p>Every file mi. Edits writes has an owner, and goes when its owner does:</p>
              <ul className="list-disc pl-6 space-y-2">
                <li><code>files/data/*.json</code> (settings, projects): the app; written whole (a temp file, then renamed). A file that can&apos;t be read is kept aside as <code>.broken-&lt;time&gt;</code>.</li>
                <li><code>files/media/</code> (copies, recordings): the projects that use them; <code>MediaFiles.clean</code> deletes any no project (in Recently Deleted too) uses, at launch and when projects are deleted for good.</li>
                <li><code>cache/ffmpeg-in/</code> (picked files copied for one ffmpeg run): that run; deleted when it ends, and at launch when no export is running.</li>
                <li><code>cache/exports/</code> (an export being made): the export; deleted once it&apos;s saved, and at launch.</li>
                <li><code>cache/waves/</code> (waveform peaks): a cache, decoded once per file; Android clears it when space runs low.</li>
                <li><code>cache/updates/</code> (a downloaded update): the update; deleted at the next launch.</li>
              </ul>
            </Block>

            <Block id="ffmpeg" icon={<Cpu size={24} />} title="FFmpeg">
              <p>
                <code>ffmpeg/build.sh</code> builds FFmpeg with only the decoders, encoders, formats and filters mi. Edits
                uses, LGPL only (so the app stays MIT), with video encoded by FFmpeg&apos;s own MPEG-4 encoder, WebM by libvpx and
                MP3 by LAME. It runs as its own process from the app&apos;s native library folder. Picked files are copied
                into the cache for each run, since a child process can&apos;t read MediaProvider&apos;s handles. It&apos;s linked for
                16 KB memory pages.
              </p>
            </Block>

            <Block id="preview" icon={<MonitorPlay size={24} />} title="The Preview">
              <p>
                Media3&apos;s CompositionPlayer plays the edit while you work: each clip&apos;s cut, speed, pitch, colour and volume,
                fitted into the project&apos;s frame, with the sound lanes mixed under it. Transitions show as a dip through
                black or white; the export has them exactly.
              </p>
            </Block>

            <Block id="tests" icon={<TestTube2 size={24} />} title="Tests">
              <p>
                Every rule has a unit test: the timeline&apos;s edits, the export plan&apos;s commands, the home and Recently Deleted rules,
                backups (Robolectric), the FFmpeg build&apos;s lists against what the export uses, updates and What&apos;s New. Run
                them with <code>./gradlew testDebugUnitTest</code> before anything is called done.
              </p>
            </Block>
          </section>
        </div>
      </div>
      <Footer />
    </main>
  );
}

function Block({ id, icon, title, children }: { id: string, icon: React.ReactNode, title: string, children: React.ReactNode }) {
  return (
    <motion.div id={id} initial={{ opacity: 0, y: 20 }} whileInView={{ opacity: 1, y: 0 }} viewport={{ once: true }} transition={{ duration: 0.6 }} className="space-y-6 scroll-mt-28">
      <div className="flex items-center justify-center sm:justify-start gap-3">
        <div className="p-2 rounded-xl bg-primary-container text-on-primary-container">{icon}</div>
        <h2 className="text-2xl sm:text-3xl font-bold tracking-tight">{title}</h2>
      </div>
      <div className="space-y-4 text-base sm:text-lg text-on-surface-variant leading-relaxed font-medium">{children}</div>
    </motion.div>
  );
}

function Code({ children }: { children: string }) {
  return <pre className="p-5 rounded-2xl bg-surface-container-high border border-outline-variant text-sm overflow-x-auto text-on-surface"><code>{children}</code></pre>;
}

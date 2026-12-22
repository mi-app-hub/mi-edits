"use client";

import { Navbar } from "@/components/navbar";
import { Footer } from "@/components/footer";

const UPDATED = "December 21, 2026";

function Section({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="space-y-3">
      <h2 className="text-xl sm:text-2xl font-bold tracking-tight">{title}</h2>
      <div className="space-y-3 text-base leading-relaxed text-on-surface-variant">{children}</div>
    </section>
  );
}

export default function Privacy() {
  return (
    <main className="min-h-screen bg-surface-container-low text-on-surface transition-colors duration-300 overflow-x-hidden">
      <Navbar />
      <div className="pt-24 sm:pt-32 pb-20 px-6">
        <article className="max-w-3xl mx-auto space-y-12">
          <header className="space-y-4">
            <h1 className="text-4xl sm:text-6xl font-extrabold tracking-tighter">
              Privacy <span className="text-primary italic">Policy</span>
            </h1>
            <p className="text-sm text-on-surface-variant font-medium">Last updated {UPDATED}</p>
            <p className="text-lg leading-relaxed text-on-surface-variant">
              mi. Edits does not collect, store or share any personal data. There are no accounts, no analytics, no
              advertising and no crash reporting. Your videos, sounds, photos and projects stay on your device.
            </p>
          </header>

          <Section title="What stays on your device">
            <p>
              Your projects, settings, recordings and the copies mi. Edits keeps of the photos, videos and sounds you add
              to a project are stored only in mi. Edits&apos; private storage on your phone. They are never uploaded. mi.
              Edits never changes your own media files: it works on its copies. Editing, previewing and exporting all
              happen on your phone, and so does the Converter: files are converted on your phone and never sent to a
              server. Select Subject, Erase, Isolate, Enhance and Fill Border (in the photo editor) use small models run on your phone (each
              downloaded once, see below): the photo is never sent anywhere. What Erase, Isolate, Enhance and Fill Border make is kept with the
              project and deleted with it. The downloaded models can be deleted in Settings → Photo Tools, and are deleted
              with everything else when you uninstall mi. Edits. Your saved Looks and imported .cube files stay in mi. Edits&apos; private storage too.
            </p>
            <p>
              Exports are saved only where you choose: the gallery, a folder you pick, or a file you name. Backing up
              creates a file only where you choose to save it. A project deleted for good (from Recently Deleted, or
              when its time there is up) leaves nothing behind in mi. Edits: its preview pictures, waveforms, copies of
              its media and the permission to read its files all go with it, and so does everything mi. Edits kept of a
              photo or video you delete from your phone. You can delete everything with Settings → Backup &amp; Reset →
              Wipe All Data, or by uninstalling mi. Edits.
            </p>
          </Section>

          <Section title="Connections mi. Edits makes">
            <p>
              The only connection is to <strong>GitHub</strong> (api.github.com, and github.com and its download servers for the files themselves), to check whether a new version of mi.
              Edits is available, to show its release notes after an update, to download the update if you choose to
              install it, and, the first time you use one of the photo editor&apos;s tools that runs a model (Select Subject, Erase, Isolate, Enhance or Fill Border) and agree, to download the model it
              needs (5 to 16 MB, from mi. Edits&apos; own GitHub), and, when you use one of them, at most once a day, to check
              whether a newer model is available (a newer one is only downloaded if you agree). GitHub receives your IP address and basic device information, as with any web request, under its
              own privacy policy. Nothing about your media or projects is sent.
            </p>
          </Section>

          <Section title="Bug reports">
            <p>
              When something goes wrong (mi. Edits closes unexpectedly, an export fails, the preview can&apos;t play a
              clip), mi. Edits shows what happened and offers <strong>Report</strong>. A crash is noted on your phone only,
              so it can be shown the next time you open mi. Edits. Report opens a new issue on mi. Edits&apos; GitHub in
              your browser, filled in with the error, the last few things you did (such as &ldquo;Opened export&rdquo;,
              never names or files), the app version, and your phone&apos;s model and Android version. File names, paths
              and addresses are removed. Nothing is sent unless you submit the issue yourself, and you can read and change
              it first. Issues on GitHub are public.
            </p>
          </Section>

          <Section title="Permissions">
            <p>mi. Edits only asks for a permission when you use a feature that needs it:</p>
            <ul className="list-disc pl-6 space-y-2">
              <li><strong>Microphone</strong>: recording voiceovers and sounds. Recordings stay on your phone.</li>
              <li><strong>Notifications</strong>: an export&apos;s progress while you use other apps, and when it&apos;s saved.</li>
              <li><strong>Install apps</strong>: installing mi. Edits updates you choose to download.</li>
              <li><strong>Photos and videos</strong>: showing your gallery inside mi. Edits (the Gallery page), so you can start a project from a photo or video. On Android 14 and newer you can share only some of them. They&apos;re read on your phone and never sent anywhere. mi. Edits deletes one from your phone only when you choose Delete, and Android asks you first; on Android 11 and newer it goes to your phone&apos;s trash, where it can be restored for 30 days.</li>
              <li><strong>Storage</strong> (Android 9 and older): saving exports and deleting photos you choose to delete; (Android 12 and older): showing your gallery.</li>
            </ul>
            <p>Two more are granted without asking, as Android does for them: keeping an export running in the background, and keeping the phone awake while an export runs (so it finishes with the screen off); it lets the phone sleep the moment the export ends.</p>
            <p>Files you pick are read through Android&apos;s own picker, which gives mi. Edits only those files.</p>
          </Section>

          <Section title="Children">
            <p>mi. Edits does not collect personal data from anyone, including children.</p>
          </Section>

          <Section title="Changes and contact">
            <p>
              If this policy changes, the new version will be posted on this page with a new date. Questions? Open an
              issue on <a className="text-primary hover:underline" href="https://github.com/mi-app-hub/mi-edits/issues" target="_blank" rel="noopener noreferrer">GitHub</a>.
            </p>
          </Section>
        </article>
      </div>
      <Footer />
    </main>
  );
}

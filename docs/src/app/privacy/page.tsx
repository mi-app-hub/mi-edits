"use client";

import { Navbar } from "@/components/navbar";
import { Footer } from "@/components/footer";

const UPDATED = "November 26, 2026";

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
              advertising and no crash reporting. Your videos, sounds and projects stay on your device.
            </p>
          </header>

          <Section title="What stays on your device">
            <p>
              Your projects, settings, recordings and the copies mi. Edits keeps (Copy Media, and files opened with or
              shared to mi. Edits) are stored only in mi. Edits&apos; private storage on your phone. They are never uploaded.
              A project only points at your own media files and never changes them. Editing, previewing and exporting all
              happen on your phone.
            </p>
            <p>
              Exports are saved only where you choose: the gallery, a folder you pick, or a file you name. Backing up
              creates a file only where you choose to save it. You can delete everything with Settings → Backup &amp;
              Reset → Wipe All Data, or by uninstalling mi. Edits.
            </p>
          </Section>

          <Section title="Connections mi. Edits makes">
            <p>
              The only connection is to <strong>GitHub</strong> (api.github.com), to check whether a new version of mi.
              Edits is available, to show its release notes after an update, and to download the update if you choose to
              install it. GitHub receives your IP address and basic device information, as with any web request, under its
              own privacy policy. Nothing about your media or projects is sent.
            </p>
          </Section>

          <Section title="Permissions">
            <p>mi. Edits only asks for a permission when you use a feature that needs it:</p>
            <ul className="list-disc pl-6 space-y-2">
              <li><strong>Microphone</strong>: recording voiceovers and sounds. Recordings stay on your phone.</li>
              <li><strong>Notifications</strong>: an export&apos;s progress while you use other apps, and when it&apos;s saved.</li>
              <li><strong>Install apps</strong>: installing mi. Edits updates you choose to download.</li>
              <li><strong>Storage</strong> (Android 9 and older): saving exports.</li>
            </ul>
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

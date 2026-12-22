"use client";

import { motion } from "framer-motion";
import { Download, ChevronRight, Zap, Palette, Shield, Sparkles, Scissors, Music, Share } from "lucide-react";
import { Navbar } from "@/components/navbar";
import { Footer } from "@/components/footer";
import { GITHUB_URL, getAssetPath } from "@/site";
import { DeviceMockup } from "@/components/device-mockup";


export default function Home() {

  return (
    <main className="min-h-screen bg-surface-container-low text-on-surface overflow-x-hidden transition-colors duration-300">
      <Navbar />

      {/* Hero Section */}
      <section className="pt-32 sm:pt-48 pb-16 sm:pb-20 px-6 relative">
        <div className="absolute top-20 left-1/2 -translate-x-1/2 w-full max-w-[600px] h-[300px] sm:h-[600px] bg-primary/10 rounded-full blur-[80px] sm:blur-[120px] -z-10" />

        <div className="max-w-6xl mx-auto grid lg:grid-cols-2 gap-12 sm:gap-16 items-center text-center lg:text-left">
          <motion.div initial={{ opacity: 0, y: 20 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.6 }}>
            <div className="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-primary-container text-primary text-[10px] sm:text-xs font-bold tracking-widest uppercase mb-6 border border-primary/20">
               <Sparkles size={14} />
               0.1 · For Android
            </div>
            <h1 className="text-4xl sm:text-6xl lg:text-7xl font-extrabold tracking-tighter mb-6 leading-[1.1]">
              Edit in your <span className="text-primary italic">pocket</span>. Nothing leaves it.
            </h1>
            <p className="text-base sm:text-xl text-on-surface-variant mb-8 max-w-lg mx-auto lg:mx-0 leading-relaxed font-medium">
              A simple, private video and audio editor built around one Pill at the bottom of the screen. Cut and trim
              clips, add music and voiceovers, join them with transitions, tidy up a recording, and export at the quality
              you want. Your media never leaves your phone.
            </p>
            <div className="flex flex-col sm:flex-row justify-center lg:justify-start gap-4">
              <a href="#download" className="flex items-center justify-center gap-2 bg-primary text-on-primary px-8 py-4 rounded-2xl font-bold text-lg hover:shadow-xl hover:shadow-primary/25 transition-all active:scale-95">
                <Download size={20} />
                Download APK
              </a>
              <a href={GITHUB_URL} className="flex items-center justify-center gap-2 bg-surface-container-high px-8 py-4 rounded-2xl font-bold text-lg hover:bg-surface-container-highest transition-all border border-outline-variant">
                View on GitHub
                <ChevronRight size={20} />
              </a>
            </div>
          </motion.div>

          <motion.div
            initial={{ opacity: 0, scale: 0.9 }}
            animate={{ opacity: 1, scale: 1 }}
            transition={{ duration: 0.8, delay: 0.2 }}
            className="relative flex justify-center lg:justify-end mt-8 lg:mt-0"
          >
            <DeviceMockup src="/images/homepage.jpg" color="blue" />
          </motion.div>
        </div>
      </section>

      {/* Quick Specs Section */}
      <section className="py-16 sm:py-24 border-y border-outline-variant bg-surface-container">
        <div className="max-w-6xl mx-auto px-6 grid sm:grid-cols-2 md:grid-cols-3 gap-8 sm:gap-12">
           <FeatureBrief icon={<Zap size={24} />} title="Gestures First" desc="Swipe the Pill to undo, redo and go back. Drag, pinch and hold the timeline." />
           <FeatureBrief icon={<Palette size={24} />} title="Material You" desc="Colors from your accent or your wallpaper, with a pure black dark mode." />
           <FeatureBrief icon={<Shield size={24} />} title="Private by Design" desc="No accounts, no tracking. Your originals are never changed and never uploaded." />
        </div>
      </section>

      {/* Detailed Features */}
      <div className="space-y-16 sm:space-y-24 py-24 sm:py-32">
        <FeatureDetail
          icon={<Scissors size={22} />}
          tag="Video"
          tagColor="text-primary bg-primary-container border-primary/20"
          title="A timeline made for thumbs."
          description="The playhead stays in the middle while the edit slides under your finger. Tap a clip and the Pill turns into its tools; tap the round button between two clips for a transition."
          bullets={["Split at the playhead, no selecting first", "Speed, colour, volume and fades per clip", "Fade, dissolve, fade to black or white", "Every shape: 9:16, 1:1, 4:5, 16:9 or the clip's own"]}
        />
        <FeatureDetail
          icon={<Music size={22} />}
          tag="Sound"
          tagColor="text-tertiary bg-tertiary-container border-tertiary/20"
          title="Music and voice, on their own lanes."
          description="Music, a video's sound and voiceovers recorded in the app each get their own lane under the video, so nothing crowds anything else. The audio editor fixes a recording in a few taps."
          bullets={["Record voiceovers in the app", "Detach a clip's sound to move it", "Select a region of a sound to delete or keep it", "Speed and pitch, apart from each other"]}
        />
        <FeatureDetail
          icon={<Share size={22} />}
          tag="Export"
          tagColor="text-secondary bg-secondary-container border-secondary/20"
          title="Out in the format you need."
          description="Exports use your phone's own hardware encoder and keep running while you use other apps, with a notification to follow them. They go to your gallery, a folder you pick, or wherever you say."
          bullets={["Small, Standard or Best, up to 4K 60", "MP4, MOV, WebM, MKV and GIF", "MP3, M4A, WAV, FLAC, Opus and OGG", "Open with or share from any app to start"]}
        />
      </div>

      {/* Download CTA */}
      <section id="download" className="py-20 sm:py-40 bg-primary-container text-on-primary-container rounded-[2rem] sm:rounded-[4rem] mx-4 mb-20 relative overflow-hidden">
        <div className="absolute top-0 left-0 w-full h-full opacity-40 pointer-events-none">
           <div className="absolute top-[-10%] left-[-10%] w-[40%] h-[40%] bg-primary rounded-full blur-[120px]" />
           <div className="absolute bottom-[-10%] right-[-10%] w-[40%] h-[40%] bg-tertiary rounded-full blur-[120px]" />
        </div>
        <div className="max-w-3xl mx-auto px-6 text-center relative z-10">
          <h2 className="text-4xl sm:text-6xl font-extrabold mb-8 tracking-tighter">Ready to cut?</h2>
          <p className="text-lg sm:text-xl opacity-70 mb-12 font-medium">
            Download the latest APK for Android and make your first edit in a minute.
          </p>
          <div className="flex flex-col items-center gap-6">
             <a href={`${GITHUB_URL}/releases/latest`} className="group flex items-center gap-4 bg-primary text-on-primary px-8 py-4 sm:px-12 sm:py-6 rounded-2xl sm:rounded-3xl font-black text-xl sm:text-2xl hover:scale-105 active:scale-95 transition-all shadow-2xl shadow-primary/30">
               <Download size={28} />
               Install Latest APK
             </a>
             <span className="text-sm opacity-40 font-bold tracking-widest uppercase">Requires Android 8.0+ (64-bit)</span>
          </div>
        </div>
      </section>

      <MoreApps />

      <Footer />
    </main>
  );
}

/**
 * The other mi. apps (the mi. brand standard's list of apps), released or not yet, each linking to its own site
 * (mi-app-hub.github.io/mi-<app>, the family's pattern). Their icons are copied into public/apps/, so nothing loads from
 * elsewhere.
 */
const OTHER_APPS = [
  { name: "mi. Browser", line: "A simple, private browser built around one Pill", icon: "/apps/mi-browser.png", href: "https://mi-app-hub.github.io/mi-browser/" },
  { name: "mi. Notes", line: "Notes in folders on one calm page", icon: "/apps/mi-notes.png", href: "https://mi-app-hub.github.io/mi-notes/" },
  { name: "mi. Budget", line: "Your purchases, budgets and subscriptions, private on your phone", icon: "/apps/mi-budget.png", href: "https://mi-app-hub.github.io/mi-budget/" },
  { name: "mi. Sports", line: "Live scores for the teams, players and leagues you follow", icon: "/apps/mi-sports.png", href: "https://mi-app-hub.github.io/mi-sports/" },
  { name: "mi. Weather", line: "Every detail of the weather where you are, all inside the app", icon: "/apps/mi-weather.png", href: "https://mi-app-hub.github.io/mi-weather/" },
];

function MoreApps() {
  return (
    <section className="max-w-6xl mx-auto px-6 pb-20">
      <h2 className="text-3xl sm:text-4xl font-extrabold tracking-tighter mb-8 text-center lg:text-left">More mi. Apps</h2>
      <div className="grid sm:grid-cols-3 gap-6">
        {OTHER_APPS.map((a) => (
          <a key={a.name} href={a.href} className="flex items-center gap-4 p-5 rounded-3xl bg-surface-container border border-outline-variant hover:bg-surface-container-high transition-colors">
            <img src={getAssetPath(a.icon)} alt={`${a.name} icon`} className="w-14 h-14 rounded-2xl shrink-0" />
            <div className="min-w-0">
              <div className="font-bold text-lg tracking-tight">{a.name}</div>
              <p className="text-sm text-on-surface-variant font-medium leading-snug">{a.line}</p>
            </div>
          </a>
        ))}
      </div>
    </section>
  );
}

function FeatureBrief({ icon, title, desc }: { icon: React.ReactNode, title: string, desc: string }) {
  return (
    <div className="space-y-3">
      <div className="bg-primary-container text-on-primary-container w-12 h-12 flex items-center justify-center rounded-full mb-4">
        {icon}
      </div>
      <h4 className="font-bold text-lg tracking-tight">{title}</h4>
      <p className="text-on-surface-variant leading-relaxed font-medium">{desc}</p>
    </div>
  );
}

function FeatureDetail({ icon, tag, tagColor, title, description, bullets }: { icon: React.ReactNode, tag: string, tagColor: string, title: string, description: string, bullets: string[] }) {
  return (
    <section className="max-w-6xl mx-auto px-6">
      <motion.div
        initial={{ opacity: 0, y: 20 }} whileInView={{ opacity: 1, y: 0 }} viewport={{ once: true }} transition={{ duration: 0.6 }}
        className="rounded-[2rem] sm:rounded-[3rem] bg-surface-container p-8 sm:p-14 grid lg:grid-cols-2 gap-10 items-center"
      >
        <div className="space-y-6 text-center lg:text-left">
          <span className={`inline-flex items-center gap-2 px-4 py-1.5 rounded-full text-[10px] sm:text-xs font-bold tracking-[0.2em] uppercase border ${tagColor}`}>
            {icon} {tag}
          </span>
          <h3 className="text-3xl sm:text-4xl lg:text-5xl font-extrabold tracking-tighter leading-tight">{title}</h3>
          <p className="text-base sm:text-xl text-on-surface-variant leading-relaxed font-medium">{description}</p>
        </div>
        <ul className="space-y-4 text-left">
          {bullets.map((b) => (
            <li key={b} className="flex items-center gap-3 font-bold text-on-surface text-sm sm:text-base">
              <div className="w-2 h-2 rounded-full shrink-0 bg-primary" />
              {b}
            </li>
          ))}
        </ul>
      </motion.div>
    </section>
  );
}

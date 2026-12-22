"use client";

import { Code2, FileText, Search as SearchIcon, Settings2, User, X } from "lucide-react";
import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";

interface SearchResult {
  title: string;
  type: "User Guide" | "Dev Guide" | "Settings" | "Architecture";
  href: string;
  excerpt: string;
}

const MOCK_DATA: SearchResult[] = [
  // User Guide sections
  { title: "Projects", type: "User Guide", href: "/user#projects", excerpt: "Your edits as a grid or a list: open, rename, search and delete." },
  { title: "The Home Pill", type: "User Guide", href: "/user#home-pill", excerpt: "Search, + for a new edit, ⋮; swipe right for Recently Deleted, left for Settings." },
  { title: "Open With and Share", type: "User Guide", href: "/user#open-with", excerpt: "Open or share a video or sound from another app and it becomes a new project." },
  { title: "The Editor Pill", type: "User Guide", href: "/user#editor-pill", excerpt: "Add, Record, Text, Settings, or a selected clip's tools; swipe right to undo, left to redo, up to go back." },
  { title: "Timeline", type: "User Guide", href: "/user#timeline", excerpt: "Drag to move through it, pinch to zoom, tap a clip to select it." },
  { title: "Trim", type: "User Guide", href: "/user#timeline", excerpt: "Drag a selected clip's handles, or More › Trim Start or Trim End to Playhead." },
  { title: "Reorder", type: "User Guide", href: "/user#timeline", excerpt: "Hold a clip and drag it, or More › Move Left and Move Right." },
  { title: "Transitions", type: "User Guide", href: "/user#transitions", excerpt: "Fade, dissolve, fade to black or white: tap the round button between two clips." },
  { title: "Clip Tools", type: "User Guide", href: "/user#clip-tools", excerpt: "Split, speed, filter, volume, fades, detach audio, duplicate, delete." },
  { title: "Music and Voiceover", type: "User Guide", href: "/user#sound", excerpt: "Music, a video's sound and voiceovers on their own lanes under the video." },
  { title: "Audio Editor", type: "User Guide", href: "/user#audio-editor", excerpt: "A big waveform: hold and drag to select a region, then delete, keep or split it." },
  { title: "Pitch", type: "User Guide", href: "/user#audio-editor", excerpt: "Shift a sound up or down in semitones, apart from its speed." },
  { title: "Export", type: "User Guide", href: "/user#export", excerpt: "Small, Standard or Best; MP4, MOV, WebM, MKV, GIF; MP3, M4A, WAV, FLAC, Opus, OGG." },
  { title: "Missing Media", type: "User Guide", href: "/user#missing", excerpt: "A moved or deleted file shows as Missing: More › Relink to find it again." },
  { title: "Gallery", type: "User Guide", href: "/user#more", excerpt: "Your phone's photos and videos: see one full screen, edit it, start a video with it, or delete it." },
  { title: "Folders", type: "User Guide", href: "/user#more", excerpt: "Sort projects into folders: the chips over your projects, and Move to Folder in a project's menu." },
  { title: "Recently Deleted", type: "User Guide", href: "/user#recently-deleted", excerpt: "Deleted projects stay 1 week, 30 days or 90 days. Your media files are never deleted." },
  { title: "Privacy Policy", type: "User Guide", href: "/privacy", excerpt: "mi. Edits collects no personal data. Your media never leaves your phone." },
  // Settings
  { title: "Layout", type: "Settings", href: "/user#setting-layout", excerpt: "Projects as a grid of covers or a list." },
  { title: "Kept Media", type: "Settings", href: "/user#setting-kept-media", excerpt: "How much space mi. Edits' own copies and recordings take." },
  { title: "Save To", type: "Settings", href: "/user#setting-save-to", excerpt: "The gallery's mi. Edits folders, a folder you pick, or ask every time." },
  { title: "Theme", type: "Settings", href: "/user#setting-theme", excerpt: "Light, Dark, or System." },
  { title: "Pure Black", type: "Settings", href: "/user#setting-pure-black", excerpt: "True black dark theme for OLED screens." },
  { title: "Accent Color", type: "Settings", href: "/user#setting-accent-color", excerpt: "Adaptive (wallpaper), Gray, Blue, Green, Red, Orange, Yellow, Purple or Magenta." },
  { title: "Font Size", type: "Settings", href: "/user#setting-font-size", excerpt: "The app's text size, 80% to 120%." },
  { title: "Font", type: "Settings", href: "/user#setting-font", excerpt: "Standard, rounded, or your phone's system font." },
  { title: "Corners", type: "Settings", href: "/user#setting-corners", excerpt: "Square, Soft, or Round." },
  { title: "List Spacing", type: "Settings", href: "/user#setting-list-spacing", excerpt: "Compact, Normal, or Airy." },
  { title: "List Style", type: "Settings", href: "/user#setting-list-style", excerpt: "Table or Cards for the project list and Recently Deleted." },
  { title: "Long Press to Search", type: "Settings", href: "/user#setting-long-press-to-search", excerpt: "Hold the Pill to search your projects." },
  { title: "Two-Finger Undo", type: "Settings", href: "/user#setting-two-finger-undo", excerpt: "Tap the timeline with two fingers to undo." },
  { title: "Keep Deleted Projects", type: "Settings", href: "/user#setting-keep-deleted-projects", excerpt: "1 week, 30 days, or 90 days." },
  { title: "Back Up", type: "Settings", href: "/user#setting-back-up", excerpt: "Save your projects, recordings and settings to one file." },
  { title: "Restore", type: "Settings", href: "/user#setting-restore", excerpt: "Add the projects and settings from a backup file." },
  // Dev Guide
  { title: "Building", type: "Dev Guide", href: "/developer#building", excerpt: "Build ffmpeg once with ffmpeg/build.sh, then ./gradlew installDebug." },
  { title: "Packages", type: "Architecture", href: "/developer#packages", excerpt: "projects, editor, export, media, home, deleted: one feature per package." },
  { title: "FFmpeg", type: "Architecture", href: "/developer#ffmpeg", excerpt: "An LGPL-only arm64 build with MediaCodec, run as its own process." },
  { title: "Preview", type: "Architecture", href: "/developer#preview", excerpt: "Media3 CompositionPlayer plays the edit while you work." },
];

export function Search() {
  const [isOpen, setIsOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<SearchResult[]>([]);
  const [mounted, setMounted] = useState(false);
  const searchRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    setMounted(true);
  }, []);

  useEffect(() => {
    if (query.trim() === "") {
      setResults([]);
      return;
    }
    const filtered = MOCK_DATA.filter(item =>
      item.title.toLowerCase().includes(query.toLowerCase()) ||
      item.excerpt.toLowerCase().includes(query.toLowerCase())
    );
    setResults(filtered);
  }, [query]);

  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === "k" && (e.metaKey || e.ctrlKey)) {
        e.preventDefault();
        setIsOpen(true);
      }
      if (e.key === "Escape") setIsOpen(false);
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, []);

  useEffect(() => {
    const handleClickOutside = (e: MouseEvent) => {
      if (searchRef.current && !searchRef.current.contains(e.target as Node)) {
        setIsOpen(false);
      }
    };
    if (isOpen) {
      document.addEventListener("mousedown", handleClickOutside);
      document.body.style.overflow = 'hidden';
    } else {
      document.body.style.overflow = '';
    }
    return () => {
      document.removeEventListener("mousedown", handleClickOutside);
      document.body.style.overflow = '';
    };
  }, [isOpen]);

  const handleResultClick = (e: React.MouseEvent, href: string) => {
    setIsOpen(false);

    // Check if we're navigating to an anchor on the current page
    const [path, hash] = href.split('#');
    const currentPath = window.location.pathname;
    const normalizedPath = currentPath.endsWith('/') ? currentPath.slice(0, -1) : currentPath;
    const targetPath = path.endsWith('/') ? path.slice(0, -1) : path;

    if (hash && (normalizedPath === targetPath || targetPath === "")) {
      e.preventDefault();
      const element = document.getElementById(hash);
      if (element) {
        // Use 'start' to ensure we see the top of the section
        element.scrollIntoView({ behavior: 'smooth', block: 'start' });

        // Add highlight effect
        element.classList.remove('highlight-section');
        // Trigger reflow
        void element.offsetWidth;
        element.classList.add('highlight-section');

        // Update URL without jump
        window.history.pushState(null, '', href);
      }
    }
  };

  const ModalContent = (
    <div className="fixed inset-0 z-[9999] bg-inverse-surface/40 backdrop-blur-md p-4 sm:p-4 flex items-start justify-center overflow-hidden">
      <div
        ref={searchRef}
        className="w-full max-w-2xl bg-surface-container-high rounded-4xl shadow-2xl border border-outline-variant overflow-hidden mt-12 sm:mt-20 flex flex-col max-h-[70vh] sm:max-h-[80vh]"
      >
        <div className="flex items-center p-4 sm:p-6 border-b border-outline-variant shrink-0">
          <SearchIcon className="text-on-surface-variant/80 mr-3 sm:mr-4" size={20} />
          <input
            autoFocus
            type="text"
            placeholder="Search..."
            className="flex-1 bg-transparent border-none outline-none text-lg sm:text-xl text-on-surface font-medium placeholder:text-on-surface-variant/60"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
          <button
            onClick={() => setIsOpen(false)}
            className="p-2 hover:bg-surface-container-high rounded-xl transition-colors ml-2"
          >
            <X size={20} className="text-on-surface-variant/80" />
          </button>
        </div>
        <div className="p-2 overflow-y-auto flex-1">
          {results.length > 0 ? (
            <div className="space-y-1">
              {results.map((result, idx) => (
                <Link
                  key={idx}
                  href={result.href}
                  onClick={(e) => handleResultClick(e, result.href)}
                  className="flex items-start gap-4 p-4 rounded-2xl hover:bg-surface-container-high transition-colors group"
                >
                  <div className="mt-1 p-2 rounded-lg bg-primary-container text-on-primary-container group-hover:bg-primary group-hover:text-on-primary transition-colors">
                    {result.type === "Settings" ? <Settings2 size={18} /> :
                      result.type === "Architecture" ? <Code2 size={18} /> :
                          result.type === "User Guide" ? <User size={18} /> : <FileText size={18} />}
                  </div>
                  <div className="flex-1 min-w-0">
                    <div className="flex items-center gap-2 mb-1">
                      <span className="font-bold text-on-surface truncate">{result.title}</span>
                      <span className="shrink-0 text-[9px] font-bold uppercase tracking-widest text-on-surface-variant/70 px-1.5 py-0.5 rounded-md border border-outline-variant">
                        {result.type}
                      </span>
                    </div>
                    <p className="text-xs sm:text-sm text-on-surface-variant line-clamp-2">{result.excerpt}</p>
                  </div>
                </Link>
              ))}
            </div>
          ) : query ? (
            <div className="p-12 text-center text-on-surface-variant/60">
              <p className="text-lg font-medium">No results found for &quot;{query}&quot;</p>
            </div>
          ) : (
            <div className="p-12 text-center text-on-surface-variant/60">
              <p className="text-sm font-medium">Try searching for &quot;Gestures&quot; or &quot;Tech Stack&quot;</p>
            </div>
          )}
        </div>
      </div>
    </div>
  );

  return (
    <>
      <button
        onClick={() => setIsOpen(true)}
        className="flex items-center justify-center gap-1 sm:gap-2 px-2 sm:px-4 py-2 rounded-xl bg-surface-container-high border border-outline-variant text-on-surface-variant/80 hover:bg-surface-container-highest transition-all text-xs sm:text-sm font-semibold w-full sm:max-w-sm"
      >
        <SearchIcon size={14} className="sm:size-4" />
        <span className="text-center">Search</span>
        <kbd className="hidden sm:inline-flex h-5 select-none items-center gap-1 rounded border border-outline-variant bg-surface-container-high px-1.5 font-mono text-[10px] font-bold opacity-100">
          <span className="text-xs">⌘</span>K
        </kbd>
      </button>

      {isOpen && mounted && createPortal(ModalContent, document.body)}
    </>
  );
}
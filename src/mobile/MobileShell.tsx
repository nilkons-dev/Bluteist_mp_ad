/**
 * The phone layout. It re-uses every desktop store, view and animated component; only the arrangement changes:
 *
 *   top bar (the real TopBar, compacted by mobile.css: brand · back · search · profile)
 *   page            the same views, in the same scroller
 *   mini player     cover · title · prev / play / next, a hairline of progress; tap = Now Playing
 *   bottom tabs     Home · Search · Library · Menu (Menu opens the full "Your Library" panel as a drawer)
 *   queue / room    the right rail, as a bottom sheet
 */
import { MayLikeRunner } from "../lib/recs/mayLike";
import { whenSongStarted } from "../lib/audio";
import { SmoothImg } from "../components/primitives";
import { PullToRefresh } from "./PullToRefresh";
import { OfflineBar } from "./OfflineBar";
import { useEffect, useRef, useState, type ReactNode, type RefObject } from "react";
import { Heart, HardDrive, Home, Library as LibraryIcon, Menu as MenuIcon, MoreHorizontal, Pause, Play, Search, SkipBack, SkipForward, X } from "lucide-react";
import { TopBar } from "../components/TopBar";
import { MobileMenu } from "./MobileMenu";
import { RightRail } from "../components/RightRail";
import { PlayerScreen } from "./PlayerScreen";
import { Dialog } from "../components/primitives";
import { FloatingWindows } from "../components/FloatingWindows";
import { PlaylistPicker } from "../components/PlaylistPicker";
import { ContextMenu } from "../components/ContextMenu";
import { Toasts } from "../components/Toasts";
import { CoverPlaceholder } from "../components/CoverPlaceholder";
import { FitText } from "../components/FitText";
import { usePlayer, shownTrack } from "../stores/player";
import { useUI } from "../stores/ui";
import { useLibrary } from "../stores/library";
import { isLikedIn } from "../lib/likedSet";
import { upgradeArtwork } from "../lib/artwork";
import { prewarmCover } from "../lib/palette";
import { fmtTime, shortTitle } from "../lib/format";
import { trackMenuItems } from "../lib/trackActions";
import { useMobileUI } from "./mobileUi";
import { installTabMemory, switchTab, useTab, type Tab } from "./tabMemory";

/** True while the on-screen keyboard is up (the viewport lost a big slice of its height). */
function useKeyboardOpen(): boolean {
  const [open, setOpen] = useState(false);
  useEffect(() => {
    let base = window.innerHeight;
    const check = (): void => {
      // Rotation changes the baseline; a keyboard only ever shrinks the height.
      if (window.innerHeight > base) base = window.innerHeight;
      setOpen(window.innerHeight < base * 0.78);
    };
    const onOrient = (): void => {
      base = window.innerHeight;
      check();
    };
    window.addEventListener("resize", check);
    window.addEventListener("orientationchange", onOrient);
    return () => {
      window.removeEventListener("resize", check);
      window.removeEventListener("orientationchange", onOrient);
    };
  }, []);
  return open;
}

function MiniPlayer() {
  const track = usePlayer(shownTrack);
  const playing = usePlayer((s) => s.playing);
  const buffering = usePlayer((s) => s.buffering);
  const position = usePlayer((s) => s.position);
  const duration = usePlayer((s) => s.duration);
  const toggle = usePlayer((s) => s.toggle);
  const next = usePlayer((s) => s.next);
  const prev = usePlayer((s) => s.prev);
  const seek = usePlayer((s) => s.seek);
  const toggleNowPlaying = useUI((s) => s.toggleNowPlaying);
  const openContextMenu = useUI((s) => s.openContextMenu);
  const swipe = useRef<{ x: number; y: number } | null>(null);
  const barRef = useRef<HTMLDivElement>(null);
  const [scrub, setScrub] = useState<number | null>(null); // 0..1 while the slider is being dragged
  const trackId = track?.id ?? "";
  const liked = useLibrary((s) => (trackId ? isLikedIn(s.liked, trackId) : false));
  const toggleLike = useLibrary((s) => s.toggleLike);
  const hiddenFor = useMobileUI((s) => s.miniHiddenFor);
  const hideMini = useMobileUI((s) => s.hideMini);
  const showMini = useMobileUI((s) => s.showMini);
  const [pull, setPull] = useState(0); // px the player is being pulled down
  const [leaving, setLeaving] = useState(false);

  // A pulled-away player comes back as soon as playback starts again (or another song begins).
  useEffect(() => {
    if (playing) showMini();
  }, [playing, trackId, showMini]);
  useEffect(() => setLeaving(false), [hiddenFor]);

  if (!track || hiddenFor === track.id) return null;
  const shownPos = scrub !== null && duration > 0 ? scrub * duration : position;
  const pct = duration > 0 ? Math.min(100, Math.max(0, (shownPos / duration) * 100)) : 0;

  const fractionAt = (clientX: number): number => {
    const r = barRef.current?.getBoundingClientRect();
    if (!r || r.width <= 0) return 0;
    return Math.min(1, Math.max(0, (clientX - r.left) / r.width));
  };

  return (
    <div
      className={`m-mini${pull !== 0 ? " is-pulling" : ""}${leaving ? " is-leaving" : ""}`}
      style={
        pull !== 0 && !leaving
          ? pull > 0
            ? { transform: `translate3d(0, ${pull}px, 0) scale(${1 - Math.min(0.04, pull / 3000)})`, opacity: Math.max(0.15, 1 - pull / 120) }
            : { transform: `translate3d(0, ${pull * 0.6}px, 0)`, opacity: 1 }
          : undefined
      }
      role="contentinfo"
      aria-label="Now playing"
    >
      <div className="m-mini-row">
        <button
          className="m-mini-main m-tap"
          onClick={toggleNowPlaying}
          aria-label="Open Now playing"
          onTouchStart={(e) => {
            swipe.current = { x: e.touches[0]?.clientX ?? 0, y: e.touches[0]?.clientY ?? 0 };
          }}
          onTouchMove={(e) => {
            const s0 = swipe.current;
            const t = e.touches[0];
            if (!s0 || !t) return;
            const dx = t.clientX - s0.x;
            const dy = t.clientY - s0.y;
            // The player follows the finger: down to put it away, up to open the full player.
            if (Math.abs(dy) > 8 && Math.abs(dy) > Math.abs(dx)) setPull(Math.max(-90, Math.min(dy, 160)));
            else if (pull) setPull(0);
          }}
          onTouchCancel={() => {
            swipe.current = null;
            setPull(0);
          }}
          onTouchEnd={(e) => {
            const s0 = swipe.current;
            swipe.current = null;
            const t = e.changedTouches[0];
            if (!s0 || !t) {
              setPull(0);
              return;
            }
            const dx = t.clientX - s0.x;
            const dy = t.clientY - s0.y;
            // Pulled down far enough: the bar is put away, and putting it away stops the song (the bar slides off, the
            // song pauses, and a press of play brings the bar back).
            if (dy > 64 && dy > Math.abs(dx)) {
              usePlayer.getState().setPlaying(false);
              setLeaving(true);
              window.setTimeout(() => {
                setPull(0);
                hideMini(track.id);
              }, 260);
              return;
            }
            setPull(0);
            // Swipe up: full-screen player. Swipe sideways: next / previous song.
            if (dy < -36 && Math.abs(dy) > Math.abs(dx)) toggleNowPlaying();
            else if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy)) {
              if (dx < 0) next(true);
              else prev();
            }
          }}
        >
          <span className="m-mini-art">
            {track.thumb ? (
              <SmoothImg key={track.id} src={upgradeArtwork(track.thumb, 200)} className="h-full w-full object-cover" />
            ) : (
              <CoverPlaceholder />
            )}
          </span>
          <span className="m-mini-meta animate-meta-in" key={`meta-${track.id}`}>
            <span className="block text-[14px] leading-[18px] font-semibold text-ink-hi">
              <FitText mode="auto" text={shortTitle(track.title)} full={track.title} />
            </span>
            <span className="block text-[12px] leading-[16px] text-[#b3b3b3]">
              <FitText mode="auto" text={track.artist} />
            </span>
          </span>
        </button>
        <div className="m-mini-ctl">
          <button className={`m-tap m-mini-btn${liked ? " is-liked" : ""}`} onClick={() => toggleLike(track)} aria-label={liked ? "Remove from Liked Songs" : "Add to Liked Songs"} aria-pressed={liked}>
            <Heart className="h-[21px] w-[21px]" fill={liked ? "currentColor" : "none"} />
          </button>
          <button className="m-tap m-mini-btn" onClick={prev} aria-label="Previous song">
            <SkipBack className="h-[22px] w-[22px]" fill="currentColor" />
          </button>
          <button className={`m-tap m-mini-play${buffering ? " is-loading" : ""}`} onClick={toggle} aria-label={playing ? "Pause" : "Play"}>
            {playing ? <Pause className="h-5 w-5" fill="currentColor" /> : <Play className="h-5 w-5 translate-x-[1px]" fill="currentColor" />}
          </button>
          <button className="m-tap m-mini-btn" onClick={() => next(true)} aria-label="Next song">
            <SkipForward className="h-[22px] w-[22px]" fill="currentColor" />
          </button>
          <button
            className="m-tap m-mini-btn"
            aria-label="More options (like, download, add to a playlist)"
            onClick={(e) => {
              const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
              openContextMenu(r.left, r.top, trackMenuItems(track));
            }}
          >
            <MoreHorizontal className="h-[22px] w-[22px]" />
          </button>
        </div>
      </div>

      {/* The song's timeline: elapsed on the left, what is left on the right; drag anywhere on the line to seek. */}
      <div className={`m-mini-seek${scrub !== null ? " is-scrubbing" : ""}`}>
        <span className="m-mini-time">{fmtTime(shownPos)}</span>
        <div
          ref={barRef}
          className="m-mini-track"
          role="slider"
          aria-label="Seek"
          aria-valuemin={0}
          aria-valuemax={Math.max(1, Math.round(duration))}
          aria-valuenow={Math.round(shownPos)}
          onPointerDown={(e) => {
            if (duration <= 0) return;
            (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
            setScrub(fractionAt(e.clientX));
          }}
          onPointerMove={(e) => {
            if (scrub !== null) setScrub(fractionAt(e.clientX));
          }}
          onPointerUp={(e) => {
            if (scrub === null) return;
            const f = fractionAt(e.clientX);
            setScrub(null);
            seek(Math.min(duration, f * duration)); // the song is sought once, on release
          }}
          onPointerCancel={() => setScrub(null)}
        >
          <div className="m-mini-fill" style={{ width: `${pct}%` }} />
          <div className="m-mini-knob" style={{ left: `${pct}%` }} />
        </div>
        <span className="m-mini-time">-{fmtTime(Math.max(0, duration - shownPos))}</span>
      </div>
    </div>
  );
}

function BottomNav() {
  const viewName = useUI((s) => s.view.name);
  const lyricsCenter = useUI((s) => s.lyricsCenter);
  const navigate = useUI((s) => s.navigate);
  const drawerOpen = useMobileUI((s) => s.drawerOpen);
  const setDrawer = useMobileUI((s) => s.setDrawer);
  const tab = useTab((s) => s.tab);
  const item = (id: string, label: string, icon: ReactNode, active: boolean, onClick: () => void) => (
    <button key={id} className={`m-tab m-tap${active ? " is-on" : ""}`} aria-current={active ? "page" : undefined} onClick={onClick}>
      <span className="m-tab-ico">{icon}</span>
      <span className="m-tab-label">{label}</span>
    </button>
  );
  useEffect(() => {
    installTabMemory();
    // Opened with no connection: straight to the music on the phone (online, the app opens on Home as usual).
    if (!navigator.onLine && useUI.getState().view.name === "home") navigate({ name: "local" });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // The highlighted tab is the one you are in, wherever inside it you are (an album opened from Home is still Home).
  const onTab = (id: Tab): boolean => !drawerOpen && !lyricsCenter && tab === id && viewName !== "settings";
  return (
    <nav className="m-nav" aria-label="Main">
      {item("home", "Home", <Home className="h-[22px] w-[22px]" />, onTab("home"), () => switchTab("home"))}
      {item("local", "Local", <HardDrive className="h-[22px] w-[22px]" />, onTab("local"), () => switchTab("local"))}
      {item("search", "Search", <Search className="h-[22px] w-[22px]" />, onTab("search"), () => switchTab("search"))}
      {item("library", "Library", <LibraryIcon className="h-[22px] w-[22px]" />, onTab("library"), () => switchTab("library"))}
      {item("menu", "Menu", <MenuIcon className="h-[22px] w-[22px]" />, drawerOpen, () => setDrawer(!drawerOpen))}
    </nav>
  );
}

/** Slide-in panel holding the full "Your Library" sidebar (playlists, Liked, Downloads, Local music, Replay, ...). */
function Drawer() {
  const open = useMobileUI((s) => s.drawerOpen);
  const setDrawer = useMobileUI((s) => s.setDrawer);
  const view = useUI((s) => s.view);
  const firstView = useRef(view);
  // Choosing anything in the panel navigates; the panel then gets out of the way.
  useEffect(() => {
    if (view !== firstView.current) {
      firstView.current = view;
      setDrawer(false);
    }
  }, [view, setDrawer]);
  // Swipe left anywhere on the menu and it follows the finger out of the way (no need to reach the close button).
  const panel = useRef<HTMLDivElement>(null);
  const scrim = useRef<HTMLDivElement>(null);
  const drag = useRef<{ x: number; y: number; t: number; mode: "" | "h" | "v"; dx: number } | null>(null);
  const release = (): void => {
    const p = panel.current;
    const sc = scrim.current;
    if (p) {
      p.style.transition = "";
      p.style.transform = "";
      p.style.willChange = "";
    }
    if (sc) {
      sc.style.transition = "";
      sc.style.opacity = "";
    }
  };
  const swipe = {
    onTouchStart: (e: React.TouchEvent) => {
      const t = e.touches[0];
      drag.current = { x: t.clientX, y: t.clientY, t: performance.now(), mode: "", dx: 0 };
    },
    onTouchMove: (e: React.TouchEvent) => {
      const d = drag.current;
      const t = e.touches[0];
      if (!d || !t) return;
      const dx = t.clientX - d.x;
      const dy = t.clientY - d.y;
      if (!d.mode) {
        if (Math.abs(dx) < 10 && Math.abs(dy) < 10) return;
        d.mode = Math.abs(dx) > Math.abs(dy) * 1.2 && dx < 0 ? "h" : "v";
      }
      if (d.mode !== "h") return;
      d.dx = Math.min(0, dx);
      const p = panel.current;
      const sc = scrim.current;
      if (p) {
        p.style.transition = "none";
        p.style.willChange = "transform";
        p.style.transform = `translate3d(${d.dx}px,0,0)`;
      }
      if (sc) {
        sc.style.transition = "none";
        sc.style.opacity = String(Math.max(0, 1 + d.dx / (window.innerWidth * 0.9)));
      }
    },
    onTouchEnd: () => {
      const d = drag.current;
      drag.current = null;
      if (!d || d.mode !== "h") return;
      const fast = d.dx / Math.max(1, performance.now() - d.t) < -0.5; // px per ms
      if (d.dx < -window.innerWidth * 0.28 || (fast && d.dx < -40)) {
        release(); // the panel glides on from where the finger let go
        setDrawer(false);
      } else {
        release();
      }
    },
    onTouchCancel: () => {
      drag.current = null;
      release();
    },
  };
  return (
    <div className={`m-drawer${open ? " is-open" : ""}`} aria-hidden={!open}>
      <div ref={scrim} className="m-scrim" onClick={() => setDrawer(false)} />
      <div ref={panel} className="m-drawer-panel" role="dialog" aria-label="Menu" {...swipe}>
        <div className="m-drawer-head">
          <span className="text-[13px] font-semibold uppercase tracking-[0.14em] text-ink-faint">Menu</span>
          <button className="m-tap grid h-10 w-10 place-items-center rounded-full bg-ink-hi/[0.07]" onClick={() => setDrawer(false)} aria-label="Close menu">
            <X className="h-5 w-5" />
          </button>
        </div>
        <div className="m-drawer-body">{open && <MobileMenu />}</div>
      </div>
    </div>
  );
}

/** The right rail (queue / room) as a bottom sheet. */
function QueueSheet() {
  const panel = useUI((s) => s.rightPanel);
  const open = panel !== "details";
  const close = (): void => useUI.setState({ rightPanel: "details" });
  const startY = useRef<number | null>(null);
  const [dy, setDy] = useState(0);
  if (!open) return null;
  return (
    <div className="m-sheet-wrap">
      <div className="m-scrim" onClick={close} />
      <div
        className="m-sheet animate-pop-in"
        style={dy ? { transform: `translateY(${dy}px)`, transition: "none" } : undefined}
        role="dialog"
        aria-label={panel === "room" ? "Room" : "Queue"}
      >
        <div
          className="m-sheet-grab"
          onTouchStart={(e) => {
            startY.current = e.touches[0]?.clientY ?? null;
          }}
          onTouchMove={(e) => {
            if (startY.current === null) return;
            setDy(Math.max(0, (e.touches[0]?.clientY ?? 0) - startY.current));
          }}
          onTouchEnd={() => {
            const far = dy > 110;
            startY.current = null;
            setDy(0);
            if (far) close();
          }}
        >
          <span />
        </div>
        <RightRail />
      </div>
    </div>
  );
}

/** The search field belongs on Home, Search and Explore; other pages get a plain header. */
const SEARCH_VIEWS = new Set(["home", "search", "explore"]);

/**
 * The next songs' covers are fetched, decoded and colour-sampled ahead of time, whether or not the player is open, so a
 * skip lands on a picture and a tint that are already there (the full-size cover the player shows, and its palette).
 */
function useWarmUpcomingCovers(): void {
  const a = usePlayer((s) => s.queue[s.index + 1]?.thumb);
  const b = usePlayer((s) => s.queue[s.index + 2]?.thumb);
  const c = usePlayer((s) => s.queue[s.index - 1]?.thumb);
  useEffect(() => {
    const t = window.setTimeout(() => whenSongStarted("covers", () => {
      for (const u of [a, b, c]) {
        if (!u) continue;
        prewarmCover(u);
        try {
          const img = new Image();
          img.decoding = "async";
          img.src = upgradeArtwork(u, 800);
        } catch {
          /* a failed warm-up costs nothing */
        }
      }
    }), 350);
    return () => window.clearTimeout(t);
  }, [a, b, c]);
}

export function MobileShell({ children, shellRef }: { children: ReactNode; shellRef: RefObject<HTMLDivElement> }) {
  const keyboard = useKeyboardOpen();
  const showSearch = useUI((s) => SEARCH_VIEWS.has(s.view.name));
  const miniHiddenFor = useMobileUI((s) => s.miniHiddenFor);
  const hasTrack = usePlayer((s) => {
    const t = shownTrack(s);
    return !!t && t.id !== miniHiddenFor;
  });
  useWarmUpcomingCovers();
  return (
    <div ref={shellRef} className={`m-shell ambient-root text-ink select-none${keyboard ? " kb-open" : ""}${hasTrack ? " has-mini" : ""}${showSearch ? " m-has-search" : ""}`}>
      <MayLikeRunner />
      <TopBar />
      <div className="m-body">
        <PullToRefresh />
        {children}
      </div>
      <MiniPlayer />
      <BottomNav />
      <Drawer />
      <QueueSheet />
      <PlayerScreen />
      <Dialog />
      <FloatingWindows />
      <PlaylistPicker />
      <ContextMenu />
      <OfflineBar />
      <Toasts />
    </div>
  );
}



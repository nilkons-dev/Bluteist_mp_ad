/**
 * The phone's full-screen player: a large cover, the song, the live spectrum, the transport with its seek slider,
 * and every control the desktop player has. It slides up from the mini player (tap or swipe up) and is dismissed by
 * dragging down or the chevron; swiping the cover sideways changes song.
 *
 *   header      ⌄ · Now playing · ⋯
 *   cover       swipe ← → to skip; ⋯ opens the song's menu
 *   title row   ♥  title / artist  ⊕ (add to a playlist)
 *   spectrum    the desktop player's analyser bars
 *   transport   shuffle · previous · play · next · repeat, and the draggable slider with elapsed / total
 *   extras      sleep timer · lyrics · queue (the desktop's own buttons) + download, equalizer, more
 */
import { SmoothImg } from "../components/primitives";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { Check, ChevronDown, Download, Heart, ListPlus, MoreHorizontal } from "lucide-react";
import { EyeExtras } from "../components/EyeExtras";
import { EyeTransport } from "../components/EyeTransport";
import { FitText } from "../components/FitText";
import { CoverPlaceholder } from "../components/CoverPlaceholder";
import { startDownload } from "../lib/downloads";
import { shortTitle } from "../lib/format";
import { upgradeArtwork } from "../lib/artwork";
import { pageColors, prewarmCover, useArtworkPalette } from "../lib/palette";
import { trackMenuItems } from "../lib/trackActions";
import { useLibrary } from "../stores/library";
import { isLikedIn } from "../lib/likedSet";
import { usePlayer, shownTrack } from "../stores/player";
import { useUI } from "../stores/ui";
import { MobileSpectrum } from "./MobileSpectrum";
import type { Track } from "../types";

function PlayerBody({ track, onClose }: { track: Track; onClose: () => void }) {
  const playing = usePlayer((s) => s.playing);
  const next = usePlayer((s) => s.next);
  const prev = usePlayer((s) => s.prev);
  const liked = useLibrary((s) => isLikedIn(s.liked, track.id));
  const toggleLike = useLibrary((s) => s.toggleLike);
  const dl = useLibrary((s) => s.downloads[track.id]?.status);
  const dlProgress = useLibrary((s) => s.downloads[track.id]?.progress ?? 0);
  const pct = Math.max(0, Math.min(100, Math.round(dlProgress <= 1 ? dlProgress * 100 : dlProgress)));
  const downloading = !!dl && dl !== "done" && dl !== "failed";
  const openContextMenu = useUI((s) => s.openContextMenu);
  const palette = useArtworkPalette(track.thumb);
  // Warm the next two covers' colours so the page is already tinted when a skip lands.
  const upcoming = usePlayer((s) => s.queue[s.index + 1]?.thumb);
  const upcoming2 = usePlayer((s) => s.queue[s.index + 2]?.thumb);
  useEffect(() => {
    prewarmCover(upcoming);
    prewarmCover(upcoming2);
  }, [upcoming, upcoming2]);

  // The sheet is moved with direct style writes (one per frame, transform + radius only), never through React state:
  // dragging it down is as light as the finger. It rises with a springy ease, follows the finger while pulled
  // (shrinking a little, corners rounding, the app showing behind it), and leaves with an accelerating slide.
  const root = useRef<HTMLDivElement>(null);
  const [dragging, setDragging] = useState(false);
  const start = useRef<{ x: number; y: number; t: number; mode: "" | "v" | "h"; lx: number; ly: number } | null>(null);
  const pending = useRef(0);
  const raf = useRef(0);
  const closing = useRef(false);

  const place = (dy: number): void => {
    const el = root.current;
    if (!el) return;
    const p = Math.min(1, dy / (window.innerHeight * 0.7));
    el.style.transform = `translate3d(0, ${dy}px, 0) scale(${1 - p * 0.07})`;
    el.style.borderRadius = `${Math.round(Math.min(1, p * 5) * 34)}px`;
  };

  useLayoutEffect(() => {
    const el = root.current;
    if (!el) return;
    el.style.transition = "none";
    el.style.transform = `translate3d(0, ${window.innerHeight}px, 0)`;
    void el.offsetHeight; // commit the starting position
    const id = requestAnimationFrame(() => {
      el.style.transition = "transform .46s cubic-bezier(.16,1,.3,1), border-radius .3s ease";
      el.style.transform = "translate3d(0,0,0) scale(1)";
      el.style.borderRadius = "0px";
    });
    return () => cancelAnimationFrame(id);
  }, []);

  const close = (): void => {
    const el = root.current;
    if (closing.current) return;
    closing.current = true;
    if (el) {
      el.style.transition = "transform .3s cubic-bezier(.5,0,.9,.45), border-radius .2s ease";
      el.style.transform = `translate3d(0, ${window.innerHeight}px, 0) scale(.93)`;
      el.style.borderRadius = "34px";
    }
    window.setTimeout(onClose, 290);
  };

  const onDown = (e: React.PointerEvent): void => {
    if (closing.current || (e.target as HTMLElement).closest("button, .et-bar, [role=slider]")) return;
    start.current = { x: e.clientX, y: e.clientY, t: performance.now(), mode: "", lx: e.clientX, ly: e.clientY };
    (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
  };
  const onMove = (e: React.PointerEvent): void => {
    const s = start.current;
    if (!s) return;
    s.lx = e.clientX;
    s.ly = e.clientY;
    const dx = e.clientX - s.x;
    const dyv = e.clientY - s.y;
    if (!s.mode && (Math.abs(dx) > 10 || Math.abs(dyv) > 10)) s.mode = Math.abs(dyv) > Math.abs(dx) ? "v" : "h";
    if (s.mode === "v") {
      if (!dragging) {
        setDragging(true);
        if (root.current) root.current.style.transition = "none";
      }
      // pulled up past the top there is a little resistance, down it follows 1:1
      pending.current = dyv > 0 ? dyv : dyv * 0.15;
      if (!raf.current) {
        raf.current = requestAnimationFrame(() => {
          raf.current = 0;
          place(pending.current);
        });
      }
    }
  };
  const onUp = (e: React.PointerEvent): void => {
    const s = start.current;
    start.current = null;
    if (raf.current) {
      cancelAnimationFrame(raf.current);
      raf.current = 0;
    }
    setDragging(false);
    if (!s) return;
    // A cancelled pointer (the system took the touch over) reports no usable position: use the last one seen, and a
    // cancel never counts as a sideways "next / previous" swipe.
    const cancelled = e.type === "pointercancel";
    const dx = (cancelled ? s.lx : e.clientX) - s.x;
    const dyv = (cancelled ? s.ly : e.clientY) - s.y;
    const velocity = dyv / Math.max(1, performance.now() - s.t);
    if (s.mode === "v" && (dyv > window.innerHeight * 0.2 || velocity > 0.6)) {
      close();
      return;
    }
    // not far enough: it settles back up with a spring
    const el = root.current;
    if (el) {
      el.style.transition = "transform .42s cubic-bezier(.16,1,.3,1), border-radius .3s ease";
      el.style.transform = "translate3d(0,0,0) scale(1)";
      el.style.borderRadius = "0px";
    }
    if (!cancelled && s.mode === "h" && Math.abs(dx) > 70) {
      if (dx < 0) next(true);
      else prev();
    }
  };

  const menu = (e: React.MouseEvent): void => {
    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
    openContextMenu(r.left, r.bottom, trackMenuItems(track));
  };

  return (
    <div
      ref={root}
      className={`m-player${dragging ? " is-dragging" : ""}`}
      style={pageColors(palette)}
      role="dialog"
      aria-label="Now playing"
    >
      <div className="m-player-gesture" onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp}>
        <header className="m-player-head">
          <button className="m-player-icon m-tap" onClick={close} aria-label="Close player">
            <ChevronDown className="w-7 h-7" />
          </button>
          <span className="m-player-kicker">Now playing</span>
          <button className="m-player-icon m-tap" onClick={menu} aria-label="More options">
            <MoreHorizontal className="w-6 h-6" />
          </button>
        </header>

        <div className="m-player-art-wrap">
          <div className={`m-player-art${playing ? " is-playing" : ""}`}>
            {track.thumb ? (
              <SmoothImg key={track.id} src={upgradeArtwork(track.thumb, 800)} className="m-player-img" loading="eager" />
            ) : (
              <CoverPlaceholder />
            )}
            <button className="m-player-corner m-tap" onClick={menu} aria-label="More options">
              <MoreHorizontal className="w-5 h-5" />
            </button>
          </div>
        </div>
      </div>

      <div className="m-player-titlerow">
        <button className={`m-player-icon m-tap${liked ? " is-on" : ""}`} onClick={() => toggleLike(track)} aria-label={liked ? "Remove from Liked Songs" : "Add to Liked Songs"} aria-pressed={liked}>
          <Heart className="w-[26px] h-[26px]" fill={liked ? "currentColor" : "none"} />
        </button>
        <div className="m-player-titles animate-meta-in" key={`t-${track.id}`}>
          <div className="m-player-title">
            <FitText mode="auto" text={shortTitle(track.title)} full={track.title} />
          </div>
          <div className="m-player-artist">
            <FitText mode="auto" text={track.artist} />
          </div>
        </div>
        <button className="m-player-icon m-tap" onClick={() => useUI.getState().openPlaylistPicker([track])} aria-label="Add to a playlist">
          <ListPlus className="w-[26px] h-[26px]" />
        </button>
      </div>

      <MobileSpectrum className="m-player-spectrum" />

      <div className="m-player-transport">
        <EyeTransport />
      </div>

      <div className="m-player-actions">
        <button className={`m-chip m-tap${downloading ? " is-downloading" : ""}`} onClick={() => void startDownload(track)} aria-label={downloading ? `Downloading ${pct}%` : "Download"} style={downloading ? ({ ["--dl" as string]: `${pct}%` } as React.CSSProperties) : undefined}>
          {dl === "done" ? (
            <Check className="w-[18px] h-[18px]" />
          ) : downloading ? (
            <span className="m-dl-ring" aria-hidden="true" />
          ) : (
            <Download className="w-[18px] h-[18px]" />
          )}
          <span>{dl === "done" ? "Saved offline" : downloading ? `${pct}%` : "Download"}</span>
        </button>
        <button className="m-chip m-tap" onClick={() => useUI.getState().openFloating("eq")} aria-label="Equalizer">
          <span className="m-chip-eq">EQ</span>
          <span>Equalizer</span>
        </button>
      </div>
      <div className="m-np-extras m-player-extras">
        <EyeExtras />
      </div>
    </div>
  );
}

export function PlayerScreen() {
  const open = useUI((s) => s.nowPlayingOpen);
  const lyricsCenter = useUI((s) => s.lyricsCenter);
  const toggle = useUI((s) => s.toggleNowPlaying);
  const track = usePlayer(shownTrack);

  // Everything underneath is covered, so it stops rendering (see mobile.css, html.m-layer-player).
  useEffect(() => {
    if (!open) return;
    document.documentElement.classList.add("m-layer-player");
    return () => document.documentElement.classList.remove("m-layer-player");
  }, [open]);
  // The lyrics page opens in the main area: step out of the player to it.
  useEffect(() => {
    if (open && lyricsCenter) toggle();
  }, [open, lyricsCenter, toggle]);

  if (!open || !track) return null;
  return <PlayerBody track={track} onClose={toggle} />;
}

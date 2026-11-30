/**
 * "Quick picks" — a full screen of songs the moment Home opens, laid out as pages of four rows that swipe sideways
 * (the way the big streaming apps do it). The taste engine's own songs come first; the market's starter pool fills
 * the rest, so a first launch already shows ~48 songs and a long-time listener sees theirs.
 */
import { memo, useCallback } from "react";
import { MoreHorizontal, Play } from "lucide-react";
import { Artwork, EqBars, ExplicitBadge } from "../components/primitives";
import { FitText } from "../components/FitText";
import { usePlayer } from "../stores/player";
import { useUI } from "../stores/ui";
import { trackMenuItems } from "../lib/trackActions";
import { shortTitle } from "../lib/format";
import type { Track } from "../types";
import type { HomeSection } from "../lib/recs/sections";

export const QUICK_PICKS_COUNT = 48;

/** Personal songs first (rows of the engine's own picks), then the starter pool, unique and without episodes. */
export function buildQuickPicks(sections: HomeSection[], starter: Track[], max = QUICK_PICKS_COUNT): Track[] {
  const out: Track[] = [];
  const seen = new Set<string>();
  const add = (t: Track | undefined): void => {
    if (!t || !t.id || t.episode || seen.has(t.id) || out.length >= max) return;
    seen.add(t.id);
    out.push(t);
  };
  for (const s of sections) {
    if (s.layout === "songrows" && s.rows) for (const row of s.rows) for (const t of row) add(t);
  }
  for (const s of sections) {
    if (s.layout === "songrows") continue;
    for (const item of s.items) if (item.style === "track") add(item.track);
  }
  for (const t of starter) add(t);
  return out;
}

const QuickRow = memo(function QuickRow({ track, index, tracks, current, playing }: { track: Track; index: number; tracks: Track[]; current: boolean; playing: boolean }) {
  const playQueue = usePlayer((s) => s.playQueue);
  const openContextMenu = useUI((s) => s.openContextMenu);
  const play = useCallback((): void => {
    if (current) usePlayer.getState().toggle();
    else playQueue(tracks, index, "home");
  }, [current, playQueue, tracks, index]);
  return (
    <div
      className={`m-qp-row m-tap${current ? " is-current" : ""}`}
      role="button"
      tabIndex={0}
      onClick={play}
      onKeyDown={(e) => {
        if (e.key === "Enter") play();
      }}
      onContextMenu={(e) => {
        e.preventDefault();
        openContextMenu(e.clientX, e.clientY, trackMenuItems(track));
      }}
    >
      <span className="m-qp-art">
        <Artwork src={track.thumb} className="w-full h-full rounded-[10px]" iconClassName="w-4 h-4" alt="" />
        {current && playing && (
          <span className="m-qp-eq">
            <EqBars />
          </span>
        )}
      </span>
      <span className="m-qp-meta">
        <span className="m-qp-title">
          {track.explicit && <ExplicitBadge />}
          <FitText text={shortTitle(track.title)} full={track.title} />
        </span>
        <FitText text={track.artist} className="m-qp-artist" />
      </span>
      <button
        className="m-qp-more m-tap"
        aria-label="More options"
        onClick={(e) => {
          e.stopPropagation();
          const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
          openContextMenu(r.left, r.bottom, trackMenuItems(track));
        }}
      >
        <MoreHorizontal className="w-5 h-5" />
      </button>
    </div>
  );
});

export function QuickPicks({ tracks, title = "Quick picks", subtitle }: { tracks: Track[]; title?: string; subtitle?: string }) {
  const currentId = usePlayer((s) => s.queue[s.index]?.id ?? null);
  const playing = usePlayer((s) => s.playing);
  const playQueue = usePlayer((s) => s.playQueue);
  if (tracks.length < 4) return null;
  return (
    <section className="m-qp animate-slide-up">
      <div className="m-qp-head">
        <div className="min-w-0">
          <h2 className="m-h2">{title}</h2>
          {subtitle && <p className="m-sub">{subtitle}</p>}
        </div>
        <button className="m-qp-play m-tap" onClick={() => playQueue(tracks, 0, "home")} aria-label="Play all">
          <Play className="w-[18px] h-[18px]" fill="currentColor" />
          <span>Play</span>
        </button>
      </div>
      <div className="m-qp-grid">
        {tracks.map((t, i) => (
          <QuickRow key={t.id} track={t} index={i} tracks={tracks} current={t.id === currentId} playing={playing} />
        ))}
      </div>
    </section>
  );
}

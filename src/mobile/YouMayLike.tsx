/**
 * "You may like": five rows of ten songs under the playlists strip, chosen from the listener's own taste
 * (lib/recs/mayLike). Each row scrolls sideways and says whose neighbourhood it comes from. Songs Quick picks already
 * shows are left out, so the two never repeat each other. Nothing is drawn until there is something to show.
 */
import { useMemo } from "react";
import { TrackCard } from "../components/Cards";
import { homeTrackMenu } from "../components/recCards";
import { Shelf, ShelfScroller } from "../components/primitives";
import { useMayLike } from "../lib/recs/mayLike";
import type { Track } from "../types";

const PER_ROW = 10;

export function YouMayLike({ skip }: { skip: readonly Track[] }) {
  const rows = useMayLike();
  const shown = useMemo(() => {
    const seen = new Set(skip.map((t) => t.id));
    const out: Array<{ id: string; title: string; tracks: Track[] }> = [];
    for (const row of rows) {
      const tracks: Track[] = [];
      for (const t of row.tracks) {
        if (seen.has(t.id)) continue;
        seen.add(t.id);
        tracks.push(t);
        if (tracks.length === PER_ROW) break;
      }
      if (tracks.length >= 4) out.push({ id: row.id, title: row.title, tracks });
    }
    return out;
  }, [rows, skip]);
  if (shown.length === 0) return null;
  return (
    <section className="animate-slide-up m-ml">
      <Shelf title="You may like" subtitle="Picked from what you play and your playlists">
        <div className="song-rows">
          {shown.map((row) => (
            <div key={row.id} className="m-ml-row">
              <div className="m-ml-label">{row.title}</div>
              <ShelfScroller className="song-row">
                {row.tracks.map((t) => (
                  <TrackCard key={`${row.id}-${t.id}`} track={t} menu={() => homeTrackMenu(t)} />
                ))}
              </ShelfScroller>
            </div>
          ))}
        </div>
      </Shelf>
    </section>
  );
}

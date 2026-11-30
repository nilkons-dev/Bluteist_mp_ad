/**
 * What the phone's Search page offers before anything is typed: popular songs to play right away, and every
 * category of the region to browse — the way the big streaming apps open their search tab.
 */
import { useMemo } from "react";
import { TrackList } from "../components/TrackList";
import { MoodTiles } from "../views/ExploreView";
import { useStarterSongs } from "../lib/recs/starter";
import { useLibrary } from "../stores/library";

const POPULAR_COUNT = 24;

export function PhoneSearchHome() {
  const starter = useStarterSongs();
  const liked = useLibrary((s) => s.liked);
  // Liked songs lead the list when there are any (they are the listener's own taste); the pool fills the rest.
  const songs = useMemo(() => {
    const seen = new Set<string>();
    const out = [];
    for (const t of [...liked.slice(0, 6), ...starter]) {
      if (!t || seen.has(t.id) || t.episode) continue;
      seen.add(t.id);
      out.push(t);
      if (out.length >= POPULAR_COUNT) break;
    }
    return out;
  }, [liked, starter]);

  return (
    <div className="space-y-9">
      {songs.length > 0 && (
        <section>
          <h2 className="m-h2 mb-2">Popular right now</h2>
          <TrackList tracks={songs} from="search" showAlbum={false} showHeader={false} />
        </section>
      )}
      <section>
        <h2 className="m-h2 mb-3">Browse all</h2>
        <MoodTiles />
      </section>
    </div>
  );
}

import { useEffect, useMemo, useState, type CSSProperties, type SyntheticEvent } from "react";
import { Compass } from "lucide-react";
import { requireBridge } from "../lib/bridge";
import { useCovers } from "../lib/exploreCovers";
import { onDiscoveryMode, syncDiscoveryRegion } from "../lib/recs/region";
import { useUI } from "../stores/ui";
import { FALLBACK_MOODS, type MoodEntry } from "../../electron/moods";

/**
 * Explore — the provider's own per-market moods & genres, under the moods
 * page's own headings ("Moods & moments", "Genres") and in its order, with
 * one Podcasts card on top. Every card wears its category's color and, once
 * it scrolls into view, the category's first playlist cover as a record
 * sleeve with its record sliding out (exploreCovers.ts). Tapping a card opens
 * the category's own page (MoodView); the Podcasts card opens the podcasts
 * page, and offline fallback cards run a search. The list follows
 * the device market (the session's `gl`); when the provider is unreachable a
 * neutral global set stands in.
 */

const MOODS_TTL_MS = 24 * 3_600_000;
let moodCache: { moods: MoodEntry[]; at: number } | null = null;

/** Every category page's browse id; a category is told apart by its params. */
export const MOOD_BROWSE_ID = "FEmusic_moods_and_genres_category";

/** The card a category page was opened from, while Explore's list is in memory. */
export function moodByParams(params: string): MoodEntry | undefined {
  return moodCache?.moods.find((m) => m.params === params);
}

// The categories belong to the catalogue they were read from: when the listener's taste moves the pages to another
// one (lib/recs/region), the list is read again.
let moodMode: string | null = null;
onDiscoveryMode((mode) => {
  if (moodMode !== null && moodMode !== mode) moodCache = null;
  moodMode = mode;
});

async function loadMoods(): Promise<MoodEntry[]> {
  await syncDiscoveryRegion();
  if (moodCache && Date.now() - moodCache.at < MOODS_TTL_MS) return moodCache.moods;
  try {
    const moods = (await requireBridge().getMoods()) as MoodEntry[];
    const usable = moods.filter((m) => m.browseId.includes("moods_and_genres_category"));
    if (usable.length >= 6) {
      moodCache = { moods: usable, at: Date.now() };
      return usable;
    }
  } catch {
    /* offline / no bridge — neutral global fallback below */
  }
  return moodCache?.moods ?? FALLBACK_MOODS;
}

/** The page's headings in its own order; a mood without one joins "Moods & genres". */
function bySection(moods: MoodEntry[]): Array<[string, MoodEntry[]]> {
  const groups = new Map<string, MoodEntry[]>();
  for (const m of moods) {
    const title = m.section || "Moods & genres";
    groups.set(title, [...(groups.get(title) ?? []), m]);
  }
  return [...groups];
}


/** The color a card's gradients and record grooves mix from. */
export const tone = (color: string): CSSProperties => ({ ["--xc" as string]: color });

/** A category's covers as a record sleeve, its record sliding out with the second cover on its label. */
export function SleeveArt({ covers, onError }: { covers: string[]; onError: (e: SyntheticEvent<HTMLImageElement>) => void }) {
  if (!covers.length) return null;
  return (
    <span className="xc-art" aria-hidden>
      <span className="xc-disc">
        <span className="xc-label">
          <img src={covers[1] ?? covers[0]} alt="" draggable={false} onError={onError} />
        </span>
      </span>
      <img className="xc-sleeve" src={covers[0]} alt="" draggable={false} onError={onError} />
    </span>
  );
}

function MoodCard({ mood }: { mood: MoodEntry }) {
  const setQuery = useUI((s) => s.setSearchQuery);
  const navigate = useUI((s) => s.navigate);
  const params = mood.params ?? "";
  const key = params && mood.browseId === MOOD_BROWSE_ID ? `mood:${MOOD_BROWSE_ID}|${params}` : "";
  const { ref, covers, onError } = useCovers<HTMLButtonElement>(key, () => requireBridge().getMoodCovers(mood.browseId, params));

  return (
    <button
      ref={ref}
      onClick={() => {
        if (key) return navigate({ name: "mood", param: params });
        setQuery(mood.title);
        navigate({ name: "search" });
      }}
      className="xc-card"
      style={tone(mood.color ?? "#5b4bd6")}
    >
      <span className="xc-title font-display">{mood.title}</span>
      <SleeveArt covers={covers} onError={onError} />
    </button>
  );
}

/** Prefetches the categories (Explore opens instantly afterwards); safe to call any time, cached for a day. */
export function prefetchMoods(): void {
  void loadMoods();
}

/** The category shown big on top: the first of these the region has, else its first. */
const FEATURED_ORDER = ["Chill", "Feel good", "Relax", "Energize", "Focus"];

/** One category as a wide banner: its first playlists fan out; opens the category's own page. */
function FeaturedMood({ moods }: { moods: MoodEntry[] }) {
  const navigate = useUI((s) => s.navigate);
  const mood = useMemo(() => {
    const usable = moods.filter((m) => m.params && m.browseId === MOOD_BROWSE_ID);
    for (const t of FEATURED_ORDER) {
      const hit = usable.find((m) => m.title.toLowerCase() === t.toLowerCase());
      if (hit) return hit;
    }
    return usable[0];
  }, [moods]);
  const params = mood?.params ?? "";
  const { ref, covers, onError } = useCovers<HTMLButtonElement>(
    mood ? `mood:${MOOD_BROWSE_ID}|${params}` : "",
    () => requireBridge().getMoodCovers(mood!.browseId, params)
  );
  if (!mood) return null;
  const shows = covers.slice(0, 3);
  return (
    <button ref={ref} onClick={() => navigate({ name: "mood", param: params })} className="xc-card xc-banner" style={tone(mood.color ?? "#5b4bd6")}>
      <span className="xc-banner-text">
        <span className="xc-title font-display">{mood.title}</span>
        <span className="xc-sub">Hand-picked playlists for the mood</span>
      </span>
      {shows.length > 0 && (
        <span className="xc-fan" aria-hidden>
          {shows.map((url, i) => (
            <img key={url} className={`xc-show xc-show-${i + 3 - shows.length}`} src={url} alt="" draggable={false} decoding="async" onError={onError} />
          ))}
        </span>
      )}
    </button>
  );
}

export function ExploreView() {
  const [moods, setMoods] = useState<MoodEntry[]>(moodCache?.moods ?? FALLBACK_MOODS);
  const sections = useMemo(() => bySection(moods), [moods]);

  useEffect(() => {
    if (moodCache && Date.now() - moodCache.at < MOODS_TTL_MS) return;
    let alive = true;
    void loadMoods().then((m) => {
      if (alive) setMoods(m);
    });
    return () => {
      alive = false;
    };
  }, []);

  return (
    <div className="pt-2">
      <header className="xp-head">
        <span className="xp-mark" aria-hidden>
          <Compass className="w-7 h-7" strokeWidth={1.6} />
        </span>
        <div className="min-w-0">
          <p className="rp-kicker">Picked for your region</p>
          <h1 className="rp-h1">Explore</h1>
        </div>
      </header>

      <FeaturedMood moods={moods} />

      {sections.map(([title, list]) => (
        <section key={title} className="tile-host mt-9">
          <h2 className="xp-section">
            <span>{title}</span>
            <i aria-hidden />
            <b className="tabular-nums">{list.length}</b>
          </h2>
          <div className="mood-grid">
            {list.map((m) => (
              <MoodCard key={`${m.title}-${m.params ?? ""}`} mood={m} />
            ))}
          </div>
        </section>
      ))}
    </div>
  );
}

/**
 * Browse-all tiles for the phone's Search page: every category of the region as a solid colour tile, with no
 * artwork to fetch (the Explore page's sleeves load a cover per card; here the grid appears at once).
 */
export function MoodTiles({ limit = 40 }: { limit?: number }) {
  const [moods, setMoods] = useState<MoodEntry[]>(moodCache?.moods ?? FALLBACK_MOODS);
  const setQuery = useUI((s) => s.setSearchQuery);
  const navigate = useUI((s) => s.navigate);
  useEffect(() => {
    let alive = true;
    void loadMoods().then((m) => {
      if (alive) setMoods(m);
    });
    return () => {
      alive = false;
    };
  }, []);
  return (
    <div className="m-mood-grid">
      {moods.slice(0, limit).map((m) => (
        <MoodTile key={`${m.title}-${m.params ?? ""}`} mood={m} />
      ))}
    </div>
  );
}

/** One Browse-all tile: the category's colour, its name, and a tilted poster of its first playlist in the corner. */
function MoodTile({ mood }: { mood: MoodEntry }) {
  const setQuery = useUI((s) => s.setSearchQuery);
  const navigate = useUI((s) => s.navigate);
  const params = mood.params ?? "";
  const key = params && mood.browseId === MOOD_BROWSE_ID ? `mood:${MOOD_BROWSE_ID}|${params}` : "";
  const { ref, covers, onError } = useCovers<HTMLButtonElement>(key, () => requireBridge().getMoodCovers(mood.browseId, params));
  const [shown, setShown] = useState(false);
  const cover = covers[0];
  useEffect(() => setShown(false), [cover]);
  return (
    <button
      ref={ref}
      className="m-mood m-tap"
      style={tone(mood.color ?? "#5b4bd6")}
      onClick={() => {
        if (key) return navigate({ name: "mood", param: params });
        setQuery(mood.title);
        navigate({ name: "search" });
      }}
    >
      <span>{mood.title}</span>
      {cover && (
        <img
          className={`m-mood-art${shown ? " is-shown" : ""}`}
          src={cover}
          alt=""
          draggable={false}
          decoding="async"
          // Appears whole, once decoded: never line by line.
          onLoad={(e) => (typeof e.currentTarget.decode === "function" ? e.currentTarget.decode().then(() => setShown(true), () => setShown(true)) : setShown(true))}
          onError={onError}
        />
      )}
    </button>
  );
}

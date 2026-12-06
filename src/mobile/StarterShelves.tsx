/**
 * The long, Spotify-style Home: a dozen rows of cards — songs, albums, artists, playlists — that start filling in the
 * moment the app opens. Rows render only when they are about to scroll into view, so a page of ~200 covers costs a
 * phone no more than the few on screen.
 */
import { useEffect, useRef, useState, type ReactNode } from "react";
import { AlbumCard, ArtistCard, PlaylistCardView, TrackCard } from "../components/Cards";
import { ShelfScroller } from "../components/primitives";
import type { StarterShelf } from "../lib/recs/starter";

/** Mounts its children once it is within `margin` of the viewport, and keeps them after that. */
export function LazyBlock({ children, minHeight = 260, margin = 700 }: { children: ReactNode; minHeight?: number; margin?: number }) {
  const ref = useRef<HTMLDivElement>(null);
  const [shown, setShown] = useState(false);
  useEffect(() => {
    const el = ref.current;
    if (!el || shown) return;
    if (typeof IntersectionObserver === "undefined") {
      setShown(true);
      return;
    }
    // The page scrolls inside #view-scroll, not the window: observe against that scroller.
    const root = document.getElementById("view-scroll");
    const io = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) {
          setShown(true);
          io.disconnect();
        }
      },
      { root, rootMargin: `${margin}px 0px` }
    );
    io.observe(el);
    return () => io.disconnect();
  }, [shown, margin]);
  return (
    <div ref={ref} style={shown ? undefined : { minHeight }}>
      {shown ? children : null}
    </div>
  );
}

function ShelfBody({ shelf }: { shelf: StarterShelf }) {
  return (
    <section className="m-shelf animate-slide-up">
      <h2 className="m-h2 mb-3">{shelf.title}</h2>
      <ShelfScroller>
        {shelf.kind === "songs" && shelf.songs?.map((t) => <TrackCard key={t.id} track={t} />)}
        {shelf.kind === "albums" && shelf.albums?.map((a) => <AlbumCard key={a.id} album={a} />)}
        {shelf.kind === "artists" && shelf.artists?.map((a) => <ArtistCard key={a.id} artist={a} />)}
        {shelf.kind === "playlists" && shelf.playlists?.map((p) => <PlaylistCardView key={p.id} playlist={p} />)}
      </ShelfScroller>
    </section>
  );
}

export function StarterShelves({ shelves }: { shelves: StarterShelf[] }) {
  // Artist rows are the page's last: the top is songs, playlists and albums.
  const ordered = [...shelves.filter((s) => s.kind !== "artists"), ...shelves.filter((s) => s.kind === "artists")];
  return (
    <>
      {ordered.map((s) => (
        <LazyBlock key={s.id}>
          <ShelfBody shelf={s} />
        </LazyBlock>
      ))}
    </>
  );
}

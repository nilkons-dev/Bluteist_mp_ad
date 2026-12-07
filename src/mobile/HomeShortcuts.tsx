/**
 * Home's shortcuts: four fixed doors (Liked Songs, Downloads, Encore, Explore) in two columns, and under them ALL the
 * listener's playlists — their own and, once Spotify is connected, the Spotify ones — in a two-row strip that scrolls
 * sideways, so a hundred playlists take no more height than two.
 *
 * (older note) The compact tiles under the greeting — the listener's own things one tap away: Liked Songs first, then their
 * playlists (newest and pinned first), and the library's other doors when there are few playlists.
 * Two columns of 56 px tiles: cover on the left, name beside it.
 */
import { useMemo } from "react";
import { Compass, Download, Heart, Sparkles } from "lucide-react";
import { PlaylistThumb, playlistCovers } from "../components/PlaylistThumb";
import { SmoothImg } from "../components/primitives";
import { SpotifyIcon } from "../components/SpotifyIcon";
import { useSpotify } from "../lib/spotify";
import { useLibrary } from "../stores/library";
import { useUI } from "../stores/ui";

interface Tile {
  key: string;
  label: string;
  cover: React.ReactNode;
  go: () => void;
}

export function HomeShortcuts() {
  const navigate = useUI((s) => s.navigate);
  const playlists = useLibrary((s) => s.playlists);
  const likedCount = useLibrary((s) => s.liked.length);
  const downloaded = useLibrary((s) => {
    let n = 0;
    for (const id in s.downloads) if (s.downloads[id].status === "done") n++;
    return n;
  });

  const spotifyOn = useSpotify((s) => s.status.connected);
  const spotifyPlaylists = useSpotify((s) => s.playlists);

  const doors = useMemo<Tile[]>(
    () => [
      {
        key: "liked",
        label: "Liked Songs",
        cover: (
          <span className="m-sc-art m-sc-liked">
            <Heart className="w-5 h-5" fill="currentColor" />
          </span>
        ),
        go: () => navigate({ name: "library", param: "liked" }),
      },
      { key: "downloads", label: downloaded ? `Downloads · ${downloaded}` : "Downloads", cover: <span className="m-sc-art m-sc-dl"><Download className="w-5 h-5" /></span>, go: () => navigate({ name: "downloads" }) },
      { key: "replay", label: "Encore", cover: <span className="m-sc-art m-sc-replay"><Sparkles className="w-5 h-5" /></span>, go: () => navigate({ name: "replay" }) },
      { key: "explore", label: "Explore", cover: <span className="m-sc-art m-sc-explore"><Compass className="w-5 h-5" /></span>, go: () => navigate({ name: "explore" }) },
    ],
    [downloaded, navigate]
  );

  const strip = useMemo<Tile[]>(() => {
    const out: Tile[] = [];
    const mine = playlists.filter((p) => !p.folderId).sort((a, b) => Number(!!b.pinned) - Number(!!a.pinned) || b.createdAt - a.createdAt);
    for (const p of mine) {
      out.push({
        key: p.id,
        label: p.name,
        cover: <PlaylistThumb covers={playlistCovers(p)} size={56} round={0} />,
        go: () => navigate({ name: "playlist", param: p.id }),
      });
    }
    if (spotifyOn) {
      for (const p of spotifyPlaylists) {
        out.push({
          key: `sp:${p.id}`,
          label: p.name,
          cover: (
            <span className="m-sc-art m-sc-sp">
              {p.thumb ? <SmoothImg src={p.thumb} loading="lazy" className="m-sc-img" /> : <SpotifyIcon className="w-6 h-6" />}
              <i className="m-sc-badge" aria-hidden="true">
                <SpotifyIcon className="h-full w-full" />
              </i>
            </span>
          ),
          go: () => navigate({ name: "spotify", param: p.id }),
        });
      }
    }
    return out;
  }, [playlists, spotifyOn, spotifyPlaylists, navigate]);
  void likedCount;

  return (
    <>
      <div className="m-shortcuts">
        {doors.map((t) => (
          <button key={t.key} className="m-sc m-tap" onClick={t.go}>
            {t.cover}
            <span className="m-sc-label">{t.label}</span>
          </button>
        ))}
      </div>
      {strip.length > 0 && (
        <div className="m-sc-strip-wrap">
          <div className="m-sc-strip-head">
            <span>Your playlists</span>
            <b>{strip.length}</b>
          </div>
          <div className={`m-sc-strip${strip.length <= 2 ? " is-one-row" : ""}`}>
            {strip.map((t) => (
              <button key={t.key} className="m-sc m-tap" onClick={t.go}>
                {t.cover}
                <span className="m-sc-label">{t.label}</span>
              </button>
            ))}
          </div>
        </div>
      )}
    </>
  );
}

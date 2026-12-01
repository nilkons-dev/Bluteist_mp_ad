/**
 * The compact tiles under the greeting — the listener's own things one tap away: Liked Songs first, then their
 * playlists (newest and pinned first), and the library's other doors when there are few playlists.
 * Two columns of 56 px tiles: cover on the left, name beside it.
 */
import { useMemo } from "react";
import { Compass, Download, Heart, Sparkles } from "lucide-react";
import { PlaylistThumb, playlistCovers } from "../components/PlaylistThumb";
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

  const tiles = useMemo<Tile[]>(() => {
    const out: Tile[] = [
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
    ];
    const mine = playlists
      .filter((p) => !p.folderId)
      .sort((a, b) => Number(!!b.pinned) - Number(!!a.pinned) || b.createdAt - a.createdAt)
      .slice(0, 7);
    for (const p of mine) {
      out.push({
        key: p.id,
        label: p.name,
        cover: <PlaylistThumb covers={playlistCovers(p)} size={56} round={0} />,
        go: () => navigate({ name: "playlist", param: p.id }),
      });
    }
    // Few playlists: the library's other doors keep the grid full.
    const fillers: Tile[] = [
      { key: "downloads", label: downloaded ? `Downloads · ${downloaded}` : "Downloads", cover: <span className="m-sc-art m-sc-dl"><Download className="w-5 h-5" /></span>, go: () => navigate({ name: "downloads" }) },
      { key: "replay", label: "Encore", cover: <span className="m-sc-art m-sc-replay"><Sparkles className="w-5 h-5" /></span>, go: () => navigate({ name: "replay" }) },
      { key: "explore", label: "Explore", cover: <span className="m-sc-art m-sc-explore"><Compass className="w-5 h-5" /></span>, go: () => navigate({ name: "explore" }) },
    ];
    for (const f of fillers) if (out.length < 8) out.push(f);
    return out;
  }, [playlists, downloaded, navigate]);
  void likedCount;

  return (
    <div className="m-shortcuts">
      {tiles.map((t) => (
        <button key={t.key} className="m-sc m-tap" onClick={t.go}>
          {t.cover}
          <span className="m-sc-label">{t.label}</span>
        </button>
      ))}
    </div>
  );
}

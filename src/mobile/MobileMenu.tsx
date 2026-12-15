/**
 * The phone's menu — a designed panel instead of the desktop "Your Library" sidebar squeezed into a drawer.
 *
 *   profile row  → Settings
 *   shortcut tiles   Liked Songs · Downloads · Local Music · Encore · Explore · Import
 *   playlists        the listener's own, with their covers (folders first), and a Create button
 *   footer           Settings · About
 *
 * It reads the same stores as the sidebar, so a playlist made on either shows on both.
 */
import { SmoothImg } from "../components/primitives";
import { spotifyHiRes } from "../lib/artwork";
import { useEffect, useMemo } from "react";
import { warmLazyViews } from "../lib/lazyView";
import { ChevronRight, Compass, Info, Link2, Settings as SettingsIcon } from "lucide-react";
import { LibIcon } from "../components/LibraryIcons";
import { CreateMenu } from "../components/CreateMenu";
import { PlaylistThumb, playlistCovers } from "../components/PlaylistThumb";
import { ProfileAvatar } from "../components/ProfileAvatar";
import { shownName, useSession } from "../lib/session";
import { askToImportPlaylist } from "../lib/importSongs";
import { useLibrary } from "../stores/library";
import { useSpotify } from "../lib/spotify";
import { SpotifyIcon } from "../components/SpotifyIcon";
import { useUI } from "../stores/ui";
import { useMobileUI } from "./mobileUi";

function Tile({ icon, label, note, onClick, tint }: { icon: React.ReactNode; label: string; note: string; onClick: () => void; tint: string }) {
  return (
    <button className="m-tile m-tap" onClick={onClick} style={{ ["--tile-tint" as string]: tint }}>
      <span className="m-tile-ico">{icon}</span>
      <span className="m-tile-text">
        <span className="m-tile-label">{label}</span>
        <span className="m-tile-note">{note}</span>
      </span>
    </button>
  );
}

export function MobileMenu() {
  // Opening the menu means a page is about to be opened: make sure every page's code is on its way (idle, one at a time).
  useEffect(() => {
    warmLazyViews();
  }, []);
  const close = useMobileUI((s) => s.setDrawer);
  const navigate = useUI((s) => s.navigate);
  const openSettings = useUI((s) => s.openSettings);
  const openFloating = useUI((s) => s.openFloating);
  const playlists = useLibrary((s) => s.playlists);
  const folders = useLibrary((s) => s.folders);
  const likedCount = useLibrary((s) => s.liked.length);
  const downloadedCount = useLibrary((s) => {
    let n = 0;
    for (const id in s.downloads) if (s.downloads[id].status === "done") n++;
    return n;
  });
  const spotifyStatus = useSpotify((s) => s.status);
  const spotifyPlaylists = useSpotify((s) => s.playlists);
  const spotifyConnecting = useSpotify((s) => s.connecting);
  const connectSpotifyNow = useSpotify((s) => s.connect);
  const mode = useSession((s) => s.mode);
  const username = useSession((s) => s.username);
  const displayName = useSession((s) => s.displayName);
  const name = shownName({ mode, username, displayName }) ?? (mode === "guest" ? "Guest" : "Profile");

  const go = (fn: () => void) => (): void => {
    close(false);
    fn();
  };

  // Folders first, then loose playlists: pinned first, newest first.
  const loose = useMemo(
    () => playlists.filter((p) => !p.folderId).sort((a, b) => Number(!!b.pinned) - Number(!!a.pinned) || b.createdAt - a.createdAt),
    [playlists]
  );

  return (
    <div className="m-menu">
      <button className="m-menu-profile m-tap" onClick={go(() => openSettings())}>
        <ProfileAvatar size={46} />
        <span className="m-menu-who">
          <span className="m-menu-name">{name}</span>
          <span className="m-menu-sub">Settings and account</span>
        </span>
        <ChevronRight className="w-5 h-5 text-ink-faint" />
      </button>

      <div className="m-tiles">
        <Tile tint="#e0457b" icon={<LibIcon kind="liked" />} label="Liked Songs" note={`${likedCount} song${likedCount === 1 ? "" : "s"}`} onClick={go(() => navigate({ name: "library", param: "liked" }))} />
        <Tile tint="#2f9e6f" icon={<LibIcon kind="downloads" />} label="Downloads" note={`${downloadedCount} downloaded`} onClick={go(() => navigate({ name: "downloads" }))} />
        <Tile tint="#d98b2b" icon={<LibIcon kind="local" />} label="Local Music" note="On this device" onClick={go(() => navigate({ name: "local" }))} />
        <Tile tint="#7a5af8" icon={<LibIcon kind="replay" />} label="Encore" note="Your listening stats" onClick={go(() => navigate({ name: "replay" }))} />
        <Tile tint="#2b8fd9" icon={<Compass className="w-5 h-5" />} label="Explore" note="Moods and genres" onClick={go(() => navigate({ name: "explore" }))} />
        <Tile tint="#1db954" icon={<Link2 className="w-5 h-5" />} label="Import" note="Paste a playlist link" onClick={go(askToImportPlaylist)} />
      </div>

      {/* Spotify: connected → the account's playlists, right here; not connected → one tap to connect. */}
      {spotifyStatus.connected ? (
        <div className="m-spotify">
          <button className="m-spotify-head m-tap" onClick={go(() => navigate({ name: "spotify" }))}>
            <span className="m-spotify-ico">
              <SpotifyIcon className="h-full w-full" />
            </span>
            <span className="m-row-text">
              <span className="m-row-title">Spotify</span>
              <span className="m-row-sub">{spotifyStatus.problem ?? `Connected as ${spotifyStatus.name ?? "your account"}`}</span>
            </span>
            <ChevronRight className="w-5 h-5 text-ink-faint" />
          </button>
          {spotifyPlaylists.length > 0 && (
            <div className="m-spotify-list">
              {spotifyPlaylists.map((p) => (
                <button key={p.id} className="m-row m-tap" onClick={go(() => navigate({ name: "spotify", param: p.id }))}>
                  <span className="m-row-cover">{p.thumb ? <SmoothImg src={spotifyHiRes(p.thumb, true)} fallbackSrc={p.thumb} loading="lazy" /> : <LibIcon kind="playlist" />}</span>
                  <span className="m-row-text">
                    <span className="m-row-title">{p.name}</span>
                    <span className="m-row-sub">Spotify{p.owner ? ` · ${p.owner}` : ""}</span>
                  </span>
                </button>
              ))}
            </div>
          )}
        </div>
      ) : (
        <button className="m-spotify-head m-tap m-spotify-connect" disabled={spotifyConnecting} onClick={() => void connectSpotifyNow().catch(() => undefined)}>
          <span className="m-spotify-ico">
            <SpotifyIcon className="h-full w-full" />
          </span>
          <span className="m-row-text">
            <span className="m-row-title">{spotifyConnecting ? "Connecting…" : "Connect Spotify"}</span>
            <span className="m-row-sub">See all your Spotify playlists here</span>
          </span>
          <ChevronRight className="w-5 h-5 text-ink-faint" />
        </button>
      )}

      <div className="m-menu-head">
        <h3>Your playlists</h3>
        <CreateMenu variant="pill" />
      </div>

      <div className="m-menu-list">
        {folders.map((f) => (
          <button key={f.id} className="m-row m-tap" onClick={go(() => navigate({ name: "folder", param: f.id }))}>
            <span className="m-row-ico">
              <LibIcon kind="folder" />
            </span>
            <span className="m-row-text">
              <span className="m-row-title">{f.name}</span>
              <span className="m-row-sub">Folder · {playlists.filter((p) => p.folderId === f.id).length} playlists</span>
            </span>
          </button>
        ))}
        {loose.map((p) => (
          <button key={p.id} className="m-row m-tap" onClick={go(() => navigate({ name: "playlist", param: p.id }))}>
            <PlaylistThumb covers={playlistCovers(p)} size={46} round={8} />
            <span className="m-row-text">
              <span className="m-row-title">{p.name}</span>
              <span className="m-row-sub">Playlist · {p.tracks.length} song{p.tracks.length === 1 ? "" : "s"}</span>
            </span>
          </button>
        ))}
        {folders.length === 0 && loose.length === 0 && (
          <div className="m-empty">
            <p>No playlists yet</p>
            <span>Tap Create to make your first, or import one with a link.</span>
          </div>
        )}
      </div>

      <div className="m-menu-foot">
        <button className="m-foot-btn m-tap" onClick={go(() => openSettings())}>
          <span className="m-foot-ico"><SettingsIcon className="w-[17px] h-[17px]" /></span> Settings
        </button>
        <button className="m-foot-btn m-tap" onClick={go(() => openFloating("about"))}>
          <span className="m-foot-ico"><Info className="w-[17px] h-[17px]" /></span> About
        </button>
      </div>
    </div>
  );
}

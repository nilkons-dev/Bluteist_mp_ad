/**
 * Local music — the user's imported folders as independent collections.
 * The list view shows every imported folder (a picked parent appears with
 * its music-bearing subfolders); opening one scopes songs/albums/artists to
 * it, and its Folders tab walks the folders inside it one level at a time.
 * "All songs" keeps the whole index in one list. Scanning lives in the
 * main process; this view renders from the persisted cache and rescans on
 * request. Renames and removals only edit Blutheist's metadata/index — the
 * folders and files on disk are never touched.
 */
import { useEffect, useMemo, useRef, useState } from "react";
import {
  AlertTriangle,
  ChevronRight,
  FileMusic,
  Folder,
  FolderOpen,
  FolderPlus,
  HardDrive,
  ListMusic,
  MoreHorizontal,
  Music2,
  Pencil,
  Play,
  RefreshCw,
  Search,
  Shuffle,
  Trash2,
  User,
  X,
} from "lucide-react";
import { TrackList } from "../components/TrackList";
import { CollectionHero, HERO_PLAY } from "../components/CollectionHero";
import { CoverStack } from "../components/CoverStack";
import { HERO_PILL, HERO_ROUND } from "../components/PlaylistHero";
import { Artwork, EmptyState, Pills } from "../components/primitives";
import { FitText } from "../components/FitText";
import { collectionFacts } from "../lib/collection";
import { shortTitle } from "../lib/format";
import { usePlayer } from "../stores/player";
import { isUnderPath } from "../../electron/local-paths";
import { useSettings } from "../stores/settings";
import { useUI } from "../stores/ui";
import { isAndroid } from "../lib/platform";
import type { FolderStatus, LocalFolderEntry, LocalTrack } from "../../electron/local-library";
import type { Track } from "../types";
import { localToTrack } from "../lib/localTrack";
import { OPENED_FILES_EVENT } from "../lib/openedFiles";
import { trackMenuItems } from "../lib/trackActions";
import { androidNative } from "../mobile/androidBridge";
import { useLibrary } from "../stores/library";

type Tab = "songs" | "albums" | "artists" | "folders";
type Sort = "title" | "artist" | "recent";

/** The open collection: the route param is "all" or an imported folder path. */
const ALL = "all";

interface LibState {
  folders: LocalFolderEntry[];
  scannedAt: number;
  tracks: LocalTrack[];
  /** files the last scan left out because Blutheist can't play their format */
  unplayable?: { format: string; count: number }[];
}

/** One folder's contents: its subfolders (with how many songs each holds, deeper ones included) and the songs right in it. */
function folderListing(tracks: LocalTrack[], at: string): { folders: [string, number][]; here: Set<string> } {
  const sub = new Map<string, number>();
  const here = new Set<string>();
  for (const t of tracks) {
    if (!isUnderPath(t.path, at)) continue;
    const parts = t.path.slice(at.length).replace(/^[\\/]+/, "").split(/[\\/]/);
    if (parts.length === 1) here.add(t.id);
    else sub.set(parts[0], (sub.get(parts[0]) ?? 0) + 1);
  }
  return { folders: [...sub].sort(([a], [b]) => a.localeCompare(b, undefined, { numeric: true })), here };
}

/** A subfolder's path, written with its parent's own separator. */
const childPath = (parent: string, name: string): string => {
  const sep = parent.includes("\\") ? "\\" : "/";
  return parent.endsWith(sep) ? parent + name : parent + sep + name;
};

/** The route param of the files opened with Blutheist (Open with, a double-click, a drop on the window). */
const OPENED = "opened";

/*
 * The last library the music engine reported, kept on the page. The engine is a separate process the phone has to
 * start, so on a cold start the list used to be blank (or "Scanning…") until it answered. Now the songs show at once
 * and the engine's answer, a moment later, only refreshes them.
 */
const LIB_CACHE = "blutheist.localLibCache";
function readLibCache(): LibState | null {
  if (!isAndroid) return null;
  try {
    const raw = localStorage.getItem(LIB_CACHE);
    if (!raw) return null;
    const o = JSON.parse(raw) as LibState;
    return o && Array.isArray(o.tracks) && Array.isArray(o.folders) ? o : null;
  } catch {
    return null;
  }
}
function writeLibCache(l: LibState): void {
  if (!isAndroid) return;
  // An empty answer is never kept: it would hide the songs on the next start until the engine answered.
  if (l.tracks.length === 0) return;
  try {
    const json = JSON.stringify(l);
    if (json.length < 3_500_000) localStorage.setItem(LIB_CACHE, json);
    else localStorage.removeItem(LIB_CACHE);
  } catch {
    /* storage full or unavailable: the list just loads from the engine next time */
  }
}
/** An answer with no folders and no songs while songs are known is the engine failing to read its store, not an empty phone. */
const looksLost = (cur: LibState | null, next: LibState): boolean =>
  !!cur && cur.tracks.length > 0 && next.tracks.length === 0 && next.folders.length === 0;

export function LocalMusicView() {
  const [lib, setLib] = useState<LibState | null>(readLibCache);
  const libRef = useRef<LibState | null>(lib);
  libRef.current = lib;
  useEffect(() => {
    if (lib) writeLibCache(lib);
  }, [lib]);
  const [opened, setOpened] = useState<LocalTrack[]>([]);
  const [missing, setMissing] = useState<Set<string>>(new Set());
  const [scanning, setScanning] = useState(false);
  /** A scan is running (quiet ones too): the list is read again every few seconds so songs show up as they are found. */
  const [busy, setBusy] = useState(false);
  const scanRef = useRef(false);
  /** Whether the phone lets the app read its music ("unknown" until asked; only matters on Android). */
  const [access, setAccess] = useState<"unknown" | "ok" | "denied">("unknown");
  const [tab, setTab] = useState<Tab>("songs");
  const [sort, setSort] = useState<Sort>("title");
  const [q, setQ] = useState("");
  const [albumFilter, setAlbumFilter] = useState<string | null>(null);
  const [artistFilter, setArtistFilter] = useState<string | null>(null);
  /** the Folders tab's current folder (null: the collection's own) */
  const [folderAt, setFolderAt] = useState<string | null>(null);
  const settings = useSettings();
  const toast = useUI((s) => s.toast);
  const openDialog = useUI((s) => s.openDialog);
  const openContextMenu = useUI((s) => s.openContextMenu);
  const navigate = useUI((s) => s.navigate);
  const rawParam = useUI((s) => (s.view.name === "local" ? s.view.param ?? null : null));
  // On a phone "Local" is simply every song on the device in one list (no folder to dig into first).
  const routeParam = isAndroid && !rawParam ? ALL : rawParam;
  const downloads = useLibrary((s) => s.downloads);

  const openFolder = useMemo(
    () => (routeParam && routeParam !== ALL ? lib?.folders.find((f) => f.path === routeParam) ?? null : null),
    [routeParam, lib]
  );
  // A param pointing at a folder that is no longer imported reads as the list.
  const openPath = routeParam === ALL || routeParam === OPENED || openFolder ? routeParam : null;

  const refresh = async (): Promise<void> => {
    // Each read stands alone: one failing (folder statuses, opened files) must not keep the song list from showing.
    const [libR, statusR, filesR] = await Promise.allSettled([
      window.bytune?.localLibrary(),
      window.bytune?.libraryFolderStatuses?.(),
      window.bytune?.openedFiles?.(),
    ]);
    const l = libR.status === "fulfilled" ? libR.value : undefined;
    if (l && !looksLost(libRef.current, l as LibState)) setLib(l as LibState);
    if (filesR.status === "fulfilled" && filesR.value) setOpened(filesR.value);
    if (statusR.status === "fulfilled" && statusR.value) {
      setMissing(new Set((statusR.value as FolderStatus[]).filter((st) => !st.exists).map((st) => st.path)));
    }
    if (!l) throw new Error("library unavailable");
  };

  /** The first answer can fail while the engine is still starting; ask again (1, 2, 4, 8 s) until one comes. */
  const firstLoad = async (): Promise<void> => {
    for (let i = 0; i < 5 && !stopRef.current; i++) {
      try {
        await refresh();
        return;
      } catch {
        await new Promise<void>((r) => setTimeout(r, 1000 * 2 ** i));
      }
    }
  };
  const stopRef = useRef(false);

  useEffect(() => {
    stopRef.current = false;
    void firstLoad();
    // A song downloaded into the folder (panel drop or Downloads view) lands
    // on disk in the main process — this event carries the fresh scan.
    const onChanged = (e: Event): void => {
      const detail = (e as CustomEvent).detail as LibState | undefined;
      if (detail) setLib(detail);
      else void refresh().catch(() => undefined);
    };
    window.addEventListener("bytune:local-library-updated", onChanged);
    const onOpened = (): void => void refresh().catch(() => undefined);
    window.addEventListener(OPENED_FILES_EVENT, onOpened);
    return () => {
      stopRef.current = true;
      window.removeEventListener("bytune:local-library-updated", onChanged);
      window.removeEventListener(OPENED_FILES_EVENT, onOpened);
    };
  }, []);

  const forgetOpened = (track: Track): void => {
    void window.bytune?.forgetOpenedFile(track.id).then((files) => {
      setOpened(files);
      if (files.length === 0 && routeParam === OPENED) navigate({ name: "local" });
    });
  };

  // Filters are per-collection — a new collection starts clean.
  useEffect(() => {
    setTab("songs");
    setQ("");
    setAlbumFilter(null);
    setArtistFilter(null);
    setFolderAt(null);
  }, [openPath]);

  // First visit on a phone with nothing imported: look for the music already on the device, no folder picking needed.
  const autoScanned = useRef(false);
  useEffect(() => {
    if (!isAndroid || autoScanned.current || !lib) return;
    // No songs yet (nothing imported, or a scan that saw nothing): look for the music on the device right away.
    if (lib.tracks.length === 0) {
      autoScanned.current = true;
      void rescan();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lib]);

  // Every visit refreshes the list quietly, so a song that just arrived on the phone is there.
  const visitScanned = useRef(false);
  useEffect(() => {
    if (!isAndroid || visitScanned.current || !lib || autoScanned.current) return;
    visitScanned.current = true;
    if (lib.tracks.length === 0 || Date.now() - (lib.scannedAt || 0) > 15_000) void rescan(true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lib]);

  const checkAccess = async (): Promise<boolean> => {
    if (!isAndroid) return true;
    const ok = await androidNative.audioAccess();
    setAccess(ok ? "ok" : "denied");
    return ok;
  };
  /** The banner's button: ask Android again; when it won't ask any more, open this app's page in Settings. */
  const fixAccess = async (): Promise<void> => {
    if (await androidNative.requestAudioAccess()) {
      setAccess("ok");
      void rescan();
      return;
    }
    setAccess("denied");
    void androidNative.openAppSettings();
  };
  // Back from Settings (or from the system question): look again, and read the music as soon as it is allowed.
  useEffect(() => {
    if (!isAndroid) return;
    void checkAccess();
    const onShow = (): void => {
      if (document.hidden) return;
      void checkAccess().then((ok) => {
        if (ok && (libRef.current?.tracks.length ?? 0) === 0) void rescan(true);
      });
    };
    document.addEventListener("visibilitychange", onShow);
    return () => document.removeEventListener("visibilitychange", onShow);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // While a scan runs, read the saved list every 2.5 s: the engine saves the songs it has read as it goes.
  useEffect(() => {
    if (!isAndroid || !busy) return;
    const t = window.setInterval(() => void refresh().catch(() => undefined), 2500);
    return () => window.clearInterval(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [busy]);

  const rescan = async (quiet = false): Promise<void> => {
    if (!window.bytune) return;
    // One scan at a time from this screen; asking again while it runs only shows it.
    if (scanRef.current) {
      if (!quiet) setScanning(true);
      return;
    }
    scanRef.current = true;
    setBusy(true);
    if (!quiet) setScanning(true);
    try {
      // Phone: first look for music anywhere on the device (every folder Android's media index knows), then scan it.
      const bridge = window.bytune as unknown as { scanDevice?: (f: boolean, onSeeded?: () => void) => Promise<unknown> };
      // The songs from the phone's media index land in the library before the files are read: show them at once.
      // From here the rest (tags, covers) is background work: the page is free, the buttons work, the list fills in.
      const showSeeded = (): void => {
        setScanning(false);
        void refresh().catch(() => undefined);
      };
      const scanOnce = (): Promise<unknown> =>
        isAndroid && bridge.scanDevice ? bridge.scanDevice(settings.filterNonMusicAudio, showSeeded) : window.bytune!.scanLibrary(settings.filterNonMusicAudio);
      let res = (await scanOnce()) as LibState;
      // A scan that sees no song on a phone is asked again before it is believed (storage can still be waking up).
      for (let again = 1; isAndroid && again <= 2 && res.tracks.length === 0 && !stopRef.current; again++) {
        await new Promise<void>((r) => setTimeout(r, 1500 * again));
        res = (await scanOnce()) as LibState;
      }
      if (!looksLost(libRef.current, res)) setLib(res);
      void refresh().catch(() => undefined);
      if (!quiet) toast("Local library scanned", "success");
    } catch (err) {
      // Refused access is shown as a button on the page, whether or not the scan was a quiet one.
      if (isAndroid && err instanceof Error && /allow access to music/i.test(err.message)) setAccess("denied");
      else if (!quiet) toast(isAndroid && err instanceof Error && err.message ? err.message : "Scan failed", "error");
    } finally {
      scanRef.current = false;
      setBusy(false);
      setScanning(false);
    }
  };

  const addFolders = async (): Promise<void> => {
    if (!window.bytune) return;
    const dir = await window.bytune.pickFolder();
    if (!dir) return;
    setScanning(true);
    try {
      const res = await window.bytune.addLibraryFolders([dir]);
      const n = res.added.length;
      if (n === 0) {
        setLib(res.lib as LibState);
        toast("That folder is already in your library", "info");
        return;
      }
      settings.setLocalMusicFolder(dir);
      const scanned = await window.bytune.scanLibrary(settings.filterNonMusicAudio);
      setLib(scanned as LibState);
      void refresh().catch(() => undefined);
      toast(n === 1 ? `Imported "${res.added[0].name}"` : `Imported ${n} folders`, "success");
    } catch {
      toast("Couldn't import that folder", "error");
    } finally {
      setScanning(false);
    }
  };

  const renameFolder = (entry: LocalFolderEntry): void => {
    openDialog({
      title: `Rename "${entry.displayName ?? entry.name}"`,
      body: "This name is only used inside Blutheist — the folder on disk keeps its own name.",
      initialValue: entry.displayName ?? entry.name,
      confirmLabel: "Rename",
      onConfirm: (value) => {
        void (async () => {
          try {
            const res = await window.bytune?.renameLibraryFolder(entry.path, value);
            if (res) setLib(res as LibState);
            toast("Renamed", "success");
          } catch {
            toast("Couldn't rename", "error");
          }
        })();
      },
    });
  };

  const removeFolder = (entry: LocalFolderEntry): void => {
    openDialog({
      title: `Remove "${entry.displayName ?? entry.name}"?`,
      body: "Removes the folder from Blutheist only — your files stay exactly where they are on disk.",
      confirmLabel: "Remove",
      danger: true,
      onConfirm: () => {
        void (async () => {
          try {
            const res = await window.bytune?.removeLibraryFolder(entry.path);
            if (res) setLib(res as LibState);
            if (routeParam === entry.path) navigate({ name: "local" });
            toast("Removed from Blutheist — files untouched", "success");
          } catch {
            toast("Couldn't remove the folder", "error");
          }
        })();
      },
    });
  };

  // The collection's slice of the index: everything, or the tracks physically
  // under the open folder (a shared parent/child file shows in both collections).
  const scoped: LocalTrack[] = useMemo(() => {
    const all = lib?.tracks ?? [];
    if (!openPath) return [];
    if (openPath === ALL) return all;
    if (openPath === OPENED) return opened;
    return all.filter((t) => isUnderPath(t.path, openPath));
  }, [lib, openPath, opened]);

  // Songs downloaded inside the app are part of the phone's music too: they appear here the moment they finish.
  const downloaded: (Track & { mtime: number })[] = useMemo(() => {
    if (!isAndroid || openPath !== ALL) return [];
    const have = new Set(scoped.map((t) => `${t.title}|${t.artist}`.toLowerCase()));
    const out: (Track & { mtime: number })[] = [];
    for (const d of Object.values(downloads)) {
      if (d.status !== "done") continue;
      const key = `${d.track.title}|${d.track.artist}`.toLowerCase();
      if (have.has(key)) continue;
      out.push({ ...d.track, mtime: Date.now() });
    }
    return out;
  }, [downloads, scoped, openPath]);

  const tracks: (Track & { mtime: number })[] = useMemo(() => {
    let out: (Track & { mtime: number })[] = [...scoped.map(localToTrack), ...downloaded];
    const needle = q.trim().toLowerCase();
    if (needle) {
      out = out.filter(
        (t) =>
          t.title.toLowerCase().includes(needle) ||
          t.artist.toLowerCase().includes(needle) ||
          (t.album ?? "").toLowerCase().includes(needle)
      );
    }
    if (albumFilter) out = out.filter((t) => t.album === albumFilter);
    if (artistFilter) out = out.filter((t) => t.artist === artistFilter);
    const sorted = [...out];
    if (sort === "title") sorted.sort((a, b) => a.title.localeCompare(b.title));
    if (sort === "artist") sorted.sort((a, b) => a.artist.localeCompare(b.artist) || a.title.localeCompare(b.title));
    if (sort === "recent") sorted.sort((a, b) => b.mtime - a.mtime);
    return sorted;
  }, [scoped, downloaded, q, sort, albumFilter, artistFilter]);

  const albums = useMemo(() => {
    const map = new Map<string, { name: string; artist: string; count: number; art?: string }>();
    for (const t of scoped) {
      const key = `${t.album}|${t.artist}`;
      const cur = map.get(key) ?? { name: t.album, artist: t.artist, count: 0, art: t.art };
      cur.count += 1;
      if (!cur.art && t.art) cur.art = t.art;
      map.set(key, cur);
    }
    return [...map.values()].sort((a, b) => a.name.localeCompare(b.name));
  }, [scoped]);

  const artists = useMemo(() => {
    const map = new Map<string, { name: string; count: number; art?: string }>();
    for (const t of scoped) {
      const cur = map.get(t.artist) ?? { name: t.artist, count: 0, art: t.art };
      cur.count += 1;
      if (!cur.art && t.art) cur.art = t.art;
      map.set(t.artist, cur);
    }
    return [...map.values()].sort((a, b) => a.name.localeCompare(b.name));
  }, [scoped]);

  // The Folders tab of a folder collection: its subfolders, one level at a time.
  const folderRoot = openFolder?.path ?? null;
  const rootListing = useMemo(() => (folderRoot ? folderListing(scoped, folderRoot) : null), [scoped, folderRoot]);
  const listing = useMemo(
    () => (folderRoot && folderAt ? folderListing(scoped, folderAt) : rootListing),
    [scoped, folderRoot, folderAt, rootListing]
  );
  const folderTracks = useMemo(() => (listing ? tracks.filter((t) => listing.here.has(t.id)) : []), [tracks, listing]);

  // Files the last scan left out, by format: "3 files left out: Blutheist can't play WMA or ALAC files."
  const leftOut = useMemo(() => {
    const formats = lib?.unplayable ?? [];
    const n = formats.reduce((sum, f) => sum + f.count, 0);
    if (!n) return null;
    const names = formats.map((f) => f.format);
    const list = names.length > 1 ? `${names.slice(0, -1).join(", ")} or ${names[names.length - 1]}` : names[0];
    return `${n} file${n === 1 ? "" : "s"} left out: Blutheist can't play ${list} files.`;
  }, [lib]);

  const scannedLabel =
    lib?.scannedAt && lib.scannedAt > 0
      ? `Scanned ${new Date(lib.scannedAt).toLocaleDateString(undefined, { month: "short", day: "numeric" })}`
      : null;

  const folderTitle = (f: LocalFolderEntry): string => f.displayName ?? f.name;

  /* ---------------- Empty: nothing imported yet ---------------- */
  if (!lib || (lib.folders.length === 0 && opened.length === 0)) {
    return (
      <div className="pt-6">
        {access === "denied" && <AccessBanner onFix={() => void fixAccess()} />}
        <EmptyState
          icon={FolderOpen}
          title="Play your own files"
          body="Import one folder or a whole organised parent — Blutheist keeps each folder as its own collection, with tags and cover art, on your machine only."
          action={
            <button
              onClick={() => void addFolders()}
              disabled={scanning}
              className="mt-4 inline-flex items-center gap-2 h-10 px-5 rounded-full bg-accent text-[14px] font-semibold text-on-primary hover:brightness-110 transition-all disabled:opacity-50"
            >
              <FolderOpen className="w-4 h-4" />
              {scanning ? "Scanning…" : "Choose a folder"}
            </button>
          }
        />
      </div>
    );
  }

  /* ---------------- List: the imported collections ---------------- */
  /** Plays songs as Local Music (its left-panel row shows them playing). */
  const playLocal = (list: Track[], shuffle = false): void => {
    if (!list.length) return;
    if (shuffle) usePlayer.setState({ shuffle: true });
    usePlayer.getState().playQueue(list, shuffle ? Math.floor(Math.random() * list.length) : 0, "__local__");
  };
  /** A folder's options: renaming and removing touch Blutheist's list only, never the disk. */
  const folderMenu =
    (f: LocalFolderEntry) =>
    (x: number, y: number): void =>
      openContextMenu(x, y, [
        { label: "Rename in Blutheist", icon: Pencil, action: () => renameFolder(f) },
        { label: "Remove from Blutheist", icon: Trash2, danger: true, action: () => removeFolder(f) },
      ]);
  const songs = (n: number): string => `${n} song${n === 1 ? "" : "s"}`;

  if (!openPath) {
    const everything = lib.tracks.map(localToTrack);
    const facts = collectionFacts(everything);
    return (
      <div className="pb-14">
        <CollectionHero
          icon={HardDrive}
          kind="On this device"
          title="Local Music"
          covers={lib.tracks.map((t) => t.art)}
          facts={
            <>
              {[facts.songs, `${lib.folders.length} folder${lib.folders.length === 1 ? "" : "s"}`, scannedLabel].filter(Boolean).join(" · ")}
              {leftOut && <span className="block mt-1.5 text-[13px] text-white/55">{leftOut}</span>}
            </>
          }
        >
          <button
            type="button"
            className={HERO_PLAY}
            aria-label="Play all your local music"
            disabled={!everything.length}
            onClick={() => playLocal(everything)}
          >
            <Play className="w-5 h-5 fill-current" />
            Play
          </button>
          <button
            type="button"
            className={HERO_ROUND}
            aria-label="Shuffle"
            title="Shuffle"
            disabled={!everything.length}
            onClick={() => playLocal(everything, true)}
          >
            <Shuffle className="w-5 h-5" />
          </button>
          <button
            type="button"
            className={HERO_ROUND}
            aria-label="Rescan every folder"
            title="Rescan every folder"
            disabled={scanning}
            onClick={() => void rescan()}
          >
            <RefreshCw className={`w-5 h-5 ${scanning ? "animate-spin" : ""}`} />
          </button>
          <button type="button" className={HERO_PILL} disabled={scanning} onClick={() => void addFolders()}>
            <FolderPlus className="w-[18px] h-[18px]" />
            Add folders
          </button>
        </CollectionHero>

        {access === "denied" && <AccessBanner onFix={() => void fixAccess()} />}
        {scanning && <Scanning found={lib.tracks.length} />}

        <section aria-label="Your local music" className="stack-grid mt-8">
          {lib.folders.length > 0 && (
            <CoverStack
              covers={lib.tracks.map((t) => t.art)}
              title="All songs"
              subtitle={`Everything imported · ${songs(lib.tracks.length)}`}
              fallback={ListMusic}
              onOpen={() => navigate({ name: "local", param: ALL })}
              onPlay={everything.length ? () => playLocal(everything) : undefined}
            />
          )}
          {lib.folders.map((f) => {
            const inside = lib.tracks.filter((t) => isUnderPath(t.path, f.path));
            const gone = missing.has(f.path);
            return (
              <CoverStack
                key={f.path}
                covers={inside.map((t) => t.art)}
                title={folderTitle(f)}
                subtitle={gone ? "Folder missing: check the drive, or remove it" : songs(inside.length)}
                warn={gone}
                fallback={FolderOpen}
                onOpen={() => navigate({ name: "local", param: f.path })}
                onPlay={inside.length ? () => playLocal(inside.map(localToTrack)) : undefined}
                onMenu={folderMenu(f)}
                rootProps={{
                  title: f.path,
                  onContextMenu: (e) => {
                    e.preventDefault();
                    e.stopPropagation();
                    folderMenu(f)(e.clientX, e.clientY);
                  },
                }}
              />
            );
          })}
          {opened.length > 0 && (
            <CoverStack
              covers={opened.map((t) => t.art)}
              title="Opened files"
              subtitle={`Opened with Blutheist · ${songs(opened.length)}`}
              fallback={FileMusic}
              onOpen={() => navigate({ name: "local", param: OPENED })}
              onPlay={() => playLocal(opened.map(localToTrack))}
            />
          )}
          <button
            type="button"
            onClick={() => void addFolders()}
            disabled={scanning}
            className="stack-card stack-add group text-left disabled:opacity-50"
          >
            <span className="stack-art grid place-items-center">
              <FolderPlus className="relative w-7 h-7 text-ink-hi/40 group-hover:text-ink-hi/75 transition-colors" />
            </span>
            <span className="block mt-3 text-[15px] font-semibold text-ink-dim group-hover:text-ink-hi transition-colors">
              Import another folder
            </span>
            <span className="block text-[13px] text-ink-faint mt-0.5">Your files stay where they are</span>
          </button>
        </section>
      </div>
    );
  }

  /* ---------------- Inside a collection ---------------- */
  const collectionTitle =
    openPath === ALL ? "All songs" : openPath === OPENED ? "Opened files" : folderTitle(openFolder as LocalFolderEntry);
  const collectionPath = openFolder?.path ?? null;
  // Opened files keep a way out of the list (the files themselves stay where they are).
  const askDelete = (t: Track): void => {
    const isDownload = !t.id.startsWith("local:") && !!downloads[t.id];
    openDialog({
      title: `Delete "${t.title}"?`,
      body: "The song is deleted from this phone for good. This can't be undone.",
      confirmLabel: "Delete",
      danger: true,
      onConfirm: () => {
        void (async () => {
          // Songs the app did not download need "All files access" once, so Android never asks per file again.
          if (!isDownload && !(await androidNative.allFilesAccess())) {
            let asked = false;
            try {
              asked = localStorage.getItem("blutheist.filesAsked") === "1";
              localStorage.setItem("blutheist.filesAsked", "1");
            } catch {
              /* ignore */
            }
            if (!asked) {
              openDialog({
                title: "One-time setup",
                body: "To delete songs without Android asking every time, switch on “Allow access to manage all files” for Blutheist. You do this once, then Delete just deletes.",
                confirmLabel: "Open settings",
                onConfirm: () => {
                  void androidNative.requestAllFilesAccess();
                  toast("Switch it on, come back, and tap Delete again");
                },
              });
              return;
            }
          }
          if (isDownload) {
            useLibrary.getState().removeDownload(t.id);
            toast("Deleted", "success");
            return;
          }
          const path = scoped.find((l) => localToTrack(l).id === t.id)?.path;
          if (!path) {
            toast("Couldn't find the file", "error");
            return;
          }
          const ok = await androidNative.deleteAudio(path);
          if (ok) {
            toast("Deleted from this phone", "success");
            void rescan(true);
          } else {
            toast("Couldn't delete it: Android did not allow it", "error");
          }
        })();
      },
    });
  };
  const menuFor =
    isAndroid && openPath === ALL
      ? (t: Track) => [...trackMenuItems(t), { label: "Delete from phone", icon: Trash2, separatorBefore: true, danger: true, action: () => askDelete(t) }]
      : openPath === OPENED
      ? (t: Track) => [
          ...trackMenuItems(t),
          { label: "Remove from Opened files", icon: X, separatorBefore: true, action: () => forgetOpened(t) },
        ]
      : undefined;
  const facts = collectionFacts(scoped.map(localToTrack));

  return (
    <div className="pb-14">
      <CollectionHero
        icon={openPath === OPENED ? FileMusic : openPath === ALL ? ListMusic : FolderOpen}
        kind={
          <button
            type="button"
            onClick={() => navigate({ name: "local" })}
            title="Back to Local Music"
            className="hover:underline underline-offset-4"
          >
            Local Music
          </button>
        }
        title={collectionTitle}
        covers={tracks.map((t) => t.thumb)}
        facts={
          <>
            {[facts.songs, facts.length, scannedLabel].filter(Boolean).join(" · ")}
            {facts.topArtist && (
              <>
                {" · Top artist: "}
                <span className="font-semibold text-white">{facts.topArtist.name}</span>
              </>
            )}
            {collectionPath && (
              <span className="block mt-1.5 text-[13px] text-white/55 truncate max-w-[70ch]" title={collectionPath}>
                {collectionPath}
              </span>
            )}
            {openPath === OPENED && (
              <span className="block mt-1.5 text-[13px] text-white/55">Songs you opened with Blutheist. The files stay where they are.</span>
            )}
          </>
        }
      >
        {/* Play plays the songs as listed: searched, filtered and sorted. */}
        <button
          type="button"
          className={HERO_PLAY}
          aria-label={`Play ${collectionTitle}`}
          disabled={!tracks.length}
          onClick={() => playLocal(tracks)}
        >
          <Play className="w-5 h-5 fill-current" />
          Play
        </button>
        <button
          type="button"
          className={HERO_ROUND}
          aria-label="Shuffle"
          title="Shuffle"
          disabled={!tracks.length}
          onClick={() => playLocal(tracks, true)}
        >
          <Shuffle className="w-5 h-5" />
        </button>
        <button type="button" className={HERO_ROUND} aria-label="Rescan" title="Rescan" disabled={scanning} onClick={() => void rescan()}>
          <RefreshCw className={`w-5 h-5 ${scanning ? "animate-spin" : ""}`} />
        </button>
        {openFolder && (
          <button
            type="button"
            className={HERO_ROUND}
            aria-label="Folder options"
            title="More options"
            onClick={(e) => folderMenu(openFolder)(e.clientX, e.clientY)}
          >
            <MoreHorizontal className="w-5 h-5" />
          </button>
        )}
      </CollectionHero>

      {missing.has(collectionPath ?? "") && (
        <div className="mt-6 flex items-center gap-2.5 p-3 rounded-xl bg-amber-500/10 text-[13px] text-amber-300">
          <AlertTriangle className="w-4 h-4 shrink-0" />
          This folder can't be reached right now. The list below is Blutheist's last scan: rescan after reconnecting the drive, or
          remove the folder from Blutheist.
        </div>
      )}

      <div className="mt-6 flex items-center gap-2 flex-wrap">
        <Pills
          options={[
            { key: "songs", label: `Songs${scoped.length ? ` · ${scoped.length}` : ""}` },
            { key: "albums", label: `Albums · ${albums.length}` },
            { key: "artists", label: `Artists · ${artists.length}` },
            ...(rootListing && rootListing.folders.length > 0
              ? [{ key: "folders", label: `Folders · ${rootListing.folders.length}` }]
              : []),
          ]}
          value={tab}
          onChange={(k) => setTab(k as Tab)}
        />
        {tab === "songs" && (
          <Pills
            options={[
              { key: "title", label: "Title" },
              { key: "artist", label: "Artist" },
            ]}
            value={sort === "recent" ? "title" : sort}
            onChange={(k) => setSort(k as Sort)}
          />
        )}
        <div className={`relative ml-auto ${isAndroid ? "w-full" : ""}`}>
          <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-3.5 h-3.5 text-ink-faint pointer-events-none" />
          <input
            value={q}
            onChange={(e) => setQ(e.target.value)}
            placeholder="Search your files"
            aria-label="Search your files"
            className={`${isAndroid ? "w-full h-11" : "w-56 h-9"} pl-8 pr-3 rounded-full bg-ink-hi/[0.05] border border-ink-hi/10 text-[13px] text-ink-hi placeholder:text-ink-faint outline-none focus:border-ink-hi/25 focus:bg-ink-hi/[0.07] transition-colors`}
          />
        </div>
      </div>

      {(albumFilter || artistFilter) && (
        <button
          onClick={() => {
            setAlbumFilter(null);
            setArtistFilter(null);
          }}
          className="mt-4 text-[13px] text-ink-dim hover:text-ink-hi transition-colors"
        >
          ← Clear filter: {albumFilter ?? artistFilter}
        </button>
      )}

      {access === "denied" && <AccessBanner onFix={() => void fixAccess()} />}
      {scanning && <Scanning found={lib.tracks.length} />}

      <div className="mt-5">
        {!scanning && tab === "songs" && (scoped.length === 0 || tracks.length === 0) && (
          <EmptyState
            icon={Music2}
            title={scoped.length === 0 ? "No music found in this folder" : "Nothing matches that search"}
            body={scoped.length === 0 ? "Drop some audio files in and rescan." : undefined}
          />
        )}

        {tab === "songs" && tracks.length > 0 && (
          <TrackList tracks={tracks} from="__local__" showAlbum emptyLabel="No songs." menuFor={menuFor} />
        )}

        {tab === "albums" && (
          <div className="stack-grid">
            {albums.map((a) => {
              const inAlbum = scoped.filter((t) => t.album === a.name && t.artist === a.artist);
              return (
                <CoverStack
                  key={`${a.name}|${a.artist}`}
                  covers={[a.art]}
                  title={shortTitle(a.name)}
                  subtitle={`${a.artist} · ${songs(a.count)}`}
                  onOpen={() => {
                    setAlbumFilter(a.name);
                    setTab("songs");
                  }}
                  onPlay={inAlbum.length ? () => playLocal(inAlbum.map(localToTrack)) : undefined}
                />
              );
            })}
          </div>
        )}

        {tab === "folders" && folderRoot && listing && (
          <div className="space-y-6">
            {folderAt && (
              <nav aria-label="Folder path" className="flex items-center gap-1 flex-wrap text-[13px]">
                <button onClick={() => setFolderAt(null)} className="text-ink-dim hover:text-ink-hi transition-colors">
                  {collectionTitle}
                </button>
                {(() => {
                  const crumbs = folderAt.slice(folderRoot.length).replace(/^[\\/]+/, "").split(/[\\/]/);
                  return crumbs.map((name, i) => (
                    <span key={i} className="flex items-center gap-1">
                      <ChevronRight className="w-3.5 h-3.5 text-ink-faint" />
                      {i === crumbs.length - 1 ? (
                        <span className="font-semibold text-ink-hi">{name}</span>
                      ) : (
                        <button
                          onClick={() => setFolderAt(crumbs.slice(0, i + 1).reduce(childPath, folderRoot))}
                          className="text-ink-dim hover:text-ink-hi transition-colors"
                        >
                          {name}
                        </button>
                      )}
                    </span>
                  ));
                })()}
              </nav>
            )}
            {listing.folders.length > 0 && (
              <div className="stack-grid">
                {listing.folders.map(([name, count]) => {
                  const path = childPath(folderAt ?? folderRoot, name);
                  const inside = scoped.filter((t) => isUnderPath(t.path, path));
                  return (
                    <CoverStack
                      key={name}
                      covers={inside.map((t) => t.art)}
                      title={name}
                      subtitle={songs(count)}
                      fallback={Folder}
                      onOpen={() => setFolderAt(path)}
                      onPlay={inside.length ? () => playLocal(inside.map(localToTrack)) : undefined}
                    />
                  );
                })}
              </div>
            )}
            {folderTracks.length > 0 && <TrackList tracks={folderTracks} from="__local__" showAlbum emptyLabel="No songs." />}
            {listing.folders.length === 0 && folderTracks.length === 0 && (
              <EmptyState icon={Music2} title="Nothing matches that search" />
            )}
          </div>
        )}

        {tab === "artists" && (
          <div className="grid sm:grid-cols-2 gap-2">
            {artists.map((a) => (
              <button
                key={a.name}
                onClick={() => {
                  setArtistFilter(a.name);
                  setTab("songs");
                }}
                className="fit-host flex items-center gap-3 p-3 rounded-xl hover:bg-ink-hi/[0.05] transition-colors text-left"
              >
                {a.art ? (
                  <Artwork src={a.art} className="w-11 h-11 rounded-full shrink-0" iconClassName="w-4 h-4" alt="" />
                ) : (
                  <span className="w-11 h-11 rounded-full bg-ink-hi/[0.07] grid place-items-center shrink-0">
                    <User className="w-4 h-4 text-ink-dim" />
                  </span>
                )}
                <span className="min-w-0 flex-1">
                  <FitText text={a.name} className="text-[14px] font-semibold text-ink-hi" />
                  <span className="block text-[12.5px] text-ink-dim">{songs(a.count)}</span>
                </span>
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

/**
 * While nothing has been found yet: a line saying the phone is being searched. Once songs are listed the rest of the
 * work (tags, covers) goes on in the background and says nothing: the list simply fills in.
 */
function Scanning({ found }: { found: number }) {
  if (found > 0) return null;
  return (
    <div className="mt-6 flex items-center gap-3 text-[13px] text-ink-dim">
      <span className="w-4 h-4 rounded-full border-2 border-ink-hi/15 border-t-accent animate-spin" />
      Looking for music on your phone…
    </div>
  );
}

/** Shown when Android has not let the app read the phone's music: the one thing that makes a scan find nothing. */
function AccessBanner({ onFix }: { onFix: () => void }) {
  return (
    <div className="mt-6 rounded-2xl border border-ink-hi/15 bg-ink-hi/[0.06] p-4 flex items-center gap-3">
      <div className="min-w-0 flex-1">
        <div className="text-[14px] font-semibold text-ink-hi">Allow access to your music</div>
        <div className="text-[12.5px] text-ink-dim mt-0.5">Android hasn't let Blutheist read the songs on this phone yet.</div>
      </div>
      <button
        onClick={onFix}
        className="shrink-0 h-9 px-4 rounded-full bg-accent text-[13px] font-semibold text-on-primary active:scale-95 transition-transform"
      >
        Allow
      </button>
    </div>
  );
}

/**
 * Local music library — folder scan, tags, artwork, and the non-music filter
 * for real desktop filesystems.
 *
 *  - scans the user's imported folders recursively for audio files
 *  - reads tags (title/artist/album/genre/duration/cover) with music-metadata,
 *    falling back to filename parsing when tags are empty
 *  - filters non-music audio: files under 30
 *    seconds, and recordings/voice-notes by path and name
 *  - extracts cover art once into userData/local-art and serves it to the
 *    renderer over the localart:// protocol
 *
 * Folders are entries, not bare strings, so Blutheist can hold several
 * independent (and even nested/overlapping) roots with display metadata:
 * renaming a folder in Blutheist only edits the entry — the directory on disk
 * is never renamed, moved or deleted, and removing a folder only drops its
 * index. The scan result is persisted in the `local-library` store, so the
 * view renders instantly from cache and only rescans on request.
 */
import { app } from "electron";
import * as crypto from "crypto";
import * as fs from "fs";
import * as path from "path";
import * as persist from "./persist";
import { isUnderPath } from "./local-paths";
import { isKnownAudio, isPlayableAudio, unplayableFormat } from "./audio-types";

export interface LocalTrack {
  /** stable id — hash of the absolute path */
  id: string;
  path: string;
  title: string;
  artist: string;
  album: string;
  genre?: string;
  duration: number;
  /** seconds, 0 = unknown */
  size: number;
  mtime: number;
  /** localart:// URL for the extracted cover, when one was found */
  art?: string;
  /** the fast cover pass (phone's media index) looked and found none: not asked again until the file changes */
  noArt?: boolean;
  /** the file's own codec (filled in by a scan; also marks an entry as read with these fields) */
  codec?: string;
  /** ReplayGain track gain from the tags, dB */
  gainDb?: number;
}

export interface LocalFolderEntry {
  /** normalized absolute path on the user's machine — the reference only */
  path: string;
  /** the folder's own name at import time (fallback display name) */
  name: string;
  /** Blutheist-only display name set by a rename; the disk folder is untouched */
  displayName?: string;
  /** 0 for entries carried over from the pre-1.1 single-folder format */
  addedAt: number;
}

export interface LocalLibrary {
  folders: LocalFolderEntry[];
  scannedAt: number;
  tracks: LocalTrack[];
  /** files the last scan left out because their format can't play here, per format */
  unplayable?: { format: string; count: number }[];
}

export interface AddFoldersResult {
  lib: LocalLibrary;
  /** entries actually stored (picked roots + their music-bearing subfolders) */
  added: LocalFolderEntry[];
  /** inputs ignored: already imported, missing, or not a directory */
  skipped: string[];
}

export interface FolderStatus {
  path: string;
  exists: boolean;
}

const MIN_DURATION_SEC = 30;
/** Hard ceiling on stored folder entries — protects against pathological picks. */
const MAX_FOLDERS = 200;
/** Same depth limit the scan walk uses. */
const MAX_WALK_DEPTH = 8;
/**
 * Path fragments that are recordings/voice notes/ringtones, not music —
 * the desktop port of mobile's ineligible-local-music gates (MediaStore
 * IS_ALARM/IS_NOTIFICATION/IS_RINGTONE/IS_PODCAST plus its path denylist).
 */
const NON_MUSIC_PATHS = [
  "recordings",
  "voice recorder",
  "sound_recorder",
  "voicenotes",
  "whatsapp voice notes",
  "telegram",
  "screen recorder",
  "call recordings",
  "call_rec",
  "alarms",
  "notifications",
  "ringtones",
  "podcasts",
  "audiobooks",
];
const NON_MUSIC_NAMES = ["voice", "recording", "record_", "call_", "memo", "note", "audio_", "clip"];

function hashPath(p: string): string {
  return crypto.createHash("sha1").update(p.toLowerCase()).digest("hex").slice(0, 16);
}

/**
 * Canonical folder identity: absolute, separator-clean, compared lowercase
 * (same convention as the track-id hash — Windows paths are case-insensitive
 * and erring toward "same folder" can never create duplicate indexes).
 */
function normalizeFolderPath(p: string): string | null {
  if (typeof p !== "string" || !p.trim()) return null;
  try {
    const abs = path.resolve(p.trim());
    // A drive root must remain C:\\, never C: (which is drive-relative).
    const root = path.parse(abs).root;
    return abs.length === root.length ? root : abs.replace(/[\\/]+$/, "");
  } catch {
    return null;
  }
}

function folderKey(p: string): string {
  return p.toLowerCase();
}

function isNonMusic(relPath: string, fileName: string): boolean {
  const rp = relPath.toLowerCase();
  if (NON_MUSIC_PATHS.some((frag) => rp.includes(frag))) return true;
  const name = fileName.toLowerCase();
  return NON_MUSIC_NAMES.some((frag) => name.startsWith(frag) || name.includes(` ${frag} `));
}

function titleFromFile(fileName: string): { title: string; artist?: string } {
  const stem = fileName.replace(/\.[^.]+$/, "").replace(/_/g, " ").trim();
  const dash = /^(.*?)\s*[-–]\s*(.+)$/.exec(stem);
  if (dash && dash[1] && dash[2]) {
    return { artist: dash[1].trim(), title: dash[2].trim() };
  }
  return { title: stem };
}

/** Accept both the current entry shape and the legacy bare-string folders. */
function toFolderEntry(raw: unknown): LocalFolderEntry | null {
  if (typeof raw === "string") {
    const norm = normalizeFolderPath(raw);
    return norm ? { path: norm, name: path.basename(norm) || norm, addedAt: 0 } : null;
  }
  if (raw && typeof raw === "object") {
    const o = raw as { path?: unknown; name?: unknown; displayName?: unknown; addedAt?: unknown };
    const norm = normalizeFolderPath(typeof o.path === "string" ? o.path : "");
    if (!norm) return null;
    const entry: LocalFolderEntry = {
      path: norm,
      name: typeof o.name === "string" && o.name.trim() ? o.name : path.basename(norm) || norm,
      addedAt: typeof o.addedAt === "number" ? o.addedAt : 0,
    };
    if (typeof o.displayName === "string" && o.displayName.trim()) entry.displayName = o.displayName;
    return entry;
  }
  return null;
}

/**
 * Parsed-store cache. The hot path is local playback: every media range
 * request funnels through localTrackById → readLocalLibrary, and re-reading +
 * JSON.parsing the whole store file per request (seeks issue several) is pure
 * overhead. Writes update the cache directly; a generation bump (reset)
 * invalidates it.
 */
let cachedRawLibrary: LocalLibrary | null = null;
let cachedLibraryGeneration = -1;

function readRawLibrary(): LocalLibrary | null {
  if (cachedLibraryGeneration === libraryGeneration && cachedRawLibrary) return cachedRawLibrary;
  const raw = persist.readData("local-library") as LocalLibrary | null;
  cachedRawLibrary = raw && Array.isArray(raw.tracks) ? raw : null;
  cachedLibraryGeneration = libraryGeneration;
  return cachedRawLibrary;
}

export function readLocalLibrary(): LocalLibrary {
  const raw = readRawLibrary();
  if (raw && Array.isArray(raw.tracks)) {
    const byKey = new Map<string, LocalFolderEntry>();
    for (const f of (Array.isArray(raw.folders) ? raw.folders : []).map(toFolderEntry)) {
      if (f && !byKey.has(folderKey(f.path))) byKey.set(folderKey(f.path), f);
    }
    return {
      folders: [...byKey.values()],
      scannedAt: typeof raw.scannedAt === "number" ? raw.scannedAt : 0,
      tracks: raw.tracks,
      ...(Array.isArray(raw.unplayable) ? { unplayable: raw.unplayable } : {}),
    };
  }
  return { folders: [], scannedAt: 0, tracks: [] };
}

/**
 * Serialized store writes. Mutations must land in call order and the last
 * one must win — unordered overlapping writes could persist a stale snapshot
 * over a newer one, and a follow-up read (the scan re-reads the store) must
 * never race the write before it. Every mutator awaits its own save, so by
 * the time the IPC response reaches the renderer the disk copy is current.
 */
let writeChain: Promise<void> = Promise.resolve();
let mutationChain: Promise<unknown> = Promise.resolve();
let libraryGeneration = 0;

/** Serialize the entire read-modify-save, not just writes of stale snapshots. */
function mutateLibrary<T>(work: () => Promise<T>): Promise<T> {
  const generation = libraryGeneration;
  const result = mutationChain.catch(() => undefined).then(() => {
    checkGeneration(generation);
    return work();
  });
  mutationChain = result;
  return result;
}
function checkGeneration(generation: number): void {
  if (generation !== libraryGeneration) throw new Error("Local library operation cancelled by reset");
}
function saveLocalLibrary(lib: LocalLibrary, generation = libraryGeneration): Promise<void> {
  const write = writeChain.then(() => {
    checkGeneration(generation);
    return persist.writeData("local-library", lib);
  });
  writeChain = write.catch((err) => console.warn("[blutheist] local-library save failed:", err));
  // A successful save IS the new on-disk state; keep the read cache hot
  // instead of re-parsing the file on the next local-media request.
  void write.then(() => {
    if (generation === libraryGeneration) {
      cachedRawLibrary = lib;
      cachedLibraryGeneration = generation;
    }
  });
  return write;
}

/**
 * Cancel scans and queued saves, and drain a save already writing to disk.
 * Call before persist.resetAppData(), with new IPC mutations blocked. A
 * metadata parser cannot be aborted, but its late result cannot extract art,
 * emit progress or save the old index. User folders/audio are never touched.
 */
export async function resetLocalLibrary(): Promise<void> {
  libraryGeneration += 1;
  openedCache = null; // its store goes with the reset's data wipe
  await writeChain;
}

function newFolderEntry(norm: string): LocalFolderEntry {
  return { path: norm, name: path.basename(norm) || norm, addedAt: Date.now() };
}

/** Only real directories become entries — a removed drive or a typo must not. */
function isDirectory(p: string): boolean {
  try {
    return fs.statSync(p).isDirectory();
  } catch {
    return false;
  }
}

/** Whether any music file sits anywhere under dir (depth-limited like scan). */
function containsAudio(dir: string, root: string, depth: number): boolean {
  if (depth > MAX_WALK_DEPTH) return false;
  let entries: fs.Dirent[];
  try {
    entries = fs.readdirSync(dir, { withFileTypes: true });
  } catch {
    return false;
  }
  for (const e of entries) {
    if (e.name.startsWith(".")) continue;
    const abs = path.join(dir, e.name);
    if (e.isDirectory()) {
      if (containsAudio(abs, root, depth + 1)) return true;
    } else if (e.isFile() && isPlayableAudio(e.name)) {
      // An organization convenience only — a folder of recordings/voice
      // notes is not a music collection, so mirror the scan's path filter
      // here and never seed an entry the scan would leave empty.
      if (!isNonMusic(path.relative(root, abs).replace(/\\/g, "/"), e.name)) return true;
    }
  }
  return false;
}

/**
 * Immediate subfolders of root that contain music anywhere inside. Importing
 * a parent keeps its own entry (the aggregate) and additionally pins one
 * entry per music-bearing child; deeper structure stays inside those
 * collections — the scan is always recursive, so nothing is ever flattened
 * and no empty subfolder entries are created.
 */
function musicSubfolders(root: string): string[] {
  let entries: fs.Dirent[];
  try {
    entries = fs.readdirSync(root, { withFileTypes: true });
  } catch {
    return [];
  }
  const out: string[] = [];
  for (const e of entries) {
    if (e.name.startsWith(".") || !e.isDirectory()) continue;
    const abs = path.join(root, e.name);
    if (containsAudio(abs, abs, 0)) out.push(abs);
  }
  return out.sort((a, b) => a.localeCompare(b));
}

/**
 * Import folders for the Local library. A picked parent expands into itself
 * plus its immediate music-bearing subfolders, so one import can represent a
 * whole organized tree. Selecting the same folder twice is a no-op; a parent
 * and its child may BOTH be imported — the scan deduplicates the physical
 * files, and each collection scopes its own view.
 */
export function addLibraryFolders(paths: unknown): Promise<AddFoldersResult> {
  return mutateLibrary(() => addLibraryFoldersExclusive(paths));
}

async function addLibraryFoldersExclusive(paths: unknown): Promise<AddFoldersResult> {
  const lib = readLocalLibrary();
  const existing = new Set(lib.folders.map((f) => folderKey(f.path)));
  const added: LocalFolderEntry[] = [];
  const skipped: string[] = [];
  const list = Array.isArray(paths) ? paths.slice(0, MAX_FOLDERS) : [];

  const store = (norm: string): void => {
    const key = folderKey(norm);
    if (existing.has(key) || lib.folders.length >= MAX_FOLDERS) {
      skipped.push(norm);
      return;
    }
    const entry = newFolderEntry(norm);
    lib.folders.push(entry);
    existing.add(key);
    added.push(entry);
  };

  for (const raw of list) {
    const norm = normalizeFolderPath(typeof raw === "string" ? raw : "");
    if (!norm || !isDirectory(norm)) {
      if (norm) skipped.push(norm);
      continue;
    }
    const before = added.length;
    store(norm);
    if (added.length > before || existing.has(folderKey(norm))) {
      // Fresh root (or already present): recognize its music-bearing
      // subfolders as their own collections too.
      for (const sub of musicSubfolders(norm)) store(sub);
    }
  }

  if (added.length > 0) await saveLocalLibrary(lib);
  return { lib, added, skipped };
}

/**
 * Set a Blutheist-only display name for an imported folder. Empty/blank clears
 * the custom name (back to the folder's own). Never touches the filesystem.
 */
export function renameLibraryFolder(p: string, displayName: unknown): Promise<LocalLibrary> {
  return mutateLibrary(() => renameLibraryFolderExclusive(p, displayName));
}

async function renameLibraryFolderExclusive(p: string, displayName: unknown): Promise<LocalLibrary> {
  const lib = readLocalLibrary();
  const norm = normalizeFolderPath(p);
  const entry = norm ? lib.folders.find((f) => folderKey(f.path) === folderKey(norm)) : undefined;
  if (entry) {
    const name = typeof displayName === "string" ? displayName.trim().slice(0, 80) : "";
    if (name) entry.displayName = name;
    else delete entry.displayName;
    await saveLocalLibrary(lib);
  }
  return lib;
}

/**
 * Drop a folder from the library: the entry goes and its tracks with it,
 * unless another remaining root still covers them (parent imported alongside
 * a child). The disk folder and its files are never touched.
 */
export function removeLibraryFolder(p: string): Promise<LocalLibrary> {
  return mutateLibrary(() => removeLibraryFolderExclusive(p));
}

async function removeLibraryFolderExclusive(p: string): Promise<LocalLibrary> {
  const lib = readLocalLibrary();
  const norm = normalizeFolderPath(p);
  if (!norm) return lib;
  const key = folderKey(norm);
  if (!lib.folders.some((f) => folderKey(f.path) === key)) return lib;
  lib.folders = lib.folders.filter((f) => folderKey(f.path) !== key);
  lib.tracks = lib.tracks.filter((t) => lib.folders.some((f) => isUnderPath(t.path, f.path)));
  await saveLocalLibrary(lib);
  return lib;
}

/**
 * Existence of each imported folder's directory — the renderer marks moved/
 * deleted/unmounted roots instead of crashing on them.
 */
export function folderStatuses(): FolderStatus[] {
  return readLocalLibrary().folders.map((f) => ({ path: f.path, exists: isDirectory(f.path) }));
}

/** Legacy replace-all shape (pre-multi-folder callers). Entries are reused so a re-set never wipes display names. */
export function setLibraryFolders(folders: string[]): Promise<LocalLibrary> {
  return mutateLibrary(() => setLibraryFoldersExclusive(folders));
}

async function setLibraryFoldersExclusive(folders: string[]): Promise<LocalLibrary> {
  const lib = readLocalLibrary();
  const byKey = new Map(lib.folders.map((f) => [folderKey(f.path), f]));
  const next: LocalFolderEntry[] = [];
  for (const f of Array.isArray(folders) ? folders : []) {
    const norm = normalizeFolderPath(typeof f === "string" ? f : "");
    if (!norm || !isDirectory(norm)) continue;
    const key = folderKey(norm);
    if (next.some((e) => folderKey(e.path) === key)) continue;
    next.push(byKey.get(key) ?? newFolderEntry(norm));
  }
  lib.folders = next;
  lib.tracks = lib.tracks.filter((t) => next.some((e) => isUnderPath(t.path, e.path)));
  await saveLocalLibrary(lib);
  return lib;
}

/** The cover already on disk for this file when it is newer than the file itself (so it is not stale). */
function freshArt(hash: string, fileMtimeMs: number): string | undefined {
  try {
    const dir = path.join(app.getPath("userData"), "local-art");
    for (const ext of ["jpg", "png"]) {
      const st = fs.statSync(path.join(dir, `${hash}.${ext}`));
      if (st.size > 0 && st.mtimeMs >= fileMtimeMs) return `localart://${hash}.${ext}`;
    }
  } catch {
    /* none yet */
  }
  return undefined;
}

/** Extract the cover; a changed file re-extracts instead of reusing stale art. */
let artDirEnsured = false;
function extractArt(
  hash: string,
  picture: { data: Uint8Array; format: string } | undefined,
  refresh: boolean
): string | undefined {
  // A crafted APIC frame can be hundreds of MB — hard-cap the extracted cover
  // so one hostile file cannot blow up main-process memory or the disk cache.
  const MAX_ART_BYTES = 8 * 1024 * 1024;
  if (!picture?.data?.length || picture.data.length > MAX_ART_BYTES) return undefined;
  try {
    const dir = path.join(app.getPath("userData"), "local-art");
    // One mkdir per process, not one per parsed track — the directory only
    // disappears if something deletes it while we hold userData.
    if (!artDirEnsured) {
      fs.mkdirSync(dir, { recursive: true });
      artDirEnsured = true;
    }
    const ext = picture.format.includes("png") ? "png" : "jpg";
    const file = path.join(dir, `${hash}.${ext}`);
    if (refresh) {
      for (const e of ["jpg", "png"]) {
        try {
          fs.unlinkSync(path.join(dir, `${hash}.${e}`));
        } catch {
          /* absent */
        }
      }
    }
    if (!fs.existsSync(file)) fs.writeFileSync(file, Buffer.from(picture.data));
    return `localart://${hash}.${ext}`;
  } catch {
    return undefined;
  }
}

/**
 * Tag duration in whole seconds. `music-metadata` reports NaN (not
 * undefined) for files with damaged or absent headers, and `?? 0` does not
 * catch NaN — a NaN duration serializes to JSON `null`, which made the whole
 * cloud library row unreadable and broke every sync and restore.
 */
const parsedDuration = (value: number | undefined): number =>
  typeof value === "number" && Number.isFinite(value) ? Math.round(value) : 0;

/**
 * One file's track record: its tags, cover, format and ReplayGain when they
 * read, else what its file name says. `stillCurrent` throws when a reset ran
 * meanwhile, so a late result never extracts a cover.
 */
async function readTrackFile(
  abs: string,
  stat: fs.Stats,
  stillCurrent: () => void = () => undefined,
  hintDuration = 0
): Promise<LocalTrack> {
  const nameParts = titleFromFile(path.basename(abs));
  const track: LocalTrack = {
    id: `local:${hashPath(abs)}`,
    path: abs,
    title: nameParts.title || path.basename(abs),
    artist: nameParts.artist ?? "Unknown artist",
    album: "Unknown album",
    // The length the phone's media index gave, kept when the tags cannot say.
    duration: hintDuration > 0 ? hintDuration : 0,
    size: stat.size,
    mtime: Math.floor(stat.mtimeMs),
  };
  // A cover already on disk that is newer than the file (the phone's fast pass wrote a small thumbnail) is kept: the
  // file's own picture is not read at all, which is most of what makes a tag read slow.
  const keptArt = freshArt(hashPath(abs), stat.mtimeMs);
  try {
    const { parseFile } = await import("music-metadata");
    // The length is read from the file's header first. Asking for an exact length makes the parser read an MP3 from
    // start to finish, which is what made a big collection take minutes; it is only done when the header has no length.
    let meta = await parseFile(abs, { duration: false, skipCovers: !!keptArt });
    if (!(typeof meta.format.duration === "number" && meta.format.duration > 0) && hintDuration <= 0) {
      meta = await parseFile(abs, { duration: true, skipCovers: !!keptArt });
    }
    stillCurrent();
    const c = meta.common;
    // Tag text is untrusted (crafted ID3 frames can be multi-MB); bound every
    // string that lands in the persisted store.
    const bounded = (value: string | undefined): string | undefined =>
      typeof value === "string" ? value.slice(0, 200) : undefined;
    return {
      ...track,
      title: bounded(c.title?.trim()) || track.title,
      artist: bounded(c.artist?.trim()) || bounded(c.albumartist?.trim()) || track.artist,
      album: bounded(c.album?.trim()) || track.album,
      genre: bounded(c.genre?.[0]),
      duration: parsedDuration(meta.format.duration) || track.duration,
      codec: bounded(meta.format.codec)?.toLowerCase(),
      gainDb: Number.isFinite(c.replaygain_track_gain?.dB) ? c.replaygain_track_gain?.dB : undefined,
      // Re-parsed (mtime changed) → refresh the extracted cover too.
      art: keptArt ?? extractArt(hashPath(abs), c.picture?.[0], true),
    };
  } catch {
    stillCurrent();
    return track; // untagged or unreadable — the file name stands
  }
}

/** One song as the phone's media index lists it: path, title, artist, album, length (ms), size (bytes), modified (s). */
type IndexedFile = [string, string, string, string, number, number, number];

const MAX_SEEDED = 30000;

/** The media index writes "<unknown>" where a tag is missing. */
function indexText(value: unknown): string {
  if (typeof value !== "string") return "";
  const t = value.trim().slice(0, 200);
  return t === "<unknown>" ? "" : t;
}

/**
 * The library from the phone's media index, with no file opened: every song the index knows appears at once with
 * the title, artist, album and length it holds (and the folders that hold them), and the scan that follows only adds
 * what a file's own tags have beyond that (cover, genre, ReplayGain). A song already in the library is left exactly as
 * it is. A song of this seed has no `codec` yet, which is how the scan knows to read it properly.
 */
export function seedLibraryFromIndex(rawFiles: unknown, rawRoots: unknown, filterNonMusic: boolean): Promise<{ added: number; total: number }> {
  return mutateLibrary(async () => {
    const lib = readLocalLibrary();
    const have = new Set(lib.tracks.map((t) => t.path));
    const knownFolders = new Set(lib.folders.map((f) => folderKey(f.path)));
    const roots: string[] = [];
    for (const raw of Array.isArray(rawRoots) ? rawRoots.slice(0, MAX_FOLDERS) : []) {
      const norm = normalizeFolderPath(typeof raw === "string" ? raw : "");
      if (norm && isDirectory(norm) && !roots.includes(norm)) roots.push(norm);
    }
    // Longest first, so a file is credited to its own folder rather than a parent that was imported too.
    const byDepth = [...roots].sort((a, b) => b.length - a.length);
    const rootOf = (p: string): string | undefined => byDepth.find((r) => p.startsWith(r.endsWith(path.sep) ? r : r + path.sep));

    const fresh: LocalTrack[] = [];
    const subfolders = new Set<string>();
    for (const row of Array.isArray(rawFiles) ? rawFiles.slice(0, MAX_SEEDED) : []) {
      if (!Array.isArray(row)) continue;
      const [p, title, artist, album, ms, size, modified] = row as IndexedFile;
      if (typeof p !== "string" || !path.isAbsolute(p) || have.has(p)) continue;
      const name = path.basename(p);
      if (!isKnownAudio(name) || unplayableFormat(p)) continue;
      const root = rootOf(p);
      if (!root) continue;
      const duration = Number.isFinite(ms) ? Math.round(ms / 1000) : 0;
      if (duration < MIN_DURATION_SEC) continue;
      const rel = path.relative(root, p).replace(/\\/g, "/");
      if (filterNonMusic && isNonMusic(rel, name)) continue;
      have.add(p);
      const parts = titleFromFile(name);
      fresh.push({
        id: `local:${hashPath(p)}`,
        path: p,
        title: indexText(title) || parts.title || name,
        artist: indexText(artist) || parts.artist || "Unknown artist",
        album: indexText(album) || "Unknown album",
        duration,
        size: Number.isFinite(size) ? size : 0,
        mtime: Number.isFinite(modified) ? Math.floor(modified * 1000) : 0,
      });
      // A folder directly under an imported one that holds music is its own collection too (the same thing importing
      // a parent folder does), worked out from the paths so no folder has to be walked.
      const slash = rel.indexOf("/");
      if (slash > 0) subfolders.add(path.join(root, rel.slice(0, slash)));
    }

    let foldersAdded = 0;
    const folders = [...lib.folders];
    for (const dir of [...roots, ...[...subfolders].sort((a, b) => a.localeCompare(b))]) {
      const key = folderKey(dir);
      if (knownFolders.has(key) || folders.length >= MAX_FOLDERS) continue;
      knownFolders.add(key);
      folders.push(newFolderEntry(dir));
      foldersAdded++;
    }
    if (fresh.length === 0 && foldersAdded === 0) return { added: 0, total: lib.tracks.length };
    const tracks = [...lib.tracks, ...fresh];
    await saveLocalLibrary({ folders, scannedAt: lib.scannedAt, tracks, unplayable: lib.unplayable ?? [] });
    return { added: fresh.length, total: tracks.length };
  });
}

/**
 * One scan at a time. Every visit to Local Music asks for a scan; several full scans of the same thousands of files
 * at once starved the engine's one thread (nothing played, nothing showed) and each started from nothing. A request
 * that arrives while a scan runs joins it; one with different settings waits for it and then runs once more.
 */
let scanRunning: { filterNonMusic: boolean; done: Promise<LocalLibrary> } | null = null;
export async function scanLibrary(
  filterNonMusic: boolean,
  onProgress?: (done: number, total: number) => void
): Promise<LocalLibrary> {
  for (;;) {
    const cur = scanRunning;
    if (!cur) break;
    if (cur.filterNonMusic === filterNonMusic) return cur.done;
    await cur.done.catch(() => undefined);
  }
  const run = scanLibraryNow(filterNonMusic, onProgress);
  const entry = { filterNonMusic, done: run };
  scanRunning = entry;
  try {
    return await run;
  } finally {
    if (scanRunning === entry) scanRunning = null;
  }
}

async function scanLibraryNow(
  filterNonMusic: boolean,
  onProgress?: (done: number, total: number) => void
): Promise<LocalLibrary> {
  const generation = libraryGeneration;
  const existing = readLocalLibrary();
  const folders = existing.folders;
  const files: { abs: string; rel: string }[] = [];
  const seen = new Set<string>();
  /** Folders that could not be listed (storage permission, a card being remounted): their old songs are kept. */
  const failedDirs: string[] = [];
  let lastYield = Date.now();
  // Listing a large collection must never freeze the engine: every request for a song to play shares this thread.
  const breathe = async (): Promise<void> => {
    if (Date.now() - lastYield < 12) return;
    await new Promise<void>((r) => setImmediate(r));
    lastYield = Date.now();
  };
  const listFolders = async (): Promise<void> => {
    for (const folder of folders) {
      const walk = async (dir: string, depth: number): Promise<void> => {
        if (depth > MAX_WALK_DEPTH) return;
        let entries: fs.Dirent[];
        try {
          entries = await fs.promises.readdir(dir, { withFileTypes: true });
        } catch {
          failedDirs.push(dir);
          return;
        }
        await breathe();
        for (const e of entries) {
          if (e.name.startsWith(".")) continue;
          const abs = path.join(dir, e.name);
          if (e.isDirectory()) {
            await walk(abs, depth + 1);
          } else if (e.isFile() && isKnownAudio(e.name)) {
            // One physical file reachable through two imported roots (a parent
            // and its child both added) is indexed once.
            const key = abs.toLowerCase();
            if (seen.has(key)) continue;
            seen.add(key);
            files.push({ abs, rel: path.relative(folder.path, abs) });
          }
        }
      };
      try {
        await walk(folder.path, 0);
      } catch {
        failedDirs.push(folder.path);
      }
      checkGeneration(generation);
    }
  };
  await listFolders();
  // Nothing at all although folders are imported: storage that is still waking up (the media provider after the phone
  // woke, a permission dialog just answered) lists as empty rather than failing. Look again a couple of times before
  // believing it, so a first visit never shows an empty phone.
  for (let again = 1; again <= 2 && folders.length > 0 && files.length === 0; again++) {
    await new Promise<void>((r) => setTimeout(r, 900 * again));
    checkGeneration(generation);
    failedDirs.length = 0;
    seen.clear();
    await listFolders();
  }

  const tracks: LocalTrack[] = [];
  const prevByPath = new Map(existing.tracks.map((t) => [t.path, t]));
  // Files whose format can't play here are left out and counted, so Local Music can say why.
  const unplayable = new Map<string, number>();
  const leaveOut = (format: string): void => void unplayable.set(format, (unplayable.get(format) ?? 0) + 1);
  let done = 0;
  // Results sit at their file's place, so the list keeps the folder order however the parsing interleaves.
  const results: (LocalTrack | null)[] = new Array(files.length).fill(null);
  const visited = new Set<string>();
  /** What one file becomes: its record, or null when it is left out. */
  const readOne = async (f: { abs: string; rel: string }): Promise<LocalTrack | null> => {
    const prev = prevByPath.get(f.abs);
    let stat: fs.Stats;
    try {
      stat = await fs.promises.stat(f.abs);
    } catch {
      return null;
    }
    // Unchanged since the last scan — carry the previous record forward, unless
    // it predates the format fields (codec, ReplayGain …): those read once more.
    if (prev && prev.mtime === Math.floor(stat.mtimeMs) && prev.codec !== undefined) {
      const format = unplayableFormat(prev.path, prev.codec);
      if (format) {
        leaveOut(format);
        return null;
      }
      return prev;
    }
    // WMA and AIFF show by their extension; ALAC needs its tags read (it shares .m4a with AAC).
    const byExtension = unplayableFormat(f.abs);
    if (byExtension) {
      leaveOut(byExtension);
      return null;
    }
    const track = await readTrackFile(f.abs, stat, () => checkGeneration(generation), prev?.duration ?? 0);
    const byCodec = unplayableFormat(f.abs, track.codec);
    if (byCodec) {
      leaveOut(byCodec);
      return null;
    }
    // Mobile parity: sub-30s clips are ineligible, and a track whose duration
    // couldn't be read at all is excluded rather than guessed about.
    if (track.duration < MIN_DURATION_SEC) return null;
    if (filterNonMusic && isNonMusic(f.rel.replace(/\\/g, "/"), path.basename(f.abs))) return null;
    return track;
  };
  // The library is saved while the scan runs (the first songs after a few seconds, then every few more), so a big
  // collection shows up as it is read instead of after the very last file, and a scan cut short (the app closed, the
  // phone's memory cleaner) is picked up again by the next one, which reuses everything already read.
  let lastPartial = Date.now();
  let partialBusy = false;
  let savedOnce = false;
  const savePartial = async (): Promise<void> => {
    if (partialBusy || Date.now() - lastPartial < (savedOnce ? 6000 : 2500)) return;
    partialBusy = true;
    lastPartial = Date.now();
    try {
      const mine = results.filter((t): t is LocalTrack => t !== null);
      const rest = existing.tracks.filter((t) => !visited.has(t.path));
      const snapshot = [...mine, ...rest];
      if (snapshot.length === 0) return;
      savedOnce = true;
      await mutateLibrary(async () => {
        await saveLocalLibrary(
          { folders: readLocalLibrary().folders, scannedAt: existing.scannedAt, tracks: withLiveArt(snapshot), unplayable: existing.unplayable ?? [] },
          generation
        );
      });
    } catch {
      /* the final save below is the one that counts */
    } finally {
      partialBusy = false;
    }
  };
  let nextIndex = 0;
  const worker = async (): Promise<void> => {
    for (;;) {
      const i = nextIndex++;
      if (i >= files.length) return;
      checkGeneration(generation);
      const f = files[i];
      results[i] = await readOne(f);
      visited.add(f.abs);
      done++;
      if (onProgress && done % 10 === 0) onProgress(done, files.length);
      if (done % 25 === 0) await breathe();
      void savePartial();
    }
  };
  // Three files at a time: the waits on the phone's storage overlap, and the engine's thread still has room for a song.
  await Promise.all(Array.from({ length: Math.min(3, files.length) }, () => worker()));
  for (const t of results) if (t) tracks.push(t);

  checkGeneration(generation);
  // A folder that could not be listed this time is not an empty folder: its songs from the last scan stay. Without
  // this a moment of missing storage permission (or a remounting card) wiped the whole library, and the songs
  // "came and went" from one visit to the next.
  if (failedDirs.length) {
    const have = new Set(tracks.map((t) => t.path));
    for (const prev of existing.tracks) {
      if (have.has(prev.path)) continue;
      if (failedDirs.some((d) => prev.path === d || prev.path.startsWith(d.endsWith(path.sep) ? d : d + path.sep))) {
        tracks.push(prev);
        have.add(prev.path);
      }
    }
  }
  // Nothing found although songs were found before: if some of those files are still on disk the listing was what
  // failed (no permission yet, storage not ready), not the music. Keep the library as it was.
  let listingFailed = false;
  if (files.length === 0 && existing.tracks.length > 0 && tracks.length === 0) {
    // Songs were here a moment ago and now nothing is listed anywhere. Keep them, whether or not a few paths still
    // answer: a library is never emptied by a scan that could not see the storage. (Removing a folder, or songs
    // that really are gone, still clears them: a later scan that does list files replaces this list.)
    tracks.push(...existing.tracks);
    listingFailed = true;
  }
  const lib: LocalLibrary = {
    folders,
    // A scan that saw nothing does not count as done: the next visit scans again at once.
    scannedAt: listingFailed ? existing.scannedAt : Date.now(),
    tracks,
    unplayable: [...unplayable].map(([format, count]) => ({ format, count })),
  };
  // The scan is long-lived; a rename/add/remove that ran while files were
  // being parsed must survive the scan's save. Serialized with the other
  // mutations, and the folder list is re-read at commit time — the scan
  // contributes its tracks, never a stale folder snapshot.
  await mutateLibrary(async () => {
    await saveLocalLibrary({ ...lib, tracks: withLiveArt(lib.tracks), folders: readLocalLibrary().folders }, generation);
  });
  checkGeneration(generation);
  onProgress?.(files.length, files.length);
  return lib;
}

/**
 * A scan reads the library once and saves its own list at the end; covers the phone's fast pass recorded in the
 * meantime are carried over into it rather than lost. (A "no cover" verdict only for a file that has not changed.)
 */
function withLiveArt(tracks: LocalTrack[]): LocalTrack[] {
  const live = new Map<string, LocalTrack>();
  for (const t of readLocalLibrary().tracks) if (t.art || t.noArt) live.set(t.path, t);
  if (live.size === 0) return tracks;
  return tracks.map((t) => {
    if (t.art) return t;
    const l = live.get(t.path);
    if (!l) return t;
    if (l.art) return { ...t, art: l.art };
    return Math.abs(l.mtime - t.mtime) < 2000 ? { ...t, noArt: true } : t;
  });
}

/**
 * Songs that still lack a cover, as [path, name] pairs for the phone's fast cover pass (it writes small thumbnails
 * to userData/local-art/<name>.jpg). Songs it already looked at and found nothing for are not asked again.
 */
export function artTargets(): Array<[string, string]> {
  const out: Array<[string, string]> = [];
  for (const t of readLocalLibrary().tracks) {
    if (t.art || t.noArt) continue;
    out.push([t.path, t.id.slice("local:".length)]);
  }
  return out;
}

/** Records the covers the fast pass wrote (by name) and the songs it found none for. Saved once. */
export function attachArt(rawNames: unknown, rawMissed: unknown): Promise<number> {
  const names = new Map<string, string>();
  for (const n of Array.isArray(rawNames) ? rawNames.slice(0, 5000) : []) {
    const m = typeof n === "string" ? /^([a-f0-9]{16})\.(jpg|png)$/.exec(n) : null;
    if (m) names.set(m[1], `localart://${m[1]}.${m[2]}`);
  }
  const missed = new Set<string>();
  for (const n of Array.isArray(rawMissed) ? rawMissed.slice(0, 5000) : []) if (typeof n === "string" && /^[a-f0-9]{16}$/.test(n)) missed.add(n);
  if (names.size === 0 && missed.size === 0) return Promise.resolve(0);
  return mutateLibrary(async () => {
    const lib = readLocalLibrary();
    let changed = 0;
    const tracks = lib.tracks.map((t) => {
      const h = t.id.slice("local:".length);
      const art = names.get(h);
      if (art && t.art !== art) {
        changed++;
        return { ...t, art, noArt: undefined };
      }
      if (!t.art && missed.has(h) && !t.noArt) {
        changed++;
        return { ...t, noArt: true };
      }
      return t;
    });
    if (changed > 0) await saveLocalLibrary({ ...lib, tracks });
    return changed;
  });
}

/** Read one extracted cover off disk for the localart:// protocol. */
export function readArtFile(name: string): { data: Buffer; mime: string } | null {
  if (!/^[a-f0-9]{16}\.(jpg|png)$/.test(name)) return null;
  try {
    const file = path.join(app.getPath("userData"), "local-art", name);
    return { data: fs.readFileSync(file), mime: name.endsWith(".png") ? "image/png" : "image/jpeg" };
  } catch {
    return null;
  }
}

/**
 * Cover bytes for a localart:// thumb URL (palette extraction IPC). The name
 * is strictly validated: only the app's own extracted-cover cache is
 * addressable, never arbitrary files.
 */
export function readLocalArtThumb(thumb: string): { data: Buffer; mime: string } | null {
  const m = /^localart:\/\/([a-f0-9]{16}\.(jpg|png))$/i.exec(String(thumb ?? "").trim());
  if (!m) return null;
  return readArtFile(m[1].toLowerCase());
}

export function localTrackById(id: string): LocalTrack | null {
  return readLocalLibrary().tracks.find((t) => t.id === id) ?? openedFiles().find((t) => t.id === id) ?? null;
}

/* ------------------------- files opened with Blutheist ------------------------- */

const OPENED_STORE = "opened-files";
const MAX_OPENED = 200;
let openedCache: LocalTrack[] | null = null;

/**
 * Files opened with Blutheist (Open with, a double-click, a drop on the window),
 * newest first. They live apart from the imported folders, so a rescan never
 * drops them and the scan's 30-second minimum doesn't apply; the list holds
 * only files the user handed over, which is what makes them playable by id.
 */
export function openedFiles(): LocalTrack[] {
  if (!openedCache) {
    const raw = persist.readData(OPENED_STORE);
    openedCache = Array.isArray(raw) ? (raw as LocalTrack[]).filter((t) => typeof t?.id === "string" && typeof t.path === "string") : [];
  }
  return openedCache;
}

async function saveOpened(list: LocalTrack[]): Promise<void> {
  openedCache = list;
  await persist.writeData(OPENED_STORE, list);
}

/** Read these files and add them to the opened list. Folders, other files and what can't play are skipped;
 *  `unplayable` names the formats of the audio files left out ("WMA", "ALAC"). */
export async function openFiles(paths: string[]): Promise<{ tracks: LocalTrack[]; unplayable: string[] }> {
  const tracks: LocalTrack[] = [];
  const unplayable: string[] = [];
  for (const p of paths) {
    const abs = path.resolve(p);
    let stat: fs.Stats;
    try {
      stat = fs.statSync(abs);
    } catch {
      continue;
    }
    if (!stat.isFile() || !isKnownAudio(abs)) continue;
    const byExtension = unplayableFormat(abs);
    if (byExtension) {
      unplayable.push(byExtension);
      continue;
    }
    const track = await readTrackFile(abs, stat);
    const byCodec = unplayableFormat(abs, track.codec);
    if (byCodec) unplayable.push(byCodec);
    else if (!tracks.some((t) => t.id === track.id)) tracks.push(track);
  }
  if (tracks.length) {
    const ids = new Set(tracks.map((t) => t.id));
    await saveOpened([...tracks, ...openedFiles().filter((t) => !ids.has(t.id))].slice(0, MAX_OPENED));
  }
  return { tracks, unplayable };
}

/** Take a file off the opened list (the file itself stays where it is). */
export async function forgetOpenedFile(id: string): Promise<LocalTrack[]> {
  await saveOpened(openedFiles().filter((t) => t.id !== id));
  return openedFiles();
}

export function localStreamPath(id: string): string | null {
  const t = localTrackById(id);
  if (!t) return null;
  try {
    fs.accessSync(t.path);
    return t.path;
  } catch {
    return null;
  }
}

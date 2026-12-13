/**
 * The phone's real-time spectrum. The song is NOT routed through the page's audio graph (that was what made songs
 * stutter); instead Android's Visualizer reads the sound the phone is actually outputting and sends 30 band levels
 * about 25 times a second (BlutheistNative.spectrumStart). It works with the equalizer on or off, because it listens
 * to the players' output, not to the web page's audio. Needs the microphone permission (Android requires it for any
 * audio-output analysis; nothing is recorded).
 *
 * It heals itself: the meter asks for levels every frame while a song plays, so that same call is the watchdog. If no
 * levels have arrived for a moment (the Visualizer died, its audio session was replaced, the phone reclaimed it), or
 * only silence has arrived for a long time while a song plays, the reader is stopped and started again. Nothing here
 * ever gives up for good: a refused permission is asked about again after a day, and checked on every start.
 */
import { androidNative } from "./androidBridge";
import { isAndroid } from "./env";

const ASKED_KEY = "blutheist.spectrumAsked";
/** Asks about the microphone permission at most this many times in a day. */
const MAX_ASKS_PER_DAY = 3;
const DAY_MS = 24 * 3600 * 1000;
/** No levels for this long while the reader should be running: start it again. */
const STALE_MS = 1500;
/** Only silence for this long while a song plays: start it again (it may be listening to a replaced audio session). */
const SILENT_RESTART_MS = 8000;
/** At most one restart this often. */
const RESTART_GAP_MS = 4000;

let bands: number[] | null = null;
let at = 0;
let wired = false;
/** The reader is wanted (a song plays and the meter is on screen). */
let wanted = false;
/** A start is in progress or done; reset to false when it fails or the reader is stopped. */
let running = false;
let startedAt = 0;
let lastRestart = 0;
/** When the levels last held any sound (while wanted). */
let lastSound = 0;
/** A start is waiting on the permission question or the native reader: the watchdog leaves it alone. */
let starting = false;
/** Bumped on every stop and restart, so a start that finishes late knows it is no longer wanted. */
let epoch = 0;

function wire(): void {
  if (wired) return;
  wired = true;
  void androidNative.onSpectrum((b) => {
    bands = b;
    at = performance.now();
    if (b.some((x) => x > 4)) lastSound = at;
  });
}

function mayAsk(): boolean {
  try {
    const raw = JSON.parse(localStorage.getItem(ASKED_KEY) || "null") as { n: number; at: number } | null;
    const now = Date.now();
    const cur = raw && now - raw.at < DAY_MS ? raw : { n: 0, at: now };
    if (cur.n >= MAX_ASKS_PER_DAY) return false;
    localStorage.setItem(ASKED_KEY, JSON.stringify({ n: cur.n + 1, at: cur.at }));
  } catch {
    /* storage unavailable: ask */
  }
  return true;
}

async function begin(): Promise<void> {
  const mine = ++epoch;
  running = true;
  starting = true;
  wire();
  let granted = await androidNative.spectrumPermission();
  if (!granted && mine === epoch && mayAsk()) granted = await androidNative.requestSpectrumPermission();
  const ok = granted && mine === epoch ? await androidNative.spectrumStart() : false;
  if (mine !== epoch) {
    // Stopped (or restarted) while this start was under way: the newer call owns the reader now.
    if (ok && !wanted) void androidNative.spectrumStop();
    return;
  }
  starting = false;
  if (!ok) {
    running = false;
    return;
  }
  startedAt = performance.now();
  lastSound = startedAt;
  at = 0;
}

/** Starts the native reader while a song plays and the player is on screen. Safe to call repeatedly. */
export async function startLiveSpectrum(): Promise<void> {
  if (!isAndroid) return;
  wanted = true;
  if (running) return;
  await begin();
}

export function stopLiveSpectrum(): void {
  wanted = false;
  epoch++;
  starting = false;
  if (!running) return;
  running = false;
  bands = null;
  void androidNative.spectrumStop();
}

/** Starts the reader again from scratch (a new Visualizer on the current audio session). */
function restart(now: number): void {
  if (now - lastRestart < RESTART_GAP_MS) return;
  lastRestart = now;
  running = false;
  starting = false;
  bands = null;
  void androidNative.spectrumStop().then(() => {
    if (wanted && !running) void begin();
  });
}

/** The latest real levels (0..1 per band), or null when there are none yet (the page's own meter shows meanwhile). */
export function liveLevels(): number[] | null {
  if (!wanted) return null;
  const now = performance.now();
  if (!running) {
    // Wanted but not running: the last start failed or the reader was stopped under us. Try again, calmly.
    restart(now);
    return null;
  }
  if (starting) return null;
  if (now - startedAt > STALE_MS && now - at > STALE_MS) {
    restart(now); // nothing has come in for a while
    return null;
  }
  if (!bands || now - at > 400) return null;
  if (now - lastSound > SILENT_RESTART_MS) {
    // Silence only, for a long time, while a song plays: listen again on the current audio session.
    lastSound = now;
    restart(now);
    return null;
  }
  return bands.map((v) => v / 100);
}

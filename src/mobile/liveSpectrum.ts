/**
 * The phone's real-time spectrum. The song is NOT routed through the page's audio graph (that was what made songs
 * stutter); instead Android's Visualizer reads the sound the phone is actually outputting and sends 30 band levels
 * about 25 times a second (BlutheistNative.spectrumStart). It works with the equalizer on or off, because it listens
 * to the players' output, not to the web page's audio. Needs the microphone permission (Android requires it for any
 * audio-output analysis; nothing is recorded); it is asked again on a later start (up to 3 times) if it was refused.
 * Without it, or on a phone that refuses the analysis, the meter falls back to its own animation.
 */
import { androidNative } from "./androidBridge";
import { isAndroid } from "./env";

const ASKED_KEY = "blutheist.spectrumAsked";
const MAX_ASKS = 3;
/** After a silent-only run the reader is retried this much later (a quiet intro must not disable it for good). */
const RETRY_MS = 30_000;

let bands: number[] | null = null;
let at = 0;
let wired = false;
let running = false;
let startedAt = 0;
let sawSignal = false;
let unsupportedUntil = 0;

function wire(): void {
  if (wired) return;
  wired = true;
  void androidNative.onSpectrum((b) => {
    bands = b;
    at = performance.now();
    if (!sawSignal && b.some((x) => x > 4)) sawSignal = true;
  });
}

/** Starts the native reader while a song plays and the player is on screen. Safe to call repeatedly. */
export async function startLiveSpectrum(): Promise<void> {
  if (!isAndroid || running || performance.now() < unsupportedUntil) return;
  running = true;
  wire();
  let granted = await androidNative.spectrumPermission();
  if (!granted) {
    let asked = 0;
    try {
      asked = Number(localStorage.getItem(ASKED_KEY)) || 0;
      localStorage.setItem(ASKED_KEY, String(asked + 1));
    } catch {
      /* ignore */
    }
    if (asked >= MAX_ASKS) {
      running = false;
      return;
    }
    granted = await androidNative.requestSpectrumPermission();
  }
  if (!granted || !(await androidNative.spectrumStart())) {
    running = false;
    return;
  }
  startedAt = performance.now();
  sawSignal = false;
}

export function stopLiveSpectrum(): void {
  if (!running) return;
  running = false;
  bands = null;
  void androidNative.spectrumStop();
}

/** The latest real levels (0..1 per band), or null when there are none (not running, no signal, refused). */
export function liveLevels(): number[] | null {
  if (!running || !bands) return null;
  const now = performance.now();
  if (now - at > 400) return null;
  // A phone that "works" but only ever reports silence: stop trying, the page's own meter takes over.
  if (!sawSignal && now - startedAt > 10_000) {
    unsupportedUntil = now + RETRY_MS;
    stopLiveSpectrum();
    return null;
  }
  return bands.map((v) => v / 100);
}

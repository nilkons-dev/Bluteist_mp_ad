/**
 * The phone's real-time spectrum. The song is NOT routed through the page's audio graph (that was what made songs
 * stutter); instead Android's Visualizer reads the sound the phone is actually outputting and sends 30 band levels
 * about 20 times a second (BlutheistNative.spectrumStart). Needs the microphone permission (Android requires it for
 * any audio-output analysis; nothing is recorded), asked once; without it, or on a phone that refuses the output mix,
 * the meter falls back to its own animation.
 */
import { androidNative } from "./androidBridge";
import { isAndroid } from "./env";

const ASKED_KEY = "blutheist.spectrumAsked";

let bands: number[] | null = null;
let at = 0;
let wired = false;
let running = false;
let startedAt = 0;
let sawSignal = false;
let unsupported = false;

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
  if (!isAndroid || running || unsupported) return;
  running = true;
  wire();
  let granted = await androidNative.spectrumPermission();
  if (!granted) {
    let asked = false;
    try {
      asked = localStorage.getItem(ASKED_KEY) === "1";
      localStorage.setItem(ASKED_KEY, "1");
    } catch {
      /* ignore */
    }
    if (asked) {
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
  if (!sawSignal && now - startedAt > 4000) {
    unsupported = true;
    stopLiveSpectrum();
    return null;
  }
  return bands.map((v) => v / 100);
}

/**
 * The phone's song player: Android's own media stack (BlutheistAudio, Media3 ExoPlayer) instead of the page's <audio>
 * element. A NativeDeck looks like the HTMLAudioElement the audio engine already drives (src, play(), pause(),
 * currentTime, volume, the usual events), so the engine's logic (queue, crossfade, gapless, loudness) is unchanged;
 * only the sound itself is produced natively, where the page's load cannot make it stutter.
 *
 * The native player is always used, equalizer on or off: the equalizer is Android's own effect on the players' shared
 * audio session (nativeEqSet), so switching it needs no restart. Only a phone with no usable equalizer effect falls
 * back to the page's Web Audio graph (the app restarts into the <audio>-element engine once, and remembers).
 */
import { Capacitor, registerPlugin, type PluginListenerHandle } from "@capacitor/core";
import { isAndroid } from "./env";

type NativeEvent = { id: number; gen: number; type: string; pos: number; dur: number; buf: number; code?: number; message?: string; mid?: string };

export interface RunwayItem {
  id: string;
  url: string;
  vol: number;
  /** What the lock screen shows when the player reaches this song by itself (the page may be asleep by then). */
  title?: string;
  artist?: string;
  album?: string;
  art?: string;
  /** seconds, 0 when unknown */
  dur?: number;
}

interface AudioPlugin {
  load(o: { id: number; url: string; at?: number; gen: number }): Promise<void>;
  clear(o: { id: number; gen: number }): Promise<void>;
  play(o: { id: number; ramp?: number }): Promise<void>;
  pause(o: { id: number; ramp?: number }): Promise<void>;
  seek(o: { id: number; ms: number }): Promise<void>;
  setVolume(o: { id: number; v: number }): Promise<void>;
  setSpeed(o: { rate: number }): Promise<void>;
  setMain(o: { id: number }): Promise<void>;
  chainNext(o: { id: number; url: string; gen: number; vol: number }): Promise<void>;
  chainStart(): Promise<void>;
  chainCancel(o: { id: number; gen: number; started?: boolean }): Promise<void>;
  runwaySet(o: { id: number; current: string; gain: number; items: RunwayItem[] }): Promise<{ ok: boolean; why?: string; native?: string }>;
  runwayClear(o: { id: number }): Promise<void>;
  runwaySkip(o: { id: number }): Promise<{ ok: boolean; mid?: string }>;
  eqSet(o: { enabled: boolean; gains: number[]; freqs: number[] }): Promise<{ bands: number }>;
  addListener(name: "audio", fn: (e: NativeEvent) => void): Promise<PluginListenerHandle>;
}

const Plugin = registerPlugin<AudioPlugin>("BlutheistAudio");
const PREF_KEY = "blutheist.audioEngine";
const EQ_FLAG = "blutheist.nativeEq";
const GLIDE_MS = 150;

/** True when this build can play through the native player and the user has not forced the element engine. */
export function nativeAudioAvailable(): boolean {
  if (!isAndroid) return false;
  try {
    if (localStorage.getItem(PREF_KEY) === "web") return false;
  } catch {
    /* ignore */
  }
  return Capacitor.isPluginAvailable("BlutheistAudio");
}

/** Falls back to the element engine for good (until the preference is cleared) and restarts the page. */
export function abandonNativeAudio(): void {
  try {
    localStorage.setItem(PREF_KEY, "web");
  } catch {
    /* ignore */
  }
  window.location.reload();
}

const decks: NativeDeck[] = [];
let listening = false;

function listen(): void {
  if (listening) return;
  listening = true;
  void Plugin.addListener("audio", (e) => decks[e.id]?.onNative(e));
}

export function nativeSetMain(id: number): void {
  void Plugin.setMain({ id }).catch(() => undefined);
}

export class NativeDeck extends EventTarget {
  readonly id: number;
  // the HTMLAudioElement fields the engine writes and ignores
  preload = "auto";
  crossOrigin: string | null = "anonymous";
  preservesPitch = true;
  error: { code: number; message: string } | null = null;
  seeking = false;

  paused = true;
  ended = false;
  readyState = 0;
  private _src = "";
  private _gen = 0;
  private _pos = 0; // seconds, as last reported
  private _posAt = 0;
  private _dur = NaN;
  private _buf = 0;
  private _rate = 1;
  private _vol = 1;
  private _sentVol = -1;
  private _volAt = 0;
  private _volTimer = 0;
  /** True once the native player started this deck by itself as the follow-on of the song that just ran out. */
  chained = false;
  private _native = false; // the native player says it is playing
  private _cmdAt = 0;
  /** Called when the native player moved on to the next queued (runway) song by itself; `mid` is its track id. */
  onAdvance: ((mid: string) => void) | null = null;
  /** Called when the native player had to drop its queued songs (one of them failed to load). */
  onRunwayLost: (() => void) | null = null;
  private _rwUrls = new Map<string, string>();

  constructor(id: number) {
    super();
    this.id = id;
    decks[id] = this;
    listen();
  }

  /* ---------- element surface ---------- */

  get src(): string {
    return this._src;
  }
  set src(url: string) {
    this._src = url;
    this.resetState();
    if (!url) {
      void Plugin.clear({ id: this.id, gen: this._gen }).catch(() => undefined);
      return;
    }
    void Plugin.load({ id: this.id, url, gen: this._gen }).catch((e: unknown) => this.fail(e));
    this.flushVolume(true);
  }
  get currentSrc(): string {
    return this._src;
  }
  removeAttribute(name: string): void {
    if (name === "src") this._src = "";
  }
  load(): void {
    if (!this._src) {
      this.resetState();
      void Plugin.clear({ id: this.id, gen: this._gen }).catch(() => undefined);
      this.dispatchEvent(new Event("emptied"));
      return;
    }
    // re-request the same source and carry on from where it was
    const at = Math.round(this.currentTime * 1000);
    this.resetState();
    this._pos = at / 1000;
    void Plugin.load({ id: this.id, url: this._src, at, gen: this._gen }).catch((e: unknown) => this.fail(e));
  }

  play(): Promise<void> {
    if (!this._src) return Promise.reject(new DOMException("no source", "NotSupportedError"));
    this.paused = false;
    this.ended = false;
    this._cmdAt = performance.now();
    return Plugin.play({ id: this.id, ramp: GLIDE_MS }).then(() => undefined);
  }
  pause(): void {
    if (this.paused) return;
    this.paused = true;
    this._cmdAt = performance.now();
    this._posAt = 0;
    void Plugin.pause({ id: this.id, ramp: GLIDE_MS }).catch(() => undefined);
  }

  get currentTime(): number {
    if (this._native && !this.paused && this._posAt) {
      const t = this._pos + ((performance.now() - this._posAt) / 1000) * this._rate;
      return Number.isFinite(this._dur) ? Math.min(t, this._dur) : t;
    }
    return this._pos;
  }
  set currentTime(sec: number) {
    if (!Number.isFinite(sec) || sec < 0) return;
    this._pos = sec;
    this._posAt = performance.now();
    this.ended = false;
    void Plugin.seek({ id: this.id, ms: Math.round(sec * 1000) }).catch(() => undefined);
  }
  get duration(): number {
    return this._dur;
  }
  get buffered(): { length: number; start(i: number): number; end(i: number): number } {
    const b = this._buf;
    return { length: b > 0 ? 1 : 0, start: () => 0, end: () => b };
  }

  get volume(): number {
    return this._vol;
  }
  set volume(v: number) {
    this._vol = Math.min(1, Math.max(0, v));
    this.flushVolume(false);
  }
  get playbackRate(): number {
    return this._rate;
  }
  set playbackRate(r: number) {
    if (r === this._rate) return;
    this._rate = r;
    void Plugin.setSpeed({ rate: r }).catch(() => undefined);
  }
  setSinkId(): Promise<void> {
    return Promise.resolve();
  }

  /* ---------- internals ---------- */

  /**
   * Prepares `url` here (paused) as the song to start the instant the other deck runs out. The native player does the
   * hand-over itself, so the queue keeps moving with the screen off and the page frozen.
   */
  chainSrc(url: string, vol: number): void {
    this._src = url;
    this.resetState();
    void Plugin.chainNext({ id: this.id, url, gen: this._gen, vol }).catch(() => {
      // refused (this deck is the main one): nothing was prepared, nothing to cancel natively
      this._src = "";
      this.resetState();
    });
  }

  /** Starts the prepared follow-on song right now (Next pressed). Rejects when nothing valid is prepared. */
  chainStartNow(): Promise<void> {
    return Plugin.chainStart();
  }

  /**
   * Queues the songs after the current one inside the native player (see BlutheistAudio.runwaySet). Resolves false
   * when the native player refused (the page's idea of the current song is not what plays there).
   */
  async runwaySet(current: string, gain: number, items: RunwayItem[]): Promise<{ ok: boolean; why?: string }> {
    for (const it of items) this._rwUrls.set(it.id, it.url);
    if (this._rwUrls.size > 40) {
      const keep = new Set(items.map((i) => i.id));
      for (const k of [...this._rwUrls.keys()]) if (!keep.has(k)) this._rwUrls.delete(k);
    }
    try {
      return await Plugin.runwaySet({ id: this.id, current, gain, items });
    } catch (e) {
      return { ok: false, why: String((e as { message?: string })?.message ?? e) };
    }
  }

  runwayClear(): void {
    void Plugin.runwayClear({ id: this.id }).catch(() => undefined);
  }

  /** Next with a queued song: the native player jumps to it. Resolves its track id, or null when none is queued. */
  async runwaySkip(): Promise<string | null> {
    try {
      const r = await Plugin.runwaySkip({ id: this.id });
      if (!r.ok || !r.mid) return null;
      this.adopt(r.mid, false);
      return r.mid;
    } catch {
      return null;
    }
  }

  /** The deck now plays the runway song `mid`: its element-like state starts over from the top of that song. */
  private adopt(mid: string, started: boolean): void {
    this._src = this._rwUrls.get(mid) ?? this._src;
    this.ended = false;
    if (started) {
      this.paused = false;
      this._native = true;
    }
    this._pos = 0;
    this._posAt = performance.now();
    this._dur = NaN;
    this._cmdAt = performance.now();
  }

  /** Forgets a prepared (or already started) follow-on song and stops it. */
  dropChain(): void {
    const started = this.chained;
    this._src = "";
    this.resetState();
    void Plugin.chainCancel({ id: this.id, gen: this._gen, started }).catch(() => undefined);
  }

  private resetState(): void {
    this.chained = false;
    this._gen++;
    this.paused = true;
    this.ended = false;
    this.readyState = 0;
    this._pos = 0;
    this._posAt = 0;
    this._dur = NaN;
    this._buf = 0;
    this._native = false;
    this.error = null;
  }

  /** Volume changes can come every 25 ms during a crossfade: send at most ~20 a second, and always the last one. */
  private flushVolume(force: boolean): void {
    const send = (): void => {
      this._volTimer = 0;
      if (Math.abs(this._vol - this._sentVol) < 0.003 && !force) return;
      this._sentVol = this._vol;
      this._volAt = performance.now();
      void Plugin.setVolume({ id: this.id, v: this._vol }).catch(() => undefined);
    };
    const wait = this._volAt + 50 - performance.now();
    if (force || wait <= 0) {
      if (this._volTimer) window.clearTimeout(this._volTimer);
      send();
    } else if (!this._volTimer) {
      this._volTimer = window.setTimeout(send, wait);
    }
  }

  private fail(e: unknown): void {
    this.error = { code: 4, message: String((e as { message?: string })?.message ?? e) };
    this.dispatchEvent(new Event("error"));
  }

  /** What the native player reports. Events of a source that has since been replaced are dropped (gen). */
  onNative(e: NativeEvent): void {
    if (e.gen !== this._gen) return;
    if (e.dur > 0) this._dur = e.dur / 1000;
    if (e.pos >= 0) {
      this._pos = e.pos / 1000;
      this._posAt = performance.now();
    }
    if (e.buf >= 0) this._buf = e.buf / 1000;
    switch (e.type) {
      case "loadedmetadata":
        this.readyState = Math.max(this.readyState, 1);
        this.dispatchEvent(new Event("loadedmetadata"));
        this.dispatchEvent(new Event("durationchange"));
        break;
      case "canplay":
        this.readyState = 4;
        this.dispatchEvent(new Event("canplay"));
        break;
      case "waiting":
        this.readyState = 2;
        this.dispatchEvent(new Event("waiting"));
        break;
      case "playing":
        this._native = true;
        this.readyState = 4;
        if (!this.paused) this.dispatchEvent(new Event("playing"));
        else if (performance.now() - this._cmdAt > 800) {
          // the native side resumed by itself (a notification button): the page learns of it
          this.paused = false;
          this.dispatchEvent(new Event("playing"));
        }
        break;
      case "advanced":
        // the native player started the next queued song by itself (screen off, page asleep)
        if (e.mid) {
          this.adopt(e.mid, true);
          if (e.dur > 0) this._dur = e.dur / 1000;
          this.readyState = 4;
          this.onAdvance?.(e.mid);
        }
        break;
      case "runwaylost":
        this.onRunwayLost?.();
        break;
      case "chained":
        // started by the native player when the other deck ended: this deck is playing now
        this.chained = true;
        this.paused = false;
        this.ended = false;
        this._native = true;
        this.readyState = 4;
        this._cmdAt = performance.now();
        break;
      case "pause":
        this._native = false;
        if (!this.paused) {
          this.paused = true; // stopped by the system / notification, not by the page
          this.dispatchEvent(new Event("pause"));
        }
        break;
      case "seeked":
        this.dispatchEvent(new Event("seeked"));
        break;
      case "ended":
        this._native = false;
        this.ended = true;
        this.paused = true;
        this.dispatchEvent(new Event("ended"));
        break;
      case "tick":
        this.dispatchEvent(new Event("timeupdate"));
        this.dispatchEvent(new Event("progress"));
        break;
      case "error":
        this._native = false;
        this.error = { code: e.code ?? 4, message: e.message ?? "playback error" };
        this.dispatchEvent(new Event("error"));
        break;
    }
  }
}

/** False once this phone has refused the native equalizer: the page's own audio graph carries it instead. */
export function nativeEqUsable(): boolean {
  try {
    return localStorage.getItem(EQ_FLAG) !== "no";
  } catch {
    return true;
  }
}

/** Applies the equalizer natively. Resolves false (and remembers it) when this phone cannot. */
export async function nativeEqSet(enabled: boolean, gains: number[], freqs: number[]): Promise<boolean> {
  try {
    await Plugin.eqSet({ enabled, gains, freqs });
    return true;
  } catch {
    // Turning it off needs nothing; only a refused "on" proves the phone has no equalizer effect.
    if (enabled) {
      try {
        localStorage.setItem(EQ_FLAG, "no");
      } catch {
        /* ignore */
      }
    }
    return !enabled;
  }
}

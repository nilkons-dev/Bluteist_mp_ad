/**
 * The desktop player's live spectrum — 30 log-spaced bands from 40 Hz to 16 kHz, rounded white bars — on the phone's player screen. It reads the same analyser (lib/audio.getSpectrumAnalyser) and runs its
 * animation loop only while a song plays, the page is visible and the screen is showing it.
 */
import { useEffect, useRef } from "react";
import { getSpectrumAnalyser } from "../lib/audio";
import { usePlayer } from "../stores/player";
import { effectiveTier } from "./env";
import { liveLevels, startLiveSpectrum, stopLiveSpectrum } from "./liveSpectrum";

const BARS = 30;
const BASE = 0.045;

/** The bars wear the theme's ink: white on dark, near-black on light (read once per theme, not per frame). */
let inkTheme = "";
let inkRgb = "#fff";
function barColor(): string {
  const t = document.documentElement.dataset.theme === "light" ? "light" : "dark";
  if (t !== inkTheme) {
    inkTheme = t;
    inkRgb = t === "light" ? "rgb(17,17,19)" : "#fff";
  }
  return inkRgb;
}

export function MobileSpectrum({ className = "" }: { className?: string }) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const playing = usePlayer((s) => s.playing);
  const playingRef = useRef(playing);
  playingRef.current = playing;
  const kick = useRef<() => void>(() => undefined);

  useEffect(() => {
    const cv = canvasRef.current;
    const ctx = cv?.getContext("2d") ?? null;
    if (!cv || !ctx) return;
    let dead = false;
    let raf = 0;
    let last = 0;
    let ref = 0.5;
    let analyser: AnalyserNode | null = null;
    let data = new Float32Array(0);
    const v = new Array<number>(BARS).fill(BASE);

    // The canvas size is measured when it changes, never inside the frame: a layout read there forces the browser to
    // lay the page out in the middle of every frame, which is what made a touch on the player stutter.
    let cssW = 0;
    let cssH = 0;
    const size = (): void => {
      const r = cv.getBoundingClientRect();
      cssW = r.width;
      cssH = r.height;
      const d = Math.min(2, window.devicePixelRatio || 1);
      cv.width = Math.max(1, Math.round(r.width * d));
      cv.height = Math.max(1, Math.round(r.height * d));
      ctx.setTransform(d, 0, 0, d, 0, 0);
    };
    size();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(() => { size(); kick.current(); }) : null;
    ro?.observe(cv);

    // Heard level of each band: dB from a 4096-point analysis, tilted 3 dB an octave (music falls away ~4.5 dB an
    // octave), scaled to what this song actually reaches so a quiet one still fills the frame.
    // Without the analyser (the phone plays straight to the speakers unless the equalizer / 8D is on, so the audio
    // path stays clean) the meter moves on its own: a bass-weighted pulse with slow drifting bands. It costs next
    // to nothing and never touches the audio.
    const synth = (t: number): number[] => {
      const beat = Math.pow(Math.max(0, Math.sin(t * 11.9)), 3);
      const out: number[] = [];
      for (let i = 0; i < BARS; i++) {
        const k = i / (BARS - 1);
        const body = 0.62 - 0.34 * k;
        const drift = 0.5 + 0.5 * Math.sin(t * (1.3 + 0.41 * i) + i * 1.7);
        const flutter = 0.5 + 0.5 * Math.sin(t * (3.1 + 0.23 * i) + i * 0.9);
        const hit = beat * (1 - k) * 0.35;
        out.push(Math.min(1, Math.max(0.06, body * (0.45 + 0.4 * drift + 0.15 * flutter) + hit)));
      }
      return out;
    };
    const levels = (): number[] | null => {
      if (!analyser) analyser = getSpectrumAnalyser();
      if (!analyser) {
        // Real output levels from the phone itself; the page's own animation only when there are none.
        const live = liveLevels();
        if (live) {
          ref = Math.max(0.35, Math.max(...live), ref * 0.995);
          // a gentle expansion: the loud bands stand out from the quiet ones instead of all riding together
          return live.map((x) => Math.pow(Math.min(1, x / ref), 1.35) * 0.98);
        }
        return synth(performance.now() / 1000);
      }
      if (data.length !== analyser.frequencyBinCount) data = new Float32Array(analyser.frequencyBinCount);
      analyser.getFloatFrequencyData(data);
      const nyq = analyser.context.sampleRate / 2;
      const per = nyq / data.length;
      const f0 = 40;
      const f1 = Math.min(16000, nyq * 0.95);
      const out: number[] = [];
      for (let i = 0; i < BARS; i++) {
        const lo = f0 * Math.pow(f1 / f0, i / BARS);
        const hi = f0 * Math.pow(f1 / f0, (i + 1) / BARS);
        const a = Math.max(0, Math.floor(lo / per));
        const b = Math.max(a, Math.min(data.length - 1, Math.ceil(hi / per) - 1));
        let sum = 0;
        let mx = -140;
        for (let k = a; k <= b; k++) {
          const d = Math.max(-140, data[k]);
          sum += d;
          if (d > mx) mx = d;
        }
        const db = (sum / (b - a + 1)) * 0.4 + mx * 0.6 + 3 * Math.log2(Math.sqrt(lo * hi) / 100);
        out.push(Math.pow(Math.max(0, Math.min(1, (db + 78) / 56)), 1.5));
      }
      ref = Math.max(0.55, Math.max(...out), ref * 0.995);
      return out.map((x) => Math.min(1, (x / ref) * 0.97));
    };

    const draw = (dt: number, live: number[] | null): boolean => {
      const W = cssW;
      const H = cssH;
      const gap = 3;
      const w = (W - gap * (BARS - 1)) / BARS;
      ctx.clearRect(0, 0, W, H);
      ctx.fillStyle = barColor();
      ctx.beginPath(); // every bar goes into one path: one fill per frame, not one per bar
      let moving = false;
      for (let i = 0; i < BARS; i++) {
        const tg = playingRef.current && live ? Math.max(BASE, live[i]) : BASE;
        const before = v[i];
        // Frame-rate independent: a bar jumps up within ~40 ms (a drum hit lands on the beat) and falls back over
        // ~150 ms, whether the phone draws 30 or 60 frames a second.
        v[i] += (tg - v[i]) * (1 - Math.exp(-dt / (tg > v[i] ? 0.04 : 0.15)));
        if (Math.abs(v[i] - before) > 0.0005 || Math.abs(v[i] - tg) > 0.003) moving = true;
        const h = Math.max(3, v[i] * (H - 6));
        const x = i * (w + gap);
        const c = Math.min(4, h);
        ctx.moveTo(x, H);
        ctx.lineTo(x, H - h + c);
        ctx.quadraticCurveTo(x, H - h, x + w / 2, H - h);
        ctx.quadraticCurveTo(x + w, H - h, x + w, H - h + c);
        ctx.lineTo(x + w, H);
      }
      ctx.fill();
      return moving;
    };

    const minGap = effectiveTier() === "low" ? 32 : 0; // ~30 fps on weak phones
    let lastDraw = 0;
    const frame = (n: number): void => {
      raf = 0;
      if (dead) return;
      if (minGap && n - lastDraw < minGap) {
        raf = requestAnimationFrame(frame);
        return;
      }
      lastDraw = n;
      const dt = Math.min(0.05, last ? (n - last) / 1000 : 0.016);
      last = n;
      // A finger on the seek bar: hold the meter for those moments so the slider owns every frame.
      if (document.documentElement.classList.contains("m-seeking")) {
        raf = requestAnimationFrame(frame);
        return;
      }
      const p = playingRef.current && !document.hidden;
      const moving = draw(dt, p ? levels() : null);
      if (p || moving) raf = requestAnimationFrame(frame);
      else last = 0;
    };
    kick.current = () => {
      if (!raf && !dead) raf = requestAnimationFrame(frame);
    };
    const onVis = (): void => kick.current();
    document.addEventListener("visibilitychange", onVis);
    kick.current();
    return () => {
      dead = true;
      if (raf) cancelAnimationFrame(raf);
      document.removeEventListener("visibilitychange", onVis);
      ro?.disconnect();
      kick.current = () => undefined;
    };
  }, []);

  // The real-output reader runs only while a song plays and this meter is on screen: no CPU is spent otherwise.
  useEffect(() => {
    kick.current();
    if (!playing) return;
    const sync = (): void => {
      if (document.hidden) stopLiveSpectrum();
      else void startLiveSpectrum();
    };
    sync();
    document.addEventListener("visibilitychange", sync);
    return () => {
      document.removeEventListener("visibilitychange", sync);
      stopLiveSpectrum();
    };
  }, [playing]);

  return <canvas ref={canvasRef} className={`m-spectrum ${className}`} aria-hidden="true" />;
}

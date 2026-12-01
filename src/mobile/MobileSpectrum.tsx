/**
 * The desktop player's live spectrum — 30 log-spaced bands from 40 Hz to 16 kHz, rounded white bars with a falling
 * peak cap — on the phone's player screen. It reads the same analyser (lib/audio.getSpectrumAnalyser) and runs its
 * animation loop only while a song plays, the page is visible and the screen is showing it.
 */
import { useEffect, useRef } from "react";
import { getSpectrumAnalyser } from "../lib/audio";
import { usePlayer } from "../stores/player";

const BARS = 30;
const BASE = 0.045;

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
    const pk = new Array<number>(BARS).fill(BASE);

    const size = (): void => {
      const r = cv.getBoundingClientRect();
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
    const levels = (): number[] | null => {
      if (!analyser) analyser = getSpectrumAnalyser();
      if (!analyser) return null;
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
      const r = cv.getBoundingClientRect();
      const W = r.width;
      const H = r.height;
      const gap = 3;
      const w = (W - gap * (BARS - 1)) / BARS;
      ctx.clearRect(0, 0, W, H);
      let moving = false;
      for (let i = 0; i < BARS; i++) {
        const tg = playingRef.current && live ? Math.max(BASE, live[i]) : BASE;
        const before = v[i];
        v[i] += (tg - v[i]) * (tg > v[i] ? 0.5 : 0.13);
        pk[i] = Math.max(v[i], pk[i] - dt * 0.4);
        if (Math.abs(v[i] - before) > 0.0005 || Math.abs(v[i] - tg) > 0.003 || pk[i] - v[i] > 0.003) moving = true;
        const h = Math.max(3, v[i] * (H - 6));
        const x = i * (w + gap);
        const c = Math.min(4, h);
        ctx.fillStyle = "#fff";
        ctx.beginPath();
        ctx.moveTo(x, H);
        ctx.lineTo(x, H - h + c);
        ctx.quadraticCurveTo(x, H - h, x + w / 2, H - h);
        ctx.quadraticCurveTo(x + w, H - h, x + w, H - h + c);
        ctx.lineTo(x + w, H);
        ctx.fill();
        ctx.fillStyle = "rgba(255,255,255,.4)";
        ctx.fillRect(x, Math.max(0, H - pk[i] * (H - 6) - 5), w, 2);
      }
      return moving;
    };

    const frame = (n: number): void => {
      raf = 0;
      if (dead) return;
      const dt = Math.min(0.05, last ? (n - last) / 1000 : 0.016);
      last = n;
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

  useEffect(() => {
    kick.current();
  }, [playing]);

  return <canvas ref={canvasRef} className={`m-spectrum ${className}`} aria-hidden="true" />;
}

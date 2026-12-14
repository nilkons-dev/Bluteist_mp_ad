/**
 * The player bar's transport, in the brand's eye-music-controls layout: shuffle, previous, the eye-shaped play
 * button (its glyph is the pupil and follows the pointer), next, repeat, and the seek bar with a sparkle knob.
 * Wired to the player store; the look and the motion are the brand page's own.
 *
 * As in the rest of the app, dragging the seek bar is only visual: the song is sought once, on release.
 */
import { useEffect, useId, useRef, useState, type MouseEvent as ReactMouseEvent, type PointerEvent as ReactPointerEvent } from "react";
import { usePlayer, shownTrack } from "../stores/player";
import { useLibrary } from "../stores/library";
import { fmtTime } from "../lib/format";
import { EYE_ALMOND, EYE_BODY, EYE_VIEWBOX } from "./eyeBrand";
import "./eyeTransport.css";

type Anim = (el: Element, kf: Keyframe[], o?: KeyframeAnimationOptions) => Animation | undefined;
const A: Anim = (el, kf, o) => el.animate?.(kf, { duration: 500, easing: "cubic-bezier(.3,.8,.3,1)", ...o });

/** Skip buttons: stretch-out, wrap-around re-entry, ghost trails, speed streaks, bar squash, 3D tilt. */
function skipFx(btn: HTMLElement, s: 1 | -1): void {
  const q = (c: string) => btn.querySelector(c);
  const tri = q(".et-tri"), bar = q(".et-bar-i");
  // Weak phones get just the arrow's stretch: the ghost trails and 3D tilt compete with the next song loading.
  if (document.documentElement.classList.contains("perf-lite")) {
    if (tri) A(tri, [{ transform: "translateX(0)", opacity: 1 }, { transform: `translateX(${10 * s}px)`, opacity: 0.2, offset: 0.4 }, { transform: "translateX(0)", opacity: 1 }], { duration: 360 });
    return;
  }
  if (tri) A(tri, [{ transform: "translateX(0) scaleX(1)", opacity: 1 }, { transform: `translateX(${16 * s}px) scaleX(1.7)`, opacity: 0, offset: 0.38 }, { transform: `translateX(${-16 * s}px) scaleX(1.2)`, opacity: 0, offset: 0.39 }, { transform: "translateX(0) scaleX(1)", opacity: 1 }], { duration: 640 });
  if (bar) A(bar, [{ transform: "scaleY(1)" }, { transform: "scaleY(.5)", offset: 0.22 }, { transform: "scaleY(1.2)", offset: 0.55 }, { transform: "scaleY(.95)", offset: 0.8 }, { transform: "scaleY(1)" }], { duration: 640 });
  [q(".et-gh1"), q(".et-gh2")].forEach((g, i) => g && A(g, [{ transform: "translateX(0)", opacity: 0.55 }, { transform: `translateX(${(20 + i * 13) * s}px) scaleX(1.3)`, opacity: 0 }], { duration: 440, delay: i * 70 }));
  btn.querySelectorAll<SVGElement>(".et-sk").forEach((l, i) => {
    l.style.transformOrigin = s > 0 ? "100% 50%" : "0% 50%";
    A(l, [{ transform: "scaleX(0)", opacity: 0.9 }, { transform: "scaleX(1)", opacity: 0.7, offset: 0.4 }, { transform: "scaleX(0)", opacity: 0 }], { duration: 500, delay: 60 + i * 50 });
  });
  if (btn.firstElementChild) A(btn.firstElementChild, [{ transform: "rotateY(0) scale(1)" }, { transform: `rotateY(${26 * s}deg) scale(1.1)`, offset: 0.3 }, { transform: "rotateY(0) scale(1)" }], { duration: 560 });
}

/** Shuffle / repeat: strokes redraw in sequence, stars spin and pop, the icon flips or turns. */
function loopFx(btn: HTMLElement, mode: "flip" | "turn"): void {
  btn.querySelectorAll(".et-cv").forEach((p, i) => A(p, [{ strokeDashoffset: 1 }, { strokeDashoffset: 0 }], { duration: 520, delay: i * 140, easing: "ease-in-out" }));
  btn.querySelectorAll(".et-st").forEach((s, i) => A(s, [{ transform: "rotate(0) scale(1)" }, { transform: "rotate(180deg) scale(1.9)", offset: 0.5 }, { transform: "rotate(360deg) scale(1)" }], { duration: 640, delay: i * 140 + 100 }));
  const svg = btn.firstElementChild;
  if (!svg) return;
  if (mode === "flip") A(svg, [{ transform: "rotateY(0)" }, { transform: "rotateY(180deg)", offset: 0.5 }, { transform: "rotateY(360deg)" }], { duration: 660, easing: "ease-in-out" });
  else A(svg, [{ transform: "rotate(0) scale(1)" }, { transform: "rotate(180deg) scale(.82)", offset: 0.5 }, { transform: "rotate(360deg) scale(1)" }], { duration: 700, easing: "ease-in-out" });
}

const STAR = "M0-5.5C0-2.25 2.25 0 5.5 0C2.25 0 0 2.25 0 5.5C0 2.25-2.25 0-5.5 0C-2.25 0 0-2.25 0-5.5Z";
const TRI_L = "M38 10Q32 24 38 38Q27 32 17 24Q27 16 38 10Z";
const TRI_R = "M10 10Q16 24 10 38Q21 32 31 24Q21 16 10 10Z";

export function EyeTransport() {
  const uid = useId().replace(/[^a-zA-Z0-9]/g, "");
  const track = usePlayer(shownTrack);
  const playing = usePlayer((s) => s.playing);
  const buffering = usePlayer((s) => s.buffering);
  const shuffle = usePlayer((s) => s.shuffle);
  const repeat = usePlayer((s) => s.repeat);
  const duration = usePlayer((s) => s.duration);
  const toggle = usePlayer((s) => s.toggle);
  const next = usePlayer((s) => s.next);
  const prev = usePlayer((s) => s.prev);
  const toggleShuffle = usePlayer((s) => s.toggleShuffle);
  const cycleRepeat = usePlayer((s) => s.cycleRepeat);
  const seek = usePlayer((s) => s.seek);

  const playRef = useRef<HTMLButtonElement>(null);
  const eyeGRef = useRef<SVGGElement>(null);
  const glyphRef = useRef<SVGGElement>(null);
  const tcRef = useRef<HTMLSpanElement>(null);
  const tdRef = useRef<HTMLSpanElement>(null);
  const barRef = useRef<HTMLDivElement>(null);

  // The glyph acts like the logo's pupil and follows the pointer; the loop runs only while it travels.
  useEffect(() => {
    let gx = 0, gy = 0, tx = 0, ty = 0, raf = 0, dead = false;
    const frame = () => {
      raf = 0;
      if (dead) return;
      gx += (tx - gx) * 0.15;
      gy += (ty - gy) * 0.15;
      glyphRef.current?.setAttribute("transform", `translate(${gx} ${gy})`);
      if (Math.abs(tx - gx) > 0.02 || Math.abs(ty - gy) > 0.02) raf = requestAnimationFrame(frame);
    };
    const onMove = (e: PointerEvent) => {
      if (e.pointerType !== "mouse") return; // a finger has no pointer to follow, and a swipe must not cost frames
      const b = playRef.current;
      if (!b) return;
      const r = b.getBoundingClientRect();
      const vx = e.clientX - (r.left + r.width / 2), vy = e.clientY - (r.top + r.height / 2);
      const d = Math.hypot(vx, vy) || 1, k = Math.min(1, d / 350);
      tx = (vx / d) * k * 55;
      ty = (vy / d) * k * 10;
      if (!raf) raf = requestAnimationFrame(frame);
    };
    window.addEventListener("pointermove", onMove, { passive: true });
    return () => {
      dead = true;
      window.removeEventListener("pointermove", onMove);
      if (raf) cancelAnimationFrame(raf);
    };
  }, []);

  // A new song: the times tick over.
  const firstTrack = useRef(true);
  useEffect(() => {
    if (firstTrack.current) {
      firstTrack.current = false;
      return;
    }
    for (const el of [tdRef.current, tcRef.current]) {
      if (!el) continue;
      el.classList.remove("et-tick");
      void el.offsetWidth;
      el.classList.add("et-tick");
      el.addEventListener("animationend", () => el.classList.remove("et-tick"), { once: true });
    }
  }, [track?.id]);

  // Seek bar. Dragging is visual and never goes through React: the fill, knob and elapsed time are written
  // straight to the DOM (transform only, one write per frame); the song is sought once, on release.
  const dragRef = useRef<number | null>(null);
  const barW = useRef(0);
  const barLeft = useRef(0);
  const fillRef = useRef<HTMLDivElement>(null);
  const knobRef = useRef<HTMLDivElement>(null);
  const bufRef = useRef<HTMLDivElement>(null);
  const dragRaf = useRef(0);
  const known = duration > 0;
  const lastShown = useRef(-1);
  const paint = (r: number, t: number): void => {
    const w = barW.current || (barW.current = barRef.current?.clientWidth ?? 0);
    if (fillRef.current) fillRef.current.style.transform = `scaleX(${r})`;
    if (knobRef.current) knobRef.current.style.transform = `translate3d(${r * w}px,0,0)${dragRef.current !== null ? " scale(1.5)" : ""}`;
    // the clock text changes once a second: rewrite it only then
    const sec = Math.floor(t);
    if (tcRef.current && sec !== lastShown.current) {
      lastShown.current = sec;
      tcRef.current.textContent = fmtTime(t);
    }
  };
  // Playback ticks repaint the bar straight from the store: React never re-renders the transport for a tick, and the
  // bar is left alone while a finger holds it.
  useEffect(() => {
    const draw = (): void => {
      if (dragRef.current !== null) return;
      const s = usePlayer.getState();
      const d = s.duration;
      const t = d > 0 ? Math.min(s.position, d) : s.position;
      paint(d > 0 ? Math.min(1, Math.max(0, t / d)) : 0, t);
    };
    barW.current = barRef.current?.clientWidth ?? 0;
    const ro = typeof ResizeObserver !== "undefined" && barRef.current ? new ResizeObserver(() => { barW.current = barRef.current?.clientWidth ?? 0; draw(); }) : null;
    if (ro && barRef.current) ro.observe(barRef.current);
    draw();
    // The part of the song already downloaded, shown as a lighter stretch ahead of the played part (as in YouTube
    // Music): one transform write when the buffer grows, never a React render.
    const drawBuffered = (): void => {
      const s = usePlayer.getState();
      // Only a song that is really being loaded shows it: a song on the phone (local, or downloaded) is already whole.
      const t = shownTrack(s);
      const onPhone = !!t && (!!t.localPath || t.id.startsWith("local:") || useLibrary.getState().downloads[t.id]?.status === "done");
      const r = s.duration > 0 && !onPhone ? Math.min(1, Math.max(0, s.buffered, s.position / s.duration)) : 0;
      if (bufRef.current) bufRef.current.style.transform = `scaleX(${r})`;
    };
    drawBuffered();
    const off = usePlayer.subscribe((s, p) => {
      if (s.position !== p.position || s.duration !== p.duration) draw();
      if (s.buffered !== p.buffered || s.duration !== p.duration || s.queue !== p.queue || s.index !== p.index) drawBuffered();
    });
    const offLib = useLibrary.subscribe((s, p) => {
      if (s.downloads !== p.downloads) drawBuffered();
    });
    return () => {
      off();
      offLib();
      ro?.disconnect();
      document.documentElement.classList.remove("m-seeking");
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  const fromPointer = (e: ReactPointerEvent): number => {
    return Math.max(0, Math.min(1, (e.clientX - barLeft.current) / Math.max(1, barW.current)));
  };
  const dragTo = (e: ReactPointerEvent): void => {
    const rr = fromPointer(e);
    dragRef.current = rr * duration;
    if (!dragRaf.current) {
      dragRaf.current = requestAnimationFrame(() => {
        dragRaf.current = 0;
        if (dragRef.current !== null) paint(dragRef.current / duration, dragRef.current);
      });
    }
  };
  const endDrag = (commitSeek: boolean): void => {
    const v = dragRef.current;
    dragRef.current = null;
    if (dragRaf.current) {
      cancelAnimationFrame(dragRaf.current);
      dragRaf.current = 0;
    }
    barRef.current?.classList.remove("drag");
    document.documentElement.classList.remove("m-seeking");
    if (commitSeek && v !== null) {
      const to = Math.min(v, duration);
      seek(to);
      paint(duration > 0 ? to / duration : 0, to); // stay where the finger let go until the song reports the new spot
    } else {
      const s = usePlayer.getState();
      paint(s.duration > 0 ? Math.min(1, s.position / s.duration) : 0, s.position);
    }
  };

  const onPlay = () => {
    toggle(); // the sound first; the blink is only decoration
    const g = eyeGRef.current;
    if (g) {
      g.classList.remove("blink");
      void g.getBoundingClientRect();
      g.classList.add("blink");
      g.addEventListener("animationend", () => g.classList.remove("blink"), { once: true });
    }
  };
  const skip = (e: ReactMouseEvent<HTMLButtonElement>, s: 1 | -1) => {
    skipFx(e.currentTarget, s);
    if (s < 0) prev();
    else next(true);
  };

  return (
    <div className="et" role="group" aria-label="Playback controls">
      <div className="et-row">
        <button
          className={`et-btn${shuffle ? " on" : ""}`}
          aria-label={shuffle ? "Disable Shuffle" : "Enable Shuffle"}
          aria-pressed={shuffle}
          title={shuffle ? "Disable Shuffle" : "Enable Shuffle"}
          onClick={(e) => {
            loopFx(e.currentTarget, "flip");
            toggleShuffle();
          }}
        >
          <svg className="et-ico" viewBox="0 0 48 48" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round">
            <path className="et-cv" pathLength={1} strokeDasharray={1} d="M6 14C20 14 26 34 34 34" />
            <path className="et-cv" pathLength={1} strokeDasharray={1} d="M6 34C20 34 26 14 34 14" />
            <g fill="currentColor" stroke="none">
              <g transform="translate(40 14)"><path className="et-st et-tb" d={STAR} /></g>
              <g transform="translate(40 34)"><path className="et-st et-tb" d={STAR} /></g>
            </g>
          </svg>
        </button>

        <button className="et-btn" aria-label="Previous" title="Previous" onClick={(e) => skip(e, -1)}>
          <svg className="et-ico" viewBox="0 0 48 48" fill="currentColor">
            <path className="et-gh et-gh1 et-tb" d={TRI_L} />
            <path className="et-gh et-gh2 et-tb" d={TRI_L} />
            <path className="et-tri et-tb" d={TRI_L} />
            <path className="et-bar-i et-tb" d="M12 9C16 18 16 30 12 39C8 30 8 18 12 9Z" />
            <g stroke="currentColor" strokeWidth="1.6" strokeLinecap="round">
              <line className="et-sk et-tb" x1="47" y1="16" x2="39" y2="16" />
              <line className="et-sk et-tb" x1="47" y1="32" x2="39" y2="32" />
            </g>
          </svg>
        </button>

        <button
          ref={playRef}
          className={`et-btn et-play${playing ? " playing" : ""}${buffering ? " loading" : ""}`}
          aria-label={playing ? "Pause" : "Play"}
          title={playing ? "Pause" : "Play"}
          onClick={onPlay}
        >
          <svg viewBox={EYE_VIEWBOX}>
            <defs>
              <clipPath id={`${uid}a`}><path d={EYE_ALMOND} /></clipPath>
            </defs>
            <path fill="currentColor" d={EYE_BODY} />
            <g ref={eyeGRef} className="et-eyeg">
              <path style={{ fill: "rgb(var(--on-primary))" }} d={EYE_ALMOND} />
              <g clipPath={`url(#${uid}a)`}>
                <g ref={glyphRef} className="et-glyph" fill="currentColor">
                  <path className="et-g et-gplay" d="M575 488Q608 600 575 712Q697 668 788 600Q697 532 575 488Z" />
                  <g className="et-g et-gpause">
                    <path d="M588 488C612 555 612 645 588 712C564 645 564 555 588 488Z" />
                    <path d="M666 488C690 555 690 645 666 712C642 645 642 555 666 488Z" />
                  </g>
                </g>
              </g>
            </g>
          </svg>
        </button>

        <button className="et-btn" aria-label="Next" title="Next" onClick={(e) => skip(e, 1)}>
          <svg className="et-ico" viewBox="0 0 48 48" fill="currentColor">
            <path className="et-gh et-gh1 et-tb" d={TRI_R} />
            <path className="et-gh et-gh2 et-tb" d={TRI_R} />
            <path className="et-tri et-tb" d={TRI_R} />
            <path className="et-bar-i et-tb" d="M36 9C40 18 40 30 36 39C32 30 32 18 36 9Z" />
            <g stroke="currentColor" strokeWidth="1.6" strokeLinecap="round">
              <line className="et-sk et-tb" x1="1" y1="16" x2="9" y2="16" />
              <line className="et-sk et-tb" x1="1" y1="32" x2="9" y2="32" />
            </g>
          </svg>
        </button>

        <button
          className={`et-btn${repeat !== "off" ? " on" : ""}`}
          aria-label={repeat === "off" ? "Enable repeat" : repeat === "all" ? "Enable repeat one" : "Disable repeat"}
          aria-pressed={repeat !== "off"}
          title={repeat === "off" ? "Enable repeat" : repeat === "all" ? "Enable repeat one" : "Disable repeat"}
          onClick={(e) => {
            loopFx(e.currentTarget, "turn");
            cycleRepeat();
          }}
        >
          <svg className="et-ico" viewBox="0 0 48 48" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round">
            <path className="et-cv" pathLength={1} strokeDasharray={1} d="M9 25V21Q9 12 18 12H32" />
            <path className="et-cv" pathLength={1} strokeDasharray={1} d="M39 23V27Q39 36 30 36H16" />
            <g fill="currentColor" stroke="none">
              <g transform="translate(39 12)"><path className="et-st et-tb" d={STAR} /></g>
              <g transform="translate(9 36)"><path className="et-st et-tb" d={STAR} /></g>
            </g>
          </svg>
          {repeat === "one" && <span className="et-one" aria-hidden>1</span>}
        </button>
      </div>

      <div className="et-prog">
        <span ref={tcRef}>{fmtTime(0)}</span>
        <div
          ref={barRef}
          className="et-bar"
          role="slider"
          aria-label="Seek"
          aria-valuemin={0}
          aria-valuemax={Math.round(duration)}
          aria-valuetext={`of ${fmtTime(duration)}`}
          onPointerDown={(e) => {
            if (!known) return;
            e.stopPropagation();
            e.currentTarget.setPointerCapture(e.pointerId);
            const r = e.currentTarget.getBoundingClientRect(); // measured once per touch, not per move
            barLeft.current = r.left;
            barW.current = r.width;
            e.currentTarget.classList.add("drag");
            document.documentElement.classList.add("m-seeking");
            dragTo(e);
          }}
          onPointerMove={(e) => {
            if (dragRef.current !== null) dragTo(e);
          }}
          onPointerUp={() => endDrag(true)}
          onPointerCancel={() => endDrag(false)}
        >
          <div className="et-rail">
            <div ref={bufRef} className="et-buf" />
            <div ref={fillRef} className="et-fill" />
          </div>
          <div ref={knobRef} className="et-knob">
            <svg viewBox="0 0 48 48"><path fill="currentColor" d="M24 2C24 15 33 24 46 24C33 24 24 33 24 46C24 33 15 24 2 24C15 24 24 15 24 2Z" /></svg>
          </div>
        </div>
        <span ref={tdRef}>{fmtTime(duration)}</span>
      </div>
    </div>
  );
}

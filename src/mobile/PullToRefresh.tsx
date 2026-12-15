/**
 * Pull down on any page that is already at its top and a round reload button slides in from above, turns with the
 * finger, spins once when let go past the threshold, and the page reloads (the open view is rebuilt from fresh data,
 * and Home's feed and Spotify are re-read). Everything moves through direct style writes: no React render per frame.
 */
import { useEffect, useRef } from "react";
import { RefreshCw } from "lucide-react";
import { useUI } from "../stores/ui";
import { useSpotify } from "../lib/spotify";

const TRIGGER = 64; // px of (damped) pull that counts
const MAX = 96;

export function PullToRefresh() {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    let startY = 0;
    let startX = 0;
    let scroller: HTMLElement | null = null;
    let pulling = false;
    let busy = false;
    let pull = 0;

    // One style write per frame, transform and opacity only (compositor properties): the button never janks.
    let raf = 0;
    let shown = 0;
    const draw = (): void => {
      raf = 0;
      el.style.transform = `translate3d(-50%, ${shown - 52}px, 0)`;
      el.style.opacity = String(Math.min(1, shown / 36));
      const icon = el.firstElementChild as HTMLElement | null;
      if (icon && !busy) icon.style.transform = `rotate(${shown * 4}deg)`;
    };
    const paint = (px: number): void => {
      shown = px;
      if (!raf) raf = requestAnimationFrame(draw);
    };
    const reset = (): void => {
      el.style.transition = "transform .24s cubic-bezier(.2,.9,.3,1), opacity .2s ease";
      paint(0);
      window.setTimeout(() => {
        el.style.transition = "none";
      }, 260);
    };

    const onStart = (e: TouchEvent): void => {
      if (busy || e.touches.length !== 1) return;
      const t = e.target as HTMLElement | null;
      scroller = (t?.closest("#view-scroll") as HTMLElement | null) ?? null;
      if (!scroller || scroller.scrollTop > 0) {
        scroller = null;
        return;
      }
      startY = e.touches[0].clientY;
      startX = e.touches[0].clientX;
      pulling = false;
      pull = 0;
    };
    const onMove = (e: TouchEvent): void => {
      if (!scroller || busy) return;
      const dy = e.touches[0].clientY - startY;
      const dx = e.touches[0].clientX - startX;
      if (!pulling) {
        if (Math.abs(dx) > Math.abs(dy) || dy < -4) {
          scroller = null; // a sideways swipe or a scroll the other way: not ours
          return;
        }
        if (dy < 8 || scroller.scrollTop > 0) return;
        pulling = true;
        el.style.transition = "none";
      }
      pull = Math.min(MAX, dy * 0.5);
      // No preventDefault: #view-scroll has overscroll-behavior-y: none (mobile.css), which hides the native glow, so this
      // listener can be passive. A non-passive document-level touchmove makes the compositor wait for the main thread
      // before every scroll step of every page.
      paint(pull);
    };
    const onEnd = (): void => {
      if (!pulling) {
        scroller = null;
        return;
      }
      pulling = false;
      scroller = null;
      if (pull < TRIGGER) {
        reset();
        return;
      }
      busy = true;
      const icon = el.firstElementChild as HTMLElement | null;
      el.style.transition = "transform .2s cubic-bezier(.2,.9,.3,1)";
      paint(TRIGGER - 8);
      // The turn is a CSS animation: it runs on the compositor, so it stays smooth while the page rebuilds.
      if (icon) {
        icon.style.transform = "";
        icon.classList.add("is-spinning");
      }
      const ui = useUI.getState();
      ui.bumpViewReload();
      ui.bumpHomeReload();
      void useSpotify.getState().refresh().catch(() => undefined);
      window.setTimeout(() => {
        icon?.classList.remove("is-spinning");
        busy = false;
        reset();
      }, 750);
    };

    document.addEventListener("touchstart", onStart, { passive: true });
    document.addEventListener("touchmove", onMove, { passive: true });
    document.addEventListener("touchend", onEnd, { passive: true });
    document.addEventListener("touchcancel", onEnd, { passive: true });
    return () => {
      document.removeEventListener("touchstart", onStart);
      document.removeEventListener("touchmove", onMove);
      document.removeEventListener("touchend", onEnd);
      document.removeEventListener("touchcancel", onEnd);
    };
  }, []);

  return (
    <div ref={ref} className="m-ptr" aria-hidden="true">
      <RefreshCw className="h-[20px] w-[20px]" />
    </div>
  );
}

import { isOffline } from "./offline";
import { refreshHomeAfterReconnect } from "./recs/feed";
import { useUI } from "../stores/ui";

/**
 * Notices the moment the phone gets its connection back and loads everything that could not load while it was gone:
 * Home, covers that failed, a search that errored, the songs lined up to play next. The browser's own "online" event
 * is trusted, and, because some phones are slow or miss it, while offline a tiny request is tried every few seconds.
 */
export const RECONNECTED_EVENT = "blutheist-reconnected";

let offline = false;
let probe = 0;
let announced = false;

async function reachable(): Promise<boolean> {
  try {
    const ctl = new AbortController();
    const t = window.setTimeout(() => ctl.abort(), 4000);
    await fetch(`https://www.gstatic.com/generate_204?t=${Date.now()}`, { mode: "no-cors", cache: "no-store", signal: ctl.signal });
    window.clearTimeout(t);
    return true;
  } catch {
    return false;
  }
}

function retryBrokenImages(): void {
  for (const img of Array.from(document.images)) {
    if (img.complete && img.naturalWidth === 0 && img.src) {
      const src = img.src;
      img.src = "";
      img.src = src;
    }
  }
}

function recovered(): void {
  if (!offline) return;
  offline = false;
  window.clearInterval(probe);
  probe = 0;
  // a moment for the network to settle, then everything at once
  window.setTimeout(() => {
    if (isOffline()) {
      offline = true;
      startProbe();
      return;
    }
    if (announced) useUI.getState().toast("Back online", "success");
    // The YouTube session failed while offline: build it again first, so the reloads below don't each wait for it.
    (window.bytune as unknown as { warmSession?: () => void } | undefined)?.warmSession?.();
    refreshHomeAfterReconnect();
    retryBrokenImages();
    window.dispatchEvent(new Event(RECONNECTED_EVENT));
  }, 250);
}

function startProbe(): void {
  if (probe) return;
  probe = window.setInterval(() => {
    if (document.hidden) return;
    void reachable().then((ok) => {
      if (ok) recovered();
    });
  }, 3000);
}

function wentOffline(): void {
  offline = true;
  announced = true;
  startProbe();
}

export function watchConnection(): () => void {
  if (isOffline()) wentOffline();
  const onOnline = (): void => recovered();
  window.addEventListener("offline", wentOffline);
  window.addEventListener("online", onOnline);
  const onVisible = (): void => {
    if (!document.hidden && offline) void reachable().then((ok) => ok && recovered());
  };
  document.addEventListener("visibilitychange", onVisible);
  return () => {
    window.removeEventListener("offline", wentOffline);
    window.removeEventListener("online", onOnline);
    document.removeEventListener("visibilitychange", onVisible);
    window.clearInterval(probe);
    probe = 0;
  };
}

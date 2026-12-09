/**
 * Local cover art on the phone.
 *
 * A song from this device carries its cover as `localart://<hash>.jpg`. Desktop has a protocol handler for that scheme;
 * Android has none, so the bridge points every <img> at the loopback server instead (androidBridge.installLocalArtMapping).
 * That patch only covers <img src>: a CSS `background-image: url(localart://…)` (the cover wall, a stack of sleeves)
 * would never load. `resolveLocalArt` gives those the same loopback address, and `useLocalArtReady` re-renders them
 * once the server's port is known (it arrives a moment after start-up).
 */
import { useSyncExternalStore } from "react";

const LOCALART = /^localart:\/\/([a-f0-9]{16}\.(?:jpg|png))$/i;

let base: string | null = null;
const listeners = new Set<() => void>();

/** Called by the Android bridge once the loopback server answers. */
export function setLocalArtBase(url: string | null): void {
  if (base === url) return;
  base = url;
  for (const l of listeners) l();
}

/** The address a CSS background (or any non-<img> use) can load; anything that is not local art passes through. */
export function resolveLocalArt(url: string): string {
  if (!base) return url;
  const m = LOCALART.exec(url.trim());
  return m ? `${base}/art/${m[1].toLowerCase()}` : url;
}

/** Re-renders the caller once local covers can be resolved; a constant `true` everywhere else. */
export function useLocalArtReady(): boolean {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => base !== null,
    () => true
  );
}

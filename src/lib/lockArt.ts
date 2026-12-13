/**
 * The cover address the phone's lock screen can download for a song, or "" when there is none to give (no cover, a
 * local cover before the loopback server is up, or an online cover with no connection). The native player hands it to
 * the lock-screen card itself when it moves to the next song with the page asleep.
 */
import { upgradeArtwork } from "./artwork";
import { resolveLocalArt } from "./localArt";

export function lockScreenArt(thumb: string | undefined): string {
  if (!thumb) return "";
  const src = resolveLocalArt(upgradeArtwork(thumb, 512));
  if (/^localart:/i.test(src)) return "";
  if (/^https?:/i.test(src) && typeof navigator !== "undefined" && !navigator.onLine) return "";
  return /^(?:https?:|data:)/i.test(src) ? src : "";
}

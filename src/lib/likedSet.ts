import type { Track } from "../types";

/**
 * Is this song in the liked list? The liked array is replaced (never mutated) whenever it changes, so the set of ids is
 * rebuilt only then, and every heart in every row is one set lookup instead of a scan of the whole list.
 */
let source: readonly Track[] | null = null;
let ids: Set<string> = new Set();

export function isLikedIn(liked: readonly Track[], id: string): boolean {
  if (liked !== source) {
    source = liked;
    ids = new Set(liked.map((t) => t.id));
  }
  return ids.has(id);
}

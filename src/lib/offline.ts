/**
 * "You're offline" for songs that need the internet. One small store: the popup bar (mobile/OfflineBar) listens to it and
 * the audio engine raises it when an online-only song is asked to play with no connection.
 */
import { create } from "zustand";

interface OfflineNotice {
  /** bumped on every notice, so the bar restarts its timer when it is raised again */
  nonce: number;
  /** the title of the song that could not start */
  title: string;
  raise(title: string): void;
}

export const useOfflineNotice = create<OfflineNotice>((set, get) => ({
  nonce: 0,
  title: "",
  raise: (title) => set({ nonce: get().nonce + 1, title }),
}));

/** True while the phone has no connection. */
export const isOffline = (): boolean => typeof navigator !== "undefined" && navigator.onLine === false;

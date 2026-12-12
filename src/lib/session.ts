/** Renderer-side session state — mirrors the main process's local profile. */
import { create } from "zustand";
import { hasBridge } from "./bridge";

export interface SessionInfo {
  mode: "guest" | "account" | null;
  userId: string | null;
  username: string | null;
  /** What people see (Rooms, the avatar). The username shows only in Settings. */
  displayName: string | null;
  /** Offered as the display name on the sign-up screens: a guest's own, or a new Google account's. */
  suggestedDisplayName?: string;
  freshInstall: boolean;
  /** Fresh Google sign-in still using the auto-generated username. */
  needsUsername?: boolean;
}

interface SessionState extends SessionInfo {
  loaded: boolean;
  refresh(): Promise<void>;
}

/*
 * The last known signed-in state, kept on the page. The real answer comes from the music engine (a separate Node
 * process the phone has to start), which can take several seconds on a cold start; without this the first screen
 * waited for it. With it the app draws at once as the person it last knew, and the engine's answer, a moment later,
 * only corrects it if something changed (a sign-out, a reset).
 */
const SNAP_KEY = "blutheist.sessionSnap";

function readSnap(): SessionInfo | null {
  try {
    const raw = localStorage.getItem(SNAP_KEY);
    if (!raw) return null;
    const o = JSON.parse(raw) as Partial<SessionInfo>;
    if ((o.mode !== "guest" && o.mode !== "account") || o.freshInstall || o.needsUsername) return null;
    return {
      mode: o.mode,
      userId: typeof o.userId === "string" ? o.userId : null,
      username: typeof o.username === "string" ? o.username : null,
      displayName: typeof o.displayName === "string" ? o.displayName : null,
      freshInstall: false,
    };
  } catch {
    return null;
  }
}

function writeSnap(info: SessionInfo | null): void {
  try {
    if (info && (info.mode === "guest" || info.mode === "account") && !info.freshInstall && !info.needsUsername) {
      localStorage.setItem(
        SNAP_KEY,
        JSON.stringify({ mode: info.mode, userId: info.userId, username: info.username, displayName: info.displayName, freshInstall: false })
      );
    } else {
      localStorage.removeItem(SNAP_KEY);
    }
  } catch {
    /* no storage: the engine's answer is simply waited for */
  }
}

const snap = readSnap();

export const useSession = create<SessionState>((set) => ({
  mode: snap?.mode ?? null,
  userId: snap?.userId ?? null,
  username: snap?.username ?? null,
  displayName: snap?.displayName ?? null,
  suggestedDisplayName: undefined,
  freshInstall: false,
  needsUsername: false,
  loaded: snap !== null,
  refresh: async () => {
    try {
      const info = (await window.bytune?.authGetSession()) as SessionInfo | undefined;
      writeSnap(info ?? null);
      set({
        mode: info?.mode ?? null,
        userId: info?.userId ?? null,
        username: info?.username ?? null,
        displayName: typeof info?.displayName === "string" ? info.displayName : null,
        suggestedDisplayName: typeof info?.suggestedDisplayName === "string" ? info.suggestedDisplayName : undefined,
        freshInstall: info?.freshInstall === true,
        needsUsername: info?.needsUsername === true,
        loaded: true,
      });
    } catch {
      set({ loaded: true }); // keeps whatever was last known
    }
  },
}));

/** The name shown for this person: their display name, else (an account without one yet) their username. */
export function shownName(s: Pick<SessionInfo, "mode" | "username" | "displayName">): string | null {
  return s.displayName?.trim() || (s.mode === "account" ? s.username?.trim() || null : null);
}

/** Subscribe once (App mount) so auth changes anywhere re-render the gate. */
export function watchSession(): () => void {
  if (!hasBridge()) return () => undefined;
  const off = window.bytune!.onAuthChanged(() => void useSession.getState().refresh());
  void useSession.getState().refresh();
  return off;
}

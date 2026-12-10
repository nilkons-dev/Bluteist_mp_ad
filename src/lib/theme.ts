/**
 * Light / dark. The user's choice ("system" by default) and the phone's own mode resolve to one of the two, which
 * lands as `data-theme` on <html> (index.css redefines the colour variables for "light"), as the browser's
 * color-scheme, and as the status / navigation bar icon colour. A one-line mirror in localStorage lets
 * public/theme-boot.js paint the right theme before the app's bundle has loaded, so there is no dark flash in light mode.
 */
import { useSyncExternalStore } from "react";
import { useSettings, type ThemeMode } from "../stores/settings";

export type Theme = "light" | "dark";
export const THEME_KEY = "blutheist.theme";

const query = (): MediaQueryList | null => {
  try {
    return typeof window !== "undefined" && window.matchMedia ? window.matchMedia("(prefers-color-scheme: light)") : null;
  } catch {
    return null;
  }
};

export function resolveTheme(mode: ThemeMode): Theme {
  if (mode === "light" || mode === "dark") return mode;
  return query()?.matches ? "light" : "dark";
}

let current: Theme = typeof document !== "undefined" && document.documentElement.dataset.theme === "light" ? "light" : "dark";
const listeners = new Set<() => void>();

type Bars = { setLight?(light: boolean): void };

function apply(mode: ThemeMode, save: boolean): void {
  const theme = resolveTheme(mode);
  const root = document.documentElement;
  root.dataset.theme = theme;
  root.style.colorScheme = theme;
  if (save) {
    try {
      localStorage.setItem(THEME_KEY, mode);
    } catch {
      /* private mode: the app still themes itself once it has loaded */
    }
  }
  document.querySelector('meta[name="theme-color"]')?.setAttribute("content", theme === "light" ? "#faf7f0" : "#000000");
  try {
    (window as unknown as { BlutheistBars?: Bars }).BlutheistBars?.setLight?.(theme === "light");
  } catch {
    /* no native bridge */
  }
  if (theme !== current) {
    current = theme;
    for (const l of listeners) l();
  }
}

let started = false;
/** Starts following the setting and the phone's mode. Safe to call more than once. */
export function startTheme(): void {
  if (started || typeof window === "undefined") return;
  started = true;
  // Until the saved settings load, the mirror written by the last run is the truth (the store still holds its default).
  let first: ThemeMode = useSettings.getState().themeMode;
  try {
    const m = localStorage.getItem(THEME_KEY);
    if (m === "light" || m === "dark" || m === "system") first = m;
  } catch {
    /* the store's value stands */
  }
  apply(first, false);
  useSettings.subscribe((s, prev) => {
    if (s.themeMode !== prev.themeMode) apply(s.themeMode, true);
  });
  const q = query();
  const onSystem = (): void => {
    if (useSettings.getState().themeMode === "system") apply("system", false);
  };
  if (q) {
    if (q.addEventListener) q.addEventListener("change", onSystem);
    else (q as MediaQueryList & { addListener(cb: () => void): void }).addListener(onSystem);
  }
}

/** The theme in force right now; re-renders when it changes. */
export function useTheme(): Theme {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => current,
    () => "dark"
  );
}

/**
 * Each bottom tab (Home, Local, Search, Library) remembers where you were inside it.
 *
 * Open an album from Home, go and look at Search or Local, tap Home: you are back inside that album (same place in
 * the list), not on the Home page. Every tab has a history of its own, so Back works inside a tab, and from a tab's
 * first page it returns to Home. Tapping the tab you are already on goes to its first page, the usual way.
 *
 * A tab's page is rebuilt from the stores when you come back; what was open and how far it was scrolled is what this
 * file keeps. Other ways of moving (the menu, a link) keep working: they simply move the highlight to the tab they land on.
 */
import { create } from "zustand";
import { useUI, type NavEntry, type View } from "../stores/ui";

export type Tab = "home" | "local" | "search" | "library";

const ROOT: Record<Tab, View> = {
  home: { name: "home" },
  local: { name: "local" },
  search: { name: "search" },
  library: { name: "library" },
};

interface Snapshot {
  view: View;
  past: NavEntry[];
  scroll: number;
}

const saved: Partial<Record<Tab, Snapshot>> = {};

/** The tab the person is in (drives the highlight in the bottom bar). */
export const useTab = create<{ tab: Tab }>(() => ({ tab: "home" }));

function tabOfRoot(name: string): Tab | null {
  return name === "home" || name === "local" || name === "search" || name === "library" ? name : null;
}

function scrollNow(): number {
  try {
    return document.getElementById("view-scroll")?.scrollTop ?? 0;
  } catch {
    return 0;
  }
}

/**
 * What a tab remembers: only an album or a playlist that is open in it. Settings, Encore, the account page and the like
 * are not "places" worth coming back to: tapping the tab afterwards opens the tab's own first page.
 */
const REMEMBERED = new Set(["album", "playlist", "ytplaylist", "folder", "spotify"]);
function remember(tab: Tab, view: View, past: NavEntry[]): void {
  if (REMEMBERED.has(view.name) && view.param !== undefined) saved[tab] = { view, past, scroll: scrollNow() };
  else delete saved[tab];
}

let switching = false;

/** The bottom bar's tap. */
export function switchTab(tab: Tab): void {
  const ui = useUI.getState();
  const current = useTab.getState().tab;
  if (ui.lyricsCenter) useUI.setState({ lyricsCenter: false });
  if (tab === current) {
    // A second tap: this tab's first page (nothing to do when already there).
    delete saved[tab];
    if (ui.view.name !== ROOT[tab].name || ui.view.param !== undefined) ui.navigate(ROOT[tab]);
    return;
  }
  remember(current, ui.view, ui.navPast);
  const back = saved[tab];
  switching = true;
  useTab.setState({ tab });
  useUI.setState({
    view: back ? back.view : ROOT[tab],
    navPast: back ? back.past : [],
    navFuture: [],
    pendingScroll: back ? back.scroll : 0,
    lyricsCenter: false,
    tintThumb: null,
  });
  switching = false;
}

/** The phone's Back at a tab's first page: Home (where the person left it) first, then the app minimises. */
export function backToHomeTab(): boolean {
  if (useTab.getState().tab === "home") return false;
  switchTab("home");
  return true;
}

let installed = false;
/** Follows moves that did not come through the bar (the menu opening Local music, Back, ...). */
export function installTabMemory(): void {
  if (installed) return;
  installed = true;
  // The phone's Back handler (mobile/preboot.ts, which loads before the app's own modules) reaches this through the window.
  (window as unknown as { __blutheistTabBack?: () => boolean }).__blutheistTabBack = backToHomeTab;
  useUI.subscribe((s, prev) => {
    if (switching || s.view === prev.view) return;
    const landed = tabOfRoot(s.view.name);
    const current = useTab.getState().tab;
    if (!landed || landed === current || s.view.param !== undefined) return;
    // Landed on another tab's first page by some other route: that tab is now the current one, and what it
    // remembered is out of date. The tab we left keeps the place it was left at.
    remember(current, prev.view, prev.navPast);
    delete saved[landed];
    useTab.setState({ tab: landed });
  });
}

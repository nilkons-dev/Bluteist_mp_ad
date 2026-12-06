/**
 * Bar colour for phones below Android 11, which keep the classic window (the page sits between the system bars, so a
 * bar needs its own colour to match the screen). On newer phones the bars are transparent and the page paints behind
 * them, so this does nothing there. Safe to call anywhere.
 */
import { useEffect } from "react";
import { isAndroid } from "./env";

type Bars = { setColor(hex: string): void };

export function setBarColor(hex: string): void {
  if (!isAndroid) return;
  try {
    (window as unknown as { BlutheistBars?: Bars }).BlutheistBars?.setColor(hex);
  } catch {
    /* no native bridge: the bars keep their colour */
  }
}

/** While `active`, the bars wear `hex`; they go back to black afterwards. */
export function useBarColor(hex: string, active = true): void {
  useEffect(() => {
    if (!active) return;
    setBarColor(hex);
    return () => setBarColor("#000000");
  }, [hex, active]);
}

/**
 * The popup bar for "this song needs the internet": slides down from the top bar's edge, says which song, offers the
 * phone's own music, and leaves by itself. Raised by the audio engine (lib/offline.ts).
 */
import { useEffect, useRef, useState } from "react";
import { HardDrive, WifiOff } from "lucide-react";
import { useOfflineNotice } from "../lib/offline";
import { switchTab } from "./tabMemory";

const SHOWN_MS = 4800;

export function OfflineBar() {
  const nonce = useOfflineNotice((s) => s.nonce);
  const title = useOfflineNotice((s) => s.title);
  const [open, setOpen] = useState(false);
  const timer = useRef(0);

  useEffect(() => {
    if (!nonce) return;
    setOpen(true);
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setOpen(false), SHOWN_MS);
    return () => window.clearTimeout(timer.current);
  }, [nonce]);

  // The connection coming back makes the notice stale.
  useEffect(() => {
    const on = (): void => setOpen(false);
    window.addEventListener("online", on);
    return () => window.removeEventListener("online", on);
  }, []);

  return (
    <div className={`m-offline${open ? " is-open" : ""}`} role="status" aria-live="polite" aria-hidden={!open}>
      <span className="m-offline-ico" aria-hidden="true">
        <WifiOff className="h-[18px] w-[18px]" />
      </span>
      <span className="m-offline-text">
        <span className="m-offline-title">You're offline</span>
        <span className="m-offline-sub">{title ? `"${title}" needs an internet connection` : "This song needs an internet connection"}</span>
      </span>
      <button
        className="m-offline-btn m-tap"
        tabIndex={open ? 0 : -1}
        onClick={() => {
          setOpen(false);
          switchTab("local");
        }}
      >
        <HardDrive className="h-[15px] w-[15px]" />
        <span>Local</span>
      </button>
    </div>
  );
}

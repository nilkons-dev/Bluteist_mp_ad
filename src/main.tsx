import "./mobile/preboot";
import "./lib/background";
import { endIntro } from "./intro";
import "./lib/platform";
import "./index.css";
import "./mobile/mobile.css";
import { isAndroid } from "./mobile/env";
import { warmDrum } from "./lib/coverDrum";

/**
 * Entry point: only what the launch animation needs. The app itself (React, every store, the audio engine, all the
 * pages: by far the heaviest thing to parse and start) is a separate chunk (boot.tsx) that is loaded the moment the
 * animation has played out, so the animation never shares the main thread with the app starting up and runs smoothly
 * even on a weak phone. Without an intro (miniplayer window, reduced motion) the app starts at once.
 */
endIntro();

// Nobody signed in yet (first run, a reinstall, or signed out): the sign-in wall's covers download while the intro plays.
try {
  if (isAndroid && !localStorage.getItem("blutheist.hasSession")) warmDrum();
} catch {
  /* no storage: the wall loads them itself */
}

let appStarted = false;
const startApp = (): void => {
  if (appStarted) return;
  appStarted = true;
  void import("./boot");
};

const show = window.bytuneIntro;
const introOn = isAndroid && document.documentElement.classList.contains("intro") && !!show && !show.reduced;
if (introOn) {
  (window as unknown as { __bluDeferApp?: boolean }).__bluDeferApp = true;
  const cap = new Promise<void>((r) => window.setTimeout(r, 12_000));
  // The animation's last beats are nearly still: the app starts loading there, not after the final frame.
  window.addEventListener("bytune-intro-late", startApp, { once: true });
  void Promise.race([show.done, cap]).then(startApp, startApp);
} else {
  startApp();
}

/*
 * Runs before the app loads: puts data-theme on <html> from the saved choice (or the phone's mode), so a light-mode
 * phone never shows a dark flash. src/lib/theme.ts keeps it current afterwards and writes the same localStorage key.
 */
(function () {
  "use strict";
  try {
    var mode = localStorage.getItem("blutheist.theme") || "system";
    var light = mode === "light" || (mode === "system" && window.matchMedia && matchMedia("(prefers-color-scheme: light)").matches);
    var root = document.documentElement;
    root.setAttribute("data-theme", light ? "light" : "dark");
    root.style.colorScheme = light ? "light" : "dark";
  } catch (e) {
    /* storage blocked: dark, the app's own default */
  }
})();

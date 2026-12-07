/**
 * Fixes the "Blutheist closed unexpectedly: CRASH_NATIVE (status 5)" crash at its root.
 *
 * Cause: capacitor-nodejs builds a NEW `CapacitorNodeJS` (with its own EngineStatus + NodeProcess) every time its
 * plugin is loaded, i.e. every time the Activity is created, and in `startMode: "auto"` that starts a Node.js
 * engine each time. nodejs-mobile can only start ONCE per process (V8's platform is process-global), so whenever
 * Android re-creates the Activity inside a still-living process (MIUI "SwipeUpClean", the system re-opening the
 * app, a WebView renderer restart, a configuration change ...) the second `node::Start` trips a V8 CHECK and the
 * whole app dies with SIGTRAP (= status 5).
 *
 * This patch (applied to node_modules/capacitor-nodejs/android before Gradle compiles it, idempotent, and it
 * fails loudly if the plugin source is not what it expects):
 *   1. makes the engine state + NodeProcess process-wide singletons, so a second plugin load never starts a second engine;
 *   2. routes everything the engine sends to whichever plugin instance (= Activity) is alive now;
 *   3. makes the "ready" hand-off thread safe;
 *   4. copies the Node project out of the APK only after an app update (it was re-copied on every launch, which
 *      slowed start-up a lot on low-end phones), using a completion marker so a half-finished copy is redone.
 */
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const MARK = "// BLUTHEIST-SINGLETON-PATCH";

function must(src, needle, label) {
  if (!src.includes(needle)) throw new Error(`[patch-nodejs-plugin] expected code not found (${label}); the plugin version changed - update this patch`);
}

export function patchNodePlugin(rootDir = root) {
  const file = join(rootDir, "node_modules", "capacitor-nodejs", "android", "src", "main", "java", "net", "hampoelz", "capacitor", "nodejs", "CapacitorNodeJS.java");
  if (!existsSync(file)) {
    console.warn("[patch-nodejs-plugin] capacitor-nodejs android sources not found; skipped");
    return false;
  }
  let s = readFileSync(file, "utf8");
  if (s.includes(MARK)) return true; // already patched

  // 1. singletons
  const fields = "    private final EngineStatus engineStatus = new EngineStatus();\n    private final NodeProcess nodeProcess = new NodeProcess(new ReceiveCallback());";
  must(s, fields, "fields");
  s = s.replace(
    fields,
    `    ${MARK}: one Node.js engine per process, whatever happens to the Activity.\n` +
      "    private static final EngineStatus engineStatus = new EngineStatus();\n" +
      "    private static NodeProcess nodeProcess;\n" +
      "    private static volatile CapacitorNodeJS active;"
  );

  must(s, "    private class EngineStatus {", "EngineStatus");
  s = s.replace("    private class EngineStatus {", "    private static class EngineStatus {");

  // 2. the newest plugin instance receives what the engine sends
  const ctor = "        this.eventNotifier = eventNotifier;\n";
  must(s, ctor, "constructor");
  s = s.replace(
    ctor,
    ctor +
      "        active = this;\n" +
      "        synchronized (CapacitorNodeJS.class) {\n" +
      "            if (nodeProcess == null) nodeProcess = new NodeProcess(new SharedReceiveCallback());\n" +
      "        }\n"
  );

  // 3. thread-safe ready hand-off (setReady runs on the engine thread, listeners are added from the UI thread)
  must(s, "        protected void setReady() {", "setReady");
  s = s.replace("        protected void setReady() {", "        protected synchronized void setReady() {");
  must(s, "        protected void resolveWhenReady(PluginCall call) {", "resolveWhenReady");
  s = s.replace("        protected void resolveWhenReady(PluginCall call) {", "        protected synchronized void resolveWhenReady(PluginCall call) {");
  must(s, "        protected boolean isReady() {", "isReady");
  s = s.replace("        protected boolean isReady() {", "        protected synchronized boolean isReady() {");
  must(s, "        protected void setStarted() {", "setStarted");
  s = s.replace("        protected void setStarted() {", "        protected synchronized void setStarted() {");
  must(s, "        protected boolean isStarted() {", "isStarted");
  s = s.replace("        protected boolean isStarted() {", "        protected synchronized boolean isStarted() {");
  // check-and-set must be one step, or two Activities racing could both pass the check
  must(s, "        if (engineStatus.isStarted()) {\n            callWrapper.reject(\"The Node.js engine has already been started.\");\n            return;\n        }\n        engineStatus.setStarted();", "start guard");
  s = s.replace(
    "        if (engineStatus.isStarted()) {\n            callWrapper.reject(\"The Node.js engine has already been started.\");\n            return;\n        }\n        engineStatus.setStarted();",
    "        synchronized (CapacitorNodeJS.class) {\n            if (engineStatus.isStarted()) {\n                callWrapper.reject(\"The Node.js engine has already been started.\");\n                return;\n            }\n            engineStatus.setStarted();\n        }"
  );

  // 4. shared receive callback, added before the class's closing brace
  const idx = s.lastIndexOf("}");
  s =
    s.slice(0, idx) +
    "\n    private static class SharedReceiveCallback implements NodeProcess.ReceiveCallback {\n" +
    "        @Override\n" +
    "        public void receive(String channelName, String message) {\n" +
    "            final CapacitorNodeJS current = active;\n" +
    "            if (current != null) current.receiveMessage(channelName, message);\n" +
    "        }\n" +
    "    }\n" +
    s.slice(idx);

  // 5. copy the Node project only after an install/update (marker file proves the last copy finished)
  const start = s.indexOf("    private boolean copyNodeProjectFromAPK(");
  const end = s.indexOf("    private boolean isAppUpdated()");
  if (start < 0 || end < 0 || end < start) throw new Error("[patch-nodejs-plugin] copyNodeProjectFromAPK not found");
  const body = `    private boolean copyNodeProjectFromAPK(String projectDir, String projectPath, String modulesPath) {
        final java.io.File marker = new java.io.File(projectPath + ".copied");
        final String stamp = String.valueOf(packageInfo.lastUpdateTime);
        try {
            if (marker.exists() && FileOperations.ExistsPath(projectPath) && FileOperations.ExistsPath(modulesPath)
                && stamp.equals(FileOperations.ReadFileFromPath(marker.getAbsolutePath()).trim())) {
                return true; // already unpacked for this exact install
            }
        } catch (Exception ignored) {
            // unreadable marker: unpack again
        }
        marker.delete();

        final String nodeAssetDir = FileOperations.CombinePath("public", projectDir);
        final String modulesAssetDir = FileOperations.CombinePath("builtin_modules");
        final AssetManager assetManager = context.getAssets();

        boolean success = true;
        if (FileOperations.ExistsPath(projectPath)) success = FileOperations.DeleteDir(projectPath);
        success &= FileOperations.CopyAssetDir(assetManager, nodeAssetDir, projectPath);

        if (FileOperations.ExistsPath(modulesPath)) success &= FileOperations.DeleteDir(modulesPath);
        success &= FileOperations.CopyAssetDir(assetManager, modulesAssetDir, modulesPath);

        if (success) {
            try (java.io.FileWriter w = new java.io.FileWriter(marker)) {
                w.write(stamp);
            } catch (Exception ignored) {
                // no marker: the next start unpacks again, which is only slower
            }
        }
        saveAppUpdateTime();
        return success;
    }

`;
  s = s.slice(0, start) + body + s.slice(end);

  // 6. the engine's thread feeds every song to the player, so it runs at audio priority: a busy page or other apps
  //    can no longer starve the loop that serves the audio bytes (a dropout the listener hears as a stutter)
  const thread = "        Thread engine = new Thread(() -> {\n";
  must(s, thread, "engine thread");
  s = s.replace(
    thread,
    thread +
      "            try {\n" +
      "                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);\n" +
      "            } catch (Throwable ignored) {\n" +
      "                // keep the default priority\n" +
      "            }\n"
  );

  writeFileSync(file, s);
  console.log("[patch-nodejs-plugin] capacitor-nodejs patched: single Node.js engine per process");
  return true;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) patchNodePlugin();

// Stand-in for Android-only packages in the desktop build (see vite.config.ts).
export const MediaSession: any = undefined;
// The Android Node.js plugin (src/mobile/nodeLink.ts). Desktop builds never call it; the real one is installed only by
// the Android workflow (scripts/android/install-nodejs-plugin.mjs).
export const NodeJS: any = undefined;
export {};

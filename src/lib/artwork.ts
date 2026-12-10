/**
 * Cover quality with a size budget — mirrors `electron/artwork.ts`.
 *
 * Cover URLs carry dynamic resize parameters, so the same photo ID serves any
 * square size. `upgradeArtwork` normalizes every URL to `target` square
 * (default 544 — 2-3× the largest card/circle size, plenty for retina) so
 * lists never pull megabyte-sized originals; surfaces that display big (full-
 * bleed heroes, the Now Playing cover) pass a larger target. Libraries,
 * histories and queues persisted earlier still hold small placeholder URLs
 * (`=w60-h60`, `=s60`, cropped `hqdefault.jpg?sqp=…`) — those heal on sight.
 */

/**
 * Scheme gate for artwork URLs. Thumb strings come from cloud rows and
 * backups (hostile data in a compromised-account / shared-backup scenario);
 * only web image, data, blob and the app's own localart schemes may reach an
 * <img src>. file:/UNC and other schemes collapse to "" — the UI's fallback
 * art takes over. Exported via upgradeArtwork's module for regression tests.
 */
export function artworkUrlOk(url: string): boolean {
  return /^(https?:\/\/|data:image\/|blob:|localart:)/i.test(url);
}

/**
 * Spotify's image CDN names the size inside the file id: the first 16 characters of the id say which rendition it is
 * (album art 64 / 300 / 640 px, artist photos 160 / 320 / 640 px), and the same picture exists in all of them. A
 * playlist row in the library answers with the small one; this asks for the 640 px rendition of the same picture, so
 * a cover shown at 46–120 dp stays sharp on a 3× screen. Mosaic covers (`mosaic.scdn.co/<size>/…`) take the same swap.
 */
const SPOTIFY_RENDITIONS: Record<string, string> = {
  ab67616d00004851: "ab67616d0000b273",
  ab67616d00001e02: "ab67616d0000b273",
  ab6761610000f178: "ab6761610000e5eb",
  ab67616100005174: "ab6761610000e5eb",
};
/** Playlist pictures the listener uploaded: the larger rendition is not guaranteed for every one, so callers that use it also keep the original as a fallback. */
const SPOTIFY_PLAYLIST_RENDITIONS: Record<string, string> = {
  ab67706c0000da84: "ab67706c0000bebb",
  ab67706c00001e02: "ab67706c0000bebb",
  ab67706c00004851: "ab67706c0000bebb",
};

export function spotifyHiRes(url: string | null | undefined, includePlaylists = false): string {
  if (!url || typeof url !== "string") return "";
  const m = /^(https:\/\/(?:i\.scdn\.co|image-cdn-[a-z]{2}\.spotifycdn\.com)\/image\/)([0-9a-f]{16})([0-9a-f]+)(.*)$/i.exec(url);
  if (m) {
    const key = m[2].toLowerCase();
    const to = SPOTIFY_RENDITIONS[key] ?? (includePlaylists ? SPOTIFY_PLAYLIST_RENDITIONS[key] : undefined);
    return to ? `${m[1]}${to}${m[3]}${m[4]}` : url;
  }
  return url.replace(/^(https:\/\/mosaic\.scdn\.co\/)(?:60|120|300)(\/)/i, "$1640$2");
}

export function upgradeArtwork(url: string | null | undefined, target = 544): string {
  if (!url || typeof url !== "string") return "";
  let out = url.trim();
  if (!out || !artworkUrlOk(out)) return "";
  out = spotifyHiRes(out);

  // Sparse 150px/50px sizes → full 500px art (the largest such rendition).
  out = out.replace(/150x150|50x50/g, "500x500");

  out = out.replace(
    /^(https?:\/\/i\.ytimg\.com\/vi\/[^/?#]+\/)(default|mqdefault|hqdefault|sddefault|hq720)(?:\.jpg)?(?:\?.*)?$/i,
    (_m, pre: string, name: string) =>
      `${pre}${/^(default|mqdefault)$/i.test(name) ? "hqdefault" : name.toLowerCase()}.jpg`
  );

  out = out.replace(/=s\d+/g, `=s${target}`);

  out = out.replace(/=w\d+(-c)?-h\d+/g, `=w${target}$1-h${target}`);

  out = out.replace(/\/w\d+(-c)?-h\d+((?:-[a-z0-9]+)*)\//gi, `/w${target}$1-h${target}$2/`);

  out = out.replace(/\/default\.jpg(?:\?.*)?$/i, "/hqdefault.jpg");

  return out;
}

/**
 * Full-frame rendition for artist-photo headers (the About card).
 *
 * Google-hosted artist photos arrive square-cropped (`=w544-h544-p-l90-rj`),
 * which beheads the wide promotional shot behind it; `=w1200` with no height
 * or smart-crop options is the original upload scaled to width, so the header
 * can show the whole frame and crop with CSS like Spotify does. Anything not
 * Google-hosted just passes through `upgradeArtwork`.
 */
export function wideArtwork(url: string | null | undefined): string {
  const out = upgradeArtwork(url);
  return /^https?:\/\/[^/?#]*googleusercontent\.com\//.test(out) && out.includes("=")
    ? out.replace(/=.*$/, "=w1200")
    : out;
}

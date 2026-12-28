import * as Y from "./ytm_g.mjs";
import fs from "node:fs";
const run = (text, id, type) => ({ text, ...(id ? { navigationEndpoint: { browseEndpoint: { browseId: id, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: type } } } } } : {}) });
const th = (u, w = 226, h = 226) => ({ musicThumbnailRenderer: { thumbnail: { thumbnails: [{ url: u, width: w, height: h }] } } });
const col = (runs) => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs } } });
const row = (id, title, sub, thumb) => ({ musicResponsiveListItemRenderer: { playlistItemData: { videoId: id }, flexColumns: [col([{ text: title }]), col(sub)], ...(thumb ? { thumbnail: th(thumb) } : {}) } });
const ART = (n) => run(n, "UC" + n, "MUSIC_PAGE_TYPE_ARTIST");
const tok = (t) => ({ continuationItemRenderer: { continuationEndpoint: { continuationCommand: { token: t } } } });
const albumHdr = (hdr) => ({ musicResponsiveHeaderRenderer: hdr });
const hdrA = { title: { runs: [{ text: "Great Album" }] }, straplineTextOne: { runs: [ART("Band One")] }, subtitle: { runs: [{ text: "Album" }, { text: " • " }, { text: "2021" }] }, thumbnail: th("https://lh3.googleusercontent.com/x=w226-h226") , description: { musicDescriptionShelfRenderer: {} } };
const hdrNoStrap = { title: { runs: [{ text: "Solo EP" }] }, subtitle: { runs: [{ text: "EP • Some Name • 2019 • 5 songs • 20 minutes" }] }, thumbnail: th("https://lh3.googleusercontent.com/y=s226") };
const hdrPlay = { title: { runs: [{ text: "My Mix" }] }, subtitle: { runs: [{ text: "Playlist" }, { text: " • " }, { text: "2024" }] }, straplineTextOne: { runs: [run("Someone", "UCs", "MUSIC_PAGE_TYPE_USER_CHANNEL")] }, thumbnail: th("https://lh3.googleusercontent.com/z=w60-h60") };
const desc = { musicDescriptionShelfRenderer: { description: { runs: [{ text: "About this album. Lovely." }] } } };
const page = (hdr, contents, extra = {}) => ({ contents: { twoColumnBrowseResultsRenderer: { tabs: [{ tabRenderer: { content: { sectionListRenderer: { contents: [{ ...hdr }] } } } }], secondaryContents: { sectionListRenderer: { contents } }, ...extra } } });
const albumRows = [row("t1", "One", [{ text: "Band One" }]), row("t2", "Two", [{ text: "Band One" }]), row("t1", "One dup", [{ text: "x" }]), row("t3", "Three", [ART("Guest"), { text: " & " }, ART("Band One")], "https://lh3.googleusercontent.com/t=w60-h60")];
const plShelf = { musicPlaylistShelfRenderer: { contents: [...albumRows, tok("NEXT1")] } };
const shelfPage = (hdr, contents) => ({ header: hdr, contents: { twoColumnBrowseResultsRenderer: { secondaryContents: { sectionListRenderer: { contents } } } } });
const pages = {
  albumDeep: { header: albumHdr(hdrA), contents: { sectionListRenderer: { contents: [{ musicShelfRenderer: { contents: albumRows } }, desc, tok("ALB") ] } } },
  albumEP: { header: albumHdr(hdrNoStrap), contents: { sectionListRenderer: { contents: [{ musicShelfRenderer: { contents: albumRows } }] } } },
  playlist: { header: { musicDetailHeaderRenderer: hdrPlay }, contents: { twoColumnBrowseResultsRenderer: { secondaryContents: { sectionListRenderer: { contents: [plShelf] } } } } },
  playlistCont: { continuationContents: { musicPlaylistShelfContinuation: { contents: [...albumRows, tok("NEXT2")] } } },
  playlistContLegacy: { continuationContents: { musicPlaylistShelfContinuation: { contents: albumRows, continuations: [{ nextContinuationData: { continuation: "LEG" } }] } } },
  noHeader: { contents: { sectionListRenderer: { contents: [{ musicShelfRenderer: { contents: albumRows } }] } } },
  empty: {}, 
};
const ep = (id, title, sub, d, t) => ({ musicMultiRowListItemRenderer: { onTap: { watchEndpoint: { videoId: id } }, title: { runs: [{ text: title }] }, subtitle: { runs: [{ text: sub }] }, description: { runs: [{ text: d }] }, ...(t ? { thumbnail: th(t) } : {}) } });
const podHdr = { musicResponsiveHeaderRenderer: { title: { runs: [{ text: "The Show" }] }, subtitle: { runs: [{ text: "Host Person" }] }, thumbnail: th("https://lh3.googleusercontent.com/p=w226-h226"), description: { runs: [{ text: "Show blurb" }] } } };
pages.podcast = { header: podHdr, contents: { sectionListRenderer: { contents: [{ musicShelfRenderer: { contents: [ep("e1", "Ep 1", "Oct 3, 2024 • 40 min", "x".repeat(700), "https://lh3.googleusercontent.com/e=w226-h226"), ep("e2", "Ep 2", "", ""), ep("", "bad", "a", "b"), ep("e3", "  ", "a", "b"), ep("e4", "é😀 ".repeat(300) + "end", "Jan 1", "😀".repeat(400)), tok("PC")] } }] } } };
pages.podcastNoHdr = { contents: pages.podcast.contents };
// podcast shelves + charts + moods
const two = (id, title, sub, u) => ({ musicTwoRowItemRenderer: { navigationEndpoint: { browseEndpoint: { browseId: id, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: id.startsWith("UC") ? "MUSIC_PAGE_TYPE_ARTIST" : id.startsWith("MPSP") ? "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" : "MUSIC_PAGE_TYPE_ALBUM" } } } }, title: { runs: [{ text: title }] }, subtitle: { runs: [{ text: sub }] }, thumbnailRenderer: th(u) } });
const car = (title, items) => ({ musicCarouselShelfRenderer: { header: { musicCarouselShelfBasicHeaderRenderer: { title: { runs: [{ text: title }] } } }, contents: items } });
const epRow = (dur) => ({ musicMultiRowListItemRenderer: { onTap: { watchEndpoint: { videoId: "pe" + dur.length } }, title: { runs: [{ text: "T" + dur }] }, subtitle: { runs: [{ text: "Nov 1 • x" }] }, secondTitle: { runs: [{ text: "Show Z" }] }, playbackProgress: { musicPlaybackProgressRenderer: { durationText: { runs: [{ text: "Yesterday • " + dur }] } } } } });
pages.shelves = { contents: { sectionListRenderer: { contents: [car("Popular shows", [two("MPSP1", "Show A", "Auth", "https://lh3.googleusercontent.com/a=w226-h226"), two("MPSP2", "  ", "x", "u"), two("UCzz", "NotShow", "x", "u")]), car("Eps", [epRow("1 hr 36 min"), epRow("37 min"), epRow("8 min 58 sec"), epRow("weird")]), car("", [two("MPSP3", "Untitled shelf show", "a", "https://lh3.googleusercontent.com/b=w226-h226")]), car("Empty", [])] } } };
const albums = (n) => Array.from({ length: n }, (_, i) => two("MPREb" + i, "Alb " + i, "Album • Artist" + i + " • 2020", "https://lh3.googleusercontent.com/c" + i + "=w226-h226"));
const artists = (n) => Array.from({ length: n }, (_, i) => two("UCa" + i, "Art " + i, i + "M monthly audience", "https://lh3.googleusercontent.com/d" + i + "=w226-h226"));
const noArtistAlb = two("MPREnoby", "Lonely", "Album", "https://lh3.googleusercontent.com/e=w226-h226");
pages.charts = { contents: { sectionListRenderer: { contents: [car("Top artists", artists(30)), car("Top albums", [...albums(2), noArtistAlb]), car("Too few", artists(2)), car("", artists(3)), car("Z", artists(3)), car("Y", artists(3)), { musicShelfRenderer: { title: { runs: [{ text: "Top songs" }] }, contents: albumRows.concat([row("t9", "N", [{ text: "x" }]), row("t8", "M", [{ text: "x" }])]) } }] } } };
const btn = (title, id, color, params) => ({ musicNavigationButtonRenderer: { buttonText: { runs: [{ text: title }] }, ...(color !== undefined ? { solid: { leftStripeColor: color } } : {}), clickCommand: { browseEndpoint: { browseId: id, ...(params ? { params } : {}) } } } });
pages.moods = { contents: { sectionListRenderer: { contents: [{ gridRenderer: { header: { gridHeaderRenderer: { title: { runs: [{ text: " Moods " }] } } }, items: [btn("Chill", "FEm1", 4278190335, "p1"), btn("Chill", "FEm2", 1), btn("Dark", "FEm3", 2432696320), btn(" ", "FEm4", 1), btn("NoId", "", 1)] } }, { gridRenderer: { header: { gridHeaderRenderer: { title: { runs: [{ text: "Genres" }] } } }, items: [btn("Pop", "FEg1", 16777215), btn("Rock", "FEg2", -5), btn("NoColor", "FEg3")] } }, btn("Loose", "FEl1", 255)] } } };
const out = {};
for (const [k, r] of Object.entries(pages)) {
  const e = {};
  const t = (n, fn) => { try { e[n] = fn(); } catch (x) { e[n] = { __err: String(x) }; } };
  t("charts", () => Y.parseChartsShelves(r)); t("moods", () => Y.parseMoods(r)); t("covers", () => Y.parseMoodCovers(r, 2)); t("covers5", () => Y.parseMoodCovers(r, 5));
  t("header", () => Y.parseBrowseHeader(r)); t("credit", () => Y.pageCredit(r)); t("deep", () => Y.collectSongsDeep(r)); t("shelf", () => Y.parsePlaylistShelf(r));
  t("desc", () => Y.parseDescription(r)); t("release", () => Y.parseReleasePage(r, "MPREx")); t("releasePL", () => Y.parseReleasePage(r, "VLPLx"));
  t("pcpage", () => Y.parsePodcastPage(r, "MPSPx")); t("pcshelves", () => Y.parsePodcastShelves(r)); t("pccont", () => Y.parsePlaylistContinuation(r, Y.pageCredit(r)));
  out[k] = e;
}
fs.writeFileSync("ytm4.json", JSON.stringify(out)); fs.writeFileSync("ytm4_in.json", JSON.stringify(pages));
console.log(Object.keys(out).map(k => k + " hdr:" + !!out[k].header + " tr:" + (out[k].release?.tracks?.length) + " pc:" + out[k].pcpage?.episodes?.length + " sh:" + out[k].pcshelves?.length + " ch:" + out[k].charts?.length + " mo:" + out[k].moods?.length + " errs:" + Object.values(out[k]).filter(v => v && v.__err).length).join("\n"));

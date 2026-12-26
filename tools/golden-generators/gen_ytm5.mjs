import * as Y from "./ytm_g.mjs";
import fs from "node:fs";
const load = (f) => JSON.parse(fs.readFileSync(`../app/tests/fixtures/${f}.json`, "utf8"));
const run = (text, id, type) => ({ text, ...(id ? { navigationEndpoint: { browseEndpoint: { browseId: id, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: type } } } } } : {}) });
const th = (u, w = 226, h = 226) => ({ musicThumbnailRenderer: { thumbnail: { thumbnails: [{ url: u, width: w, height: h }] } } });
const col = (runs) => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs } } });
const row = (id, title, sub, thumb) => ({ musicResponsiveListItemRenderer: { playlistItemData: { videoId: id }, flexColumns: [col([{ text: title }]), col(sub)], ...(thumb ? { thumbnail: th(thumb) } : {}) } });
const ART = (n) => run(n, "UC" + n, "MUSIC_PAGE_TYPE_ARTIST");
const ALB = (n) => run(n, "MPREb" + n, "MUSIC_PAGE_TYPE_ALBUM");
const tok = (t) => ({ continuationItemRenderer: { continuationEndpoint: { continuationCommand: { token: t } } } });
const two = (id, title, sub, u, wh = [226, 226]) => ({ musicTwoRowItemRenderer: { navigationEndpoint: { browseEndpoint: { browseId: id } }, title: { runs: [{ text: title }] }, subtitle: { runs: [{ text: sub }] }, thumbnailRenderer: th(u, ...wh) } });
const vid = (id, title, sub, u, wh = [226, 226]) => ({ musicTwoRowItemRenderer: { navigationEndpoint: { watchEndpoint: { videoId: id } }, title: { runs: [{ text: title }] }, subtitle: { runs: [{ text: sub }] }, thumbnailRenderer: th(u, ...wh) } });
const car = (title, items) => ({ musicCarouselShelfRenderer: { header: { musicCarouselShelfBasicHeaderRenderer: { title: { runs: [{ text: title }] } } }, contents: items } });
const G = "https://lh3.googleusercontent.com/";
const sect = (contents) => ({ contents: { singleColumnBrowseResultsRenderer: { tabs: [{ tabRenderer: { content: { sectionListRenderer: { contents } } } }] } } });
const inputs = {};
inputs.moodPage = { header: { musicHeaderRenderer: { title: { runs: [{ text: "  Chill  " }] } } }, ...sect([
  { musicShelfRenderer: { title: { runs: [{ text: "Songs" }] }, contents: [row("a1", "S1", [{ text: "Song • A • 3:00" }], G + "q=w226-h226"), row("a2", "S2", [{ text: "B • 2:00" }]), { musicResponsiveListItemRenderer: {} }] } },
  car("Playlists", [two("VLPL1", "Pl", "Playlist • x", G + "a=w226-h226"), two("MPREb1", "Al", "Album • y", G + "b=w226-h226"), two("UC1", "Ar", "1M", G + "c=w226-h226"), two("PL2", "Best Videos", "x", G + "d"), vid("v1", "Wide", "x", G + "e", [480, 270]), vid("v2", "Sq", "", G + "f"), vid("MPED_no", "n", "x", G + "g"), two("MPEDabc", "Upl", "x", G + "h")]),
  { gridRenderer: { header: { gridHeaderRenderer: { title: { runs: [{ text: "Grid" }] } } }, items: [{ musicTwoRowItemRenderer: two("MPREb9", "G1", "Album", G + "i").musicTwoRowItemRenderer }] } },
  car("", [two("UC2", "NoHead", "x", G + "j")]), car("Empty", []),
]) };
const hdrUnits = (extra) => ({ musicImmersiveHeaderRenderer: { title: { runs: [{ text: "Star Artist" }] }, thumbnail: th(G + "s=w226-h226"), monthlyListenerCount: { runs: [{ text: "3.4M monthly listeners" }] }, subscriptionButton: { subscribeButtonRenderer: { longSubscriberCountText: { runs: [{ text: " 1.2M subscribers " }] }, shortSubscriberCountText: { runs: [{ text: "1.2M" }] } } }, description: { runs: [{ text: "Bio text" }] }, ...extra } });
inputs.artist = { header: hdrUnits(), ...sect([
  { musicShelfRenderer: { contents: [row("t1", "Hit", [{ text: "Song • 100M plays • 3:00" }]), row("t2", "Hit2", [ART("Star Artist"), { text: " • 2:00" }]), row("t1", "dup", [{ text: "x" }])] } },
  car("Albums", [two("MPREb1", "Alb", "2020", G + "a=w226-h226"), vid("v", "play", "x", G + "b"), two("PLx", "Plist", "x", G + "c")]),
  car("Music videos", [two("MPREb2", "x", "y", G + "d")]), car("Fans might also like", [two("UC9", "Rel", "1M subscribers", G + "e=w226-h226")]), car("Nothing", [vid("v", "p", "x", G + "b")]),
  { musicDescriptionShelfRenderer: { description: { runs: [{ text: "About" }] } } },
]) };
inputs.artistVisual = { header: { musicVisualHeaderRenderer: { title: { runs: [{ text: "Vis Artist" }] }, foregroundThumbnail: th(G + "fg=w226-h226"), thumbnail: th(G + "bg") } }, ...sect([]) };
inputs.artistVisual2 = { header: { musicVisualHeaderRenderer: { title: { runs: [{ text: "Vis2" }] }, thumbnail: th(G + "bg2=w100-h100") } }, ...sect([]) };
inputs.artistNoHdr = sect([car("Albums", [two("MPREb1", "Alb", "2020", G + "a=w226-h226")])]);
inputs.artistSub2 = { header: { musicImmersiveHeaderRenderer: { title: { runs: [{ text: " " }] }, subscriptionButton2: { subscribeButtonRenderer: { subscriberCountWithSubscribeText: { runs: [{ text: "5K subscribers" }] } } } } }, ...sect([]) };
const plHdr = (h) => ({ header: { musicDetailHeaderRenderer: h }, contents: { twoColumnBrowseResultsRenderer: { secondaryContents: { sectionListRenderer: { contents: [{ musicPlaylistShelfRenderer: { contents: [row("p1", "One", [{ text: "Artist" }]), row("p2", "Two", [ART("Z")], G + "tt=w60-h60"), tok("N")] } }] } } } } });
inputs.rpl1 = plHdr({ title: { runs: [{ text: "My List" }] }, subtitle: { runs: [{ text: "Playlist • 2023 • Marie" }] }, thumbnail: th(G + "pl=w226-h226"), secondSubtitle: { runs: [{ text: "105 views • 7 tracks • 28 minutes" }] } });
inputs.rpl2 = plHdr({ title: { runs: [{ text: "" }] }, subtitle: { runs: [{ text: "Playlist" }] }, facepile: { avatarStackViewModel: { text: { content: " Curator Z " } } }, secondSubtitle: { runs: [{ text: "Curator Z views" }] }, straplineTextOne: { runs: [{ text: "Marie, Curator Z" }] } });
inputs.rpl3 = { contents: { sectionListRenderer: { contents: [{ musicShelfRenderer: { contents: [row("d1", "Deep", [{ text: "A" }])] } }] } } };
inputs.rplOne = { header: { musicDetailHeaderRenderer: { title: { runs: [{ text: "One" }] } } }, contents: { twoColumnBrowseResultsRenderer: { secondaryContents: { sectionListRenderer: { contents: [{ musicPlaylistShelfRenderer: { contents: [row("only", "O", [{ text: "x" }])] } }] } } } } };
const pr = (id, title, byline, len, extra = {}) => ({ videoId: id, title: { runs: [{ text: title }] }, longBylineText: { runs: byline }, lengthText: { runs: [{ text: len }] }, thumbnail: { thumbnails: [{ url: G + "z=w60-h60", width: 60, height: 60 }] }, ...extra });
inputs.queue = { contents: { playlistPanelRenderer: { contents: [
  { playlistPanelVideoRenderer: pr("q1", "Born", [ART("Lana"), { text: " • " }, ALB("Born To Die"), { text: " • 2011" }], "3:43") },
  { playlistPanelVideoRenderer: pr("q2", "Two", [{ text: "Artist X • Album Y • 2011 • 12M plays" }], "1:02:33") },
  { playlistPanelVideoRenderer: pr("q3", "Three", [{ text: "Solo" }], "bad") },
  { playlistPanelVideoRenderer: pr("q4", "Four", [{ text: "A" }, { text: " • " }, { text: "2020" }, { text: " • " }, { text: "5M views" }], "12") },
  { playlistPanelVideoRenderer: pr("q5", "Five", [{ text: "B • Real Album" }], "4:5x") },
] } } };
const rrow = (id, title, byline, type, extra = {}) => pr(id, title, byline, "3:00", { navigationEndpoint: { watchEndpoint: { videoId: id, ...(type ? { watchEndpointMusicSupportedConfigs: { watchEndpointMusicConfig: { musicVideoType: type } } } : {}) } }, ...extra });
inputs.radio = { contents: { playlistPanelRenderer: { contents: [
  { playlistPanelVideoRenderer: rrow("seed", "Seed", [ART("SeedArt")], "MUSIC_VIDEO_TYPE_ATV") },
  { playlistPanelVideoRenderer: rrow("r1", "R1", [ART("A1"), { text: " • " }, ALB("Al"), { text: " • 2020" }], "MUSIC_VIDEO_TYPE_ATV", { badges: [{ musicInlineBadgeRenderer: { icon: { iconType: "MUSIC_EXPLICIT_BADGE" } } }] }) },
  { playlistPanelVideoWrapperRenderer: { primaryRenderer: { playlistPanelVideoRenderer: rrow("w1v", "Clip", [ART("A2")], "MUSIC_VIDEO_TYPE_OMV") }, counterpart: [{ counterpartRenderer: { playlistPanelVideoRenderer: rrow("w1s", "Song side", [ART("A2")], "MUSIC_VIDEO_TYPE_ATV") } }] } },
  { playlistPanelVideoWrapperRenderer: { primaryRenderer: { playlistPanelVideoRenderer: rrow("w2", "Only vid", [ART("A3")], "MUSIC_VIDEO_TYPE_OMV") } } },
  { playlistPanelVideoRenderer: rrow("u1", "Up", [{ text: "Uploader" }], "MUSIC_VIDEO_TYPE_UGC") },
  { playlistPanelVideoRenderer: rrow("e1", "Ep", [{ text: "Host" }], "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") },
  { playlistPanelVideoRenderer: rrow("n1", "No type", [], undefined, { thumbnail: { thumbnails: [{ url: G + "w", width: 480, height: 270 }] } }) },
  { playlistPanelVideoRenderer: { ...rrow("bad1", "Unplayable", [{ text: "X" }]), unplayableText: { runs: [{ text: "no" }] } } },
  { playlistPanelVideoRenderer: rrow("sel", "Selected", [ART("SelArt")], "MUSIC_VIDEO_TYPE_ATV", { selected: true }) },
  { playlistPanelVideoRenderer: rrow("", "NoId", [{ text: "x" }]) },
  { automixPreviewVideoRenderer: {} },
], continuations: [{ nextRadioContinuationData: { continuation: "RADNEXT" } }] } } };
inputs.radioCont = { continuationContents: { playlistPanelContinuation: { contents: [{ playlistPanelVideoRenderer: rrow("c1", "C1", [{ text: "Artist • 2020" }], "MUSIC_VIDEO_TYPE_ATV") }], continuations: [{ nextContinuationData: { continuation: "LEG2" } }] } } };
inputs.radioEnd = { contents: { playlistPanelRenderer: { contents: [] } } };
for (const f of ["radio-first", "radio-continuation", "mood-category-page", "mood-telugu-page", "explore-page", "charts-page", "moods-page", "podcasts-page"]) inputs["fx:" + f] = null;
const out = {};
const albumItems = [{ browseId: "MPREx", title: "T", subtitle: "Single • Lana Del Rey • 2023", thumb: "u" }, { browseId: "a", title: "B", subtitle: "Album", thumb: "" }, { browseId: "b", title: "C", subtitle: "EP • A • B • Playlist • 1999 • 2000", thumb: "" }, { browseId: "c", title: "D", subtitle: "", thumb: "" }];
out.albums = albumItems.map((i) => Y.browseToAlbum(i)); out.artists = albumItems.map((i) => Y.browseToArtist(i));
const trial = (name, r) => {
  const e = {}; const t = (n, fn) => { try { e[n] = fn(); } catch (x) { e[n] = { __err: String(x) }; } };
  t("mood", () => Y.parseMoodPage(r)); t("artist", () => Y.parseArtistPage(r));
  t("rpl", () => Y.parseRemotePlaylistPage(r, "PLx")); t("rplMore", () => Y.parseRemotePlaylistPage(r, "PLx", [{ id: "p2", title: "dup" }, { id: "m1", title: "More", thumb: "" }, { id: "m2", title: "More2", thumb: "keep" }]));
  t("radio", () => Y.parseRadioPage(r, "seed")); t("radio2", () => Y.parseRadioPage(r, "c1"));
  t("queue", () => ["q1", "q2", "q3", "q4", "q5", "zz"].map((id) => Y.parseQueueCredits(r, id)));
  out[name] = e;
};
const real = {};
for (const f of ["radio-first", "radio-continuation", "mood-category-page", "mood-telugu-page", "explore-page", "charts-page", "moods-page", "podcasts-page"]) { real[f] = load(f); }
for (const [k, v] of Object.entries(inputs)) if (v) trial(k, v);
for (const [k, v] of Object.entries(real)) trial("fx:" + k, v);
// queue ids from the real radio fixtures
const rq = {}; for (const f of ["radio-first", "radio-continuation"]) { const ids = [...new Set(Y.collectRenderers(real[f], "playlistPanelVideoRenderer").map((r) => r.videoId))]; rq[f] = ids.map((id) => Y.parseQueueCredits(real[f], id)); rq[f + ":ids"] = ids; }
out.__realQueue = rq;
fs.writeFileSync("ytm5.json", JSON.stringify(out)); fs.writeFileSync("ytm5_in.json", JSON.stringify(inputs));
for (const [k, e] of Object.entries(out)) if (e && e.mood) console.log(k, "mood:", e.mood.shelves?.length ?? e.mood.__err, "artist:", e.artist.songs?.length ?? e.artist.__err, "rpl:", e.rpl.tracks?.length ?? e.rpl.__err, "radio:", e.radio.tracks?.length ?? e.radio.__err, "next:", e.radio.next, "seed:", JSON.stringify(e.radio.seed));

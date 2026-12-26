import * as Y from "./ytm_g.mjs";
import fs from "node:fs";
const FIX = ["radio-first", "radio-continuation", "charts-page", "explore-page", "mood-category-page", "search-suggestions"];
const load = (f) => JSON.parse(fs.readFileSync(`../app/tests/fixtures/${f}.json`, "utf8"));
const out = { browse: {}, page: {}, sugg: {}, synth: {} };
// parseBrowseItem on every list / two-row renderer in the fixtures
for (const f of FIX) {
  const root = load(f);
  const r = [...Y.collectRenderers(root, "musicResponsiveListItemRenderer"), ...Y.collectRenderers(root, "musicTwoRowItemRenderer")];
  out.browse[f] = r.map((x) => Y.parseBrowseItem(x));
  console.log(f, "browse", r.length, out.browse[f].filter(Boolean).length);
  out.page[f] = [Y.parseSearchPage(root, false), Y.parseSearchPage(root, true)];
}
// synthetic responses
const run = (text, id, type) => ({ text, ...(id ? { navigationEndpoint: { browseEndpoint: { browseId: id, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: type } } } } } : {}) });
const col = (runs) => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs } } });
const thumb = (w, h) => ({ musicThumbnailRenderer: { thumbnail: { thumbnails: [{ url: `https://lh3.googleusercontent.com/a=w60-h60`, width: w, height: h }] } } });
const song = (id, title, sub, vw = 226, vh = 226, extra = {}) => ({ playlistItemData: { videoId: id }, flexColumns: [col([{ text: title }]), col(sub)], thumbnail: thumb(vw, vh), ...extra });
const browse = (id, type, title, sub) => ({ flexColumns: [col([{ text: title }]), col(sub.map((t) => ({ text: t })))], navigationEndpoint: { browseEndpoint: { browseId: id, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: type } } } }, thumbnail: thumb(226, 226) });
const item = (r) => ({ musicResponsiveListItemRenderer: r });
const resp = (parts) => ({ contents: { tabbedSearchResultsRenderer: { tabs: [{ tabRenderer: { content: { sectionListRenderer: { contents: parts } } } }] } } });
const shelf = (rows) => ({ musicShelfRenderer: { contents: rows.map(item) } });
const cont = { continuationItemRenderer: { continuationEndpoint: { continuationCommand: { token: "TOKEN123" } } } };
const legacy = { musicShelfRenderer: { continuations: [{ nextContinuationData: { continuation: "LEGACY1" } }], contents: [] } };
const card = (inner) => ({ musicCardShelfRenderer: inner });
const topSong = card({ onTap: { watchEndpoint: { videoId: "top1" } }, title: { runs: [{ text: "Top Song" }] }, subtitle: { runs: [{ text: "Song" }, { text: " • " }, run("Top Artist", "UCtop", "MUSIC_PAGE_TYPE_ARTIST"), { text: " • " }, { text: "3:21" }] }, thumbnail: thumb(226, 226) });
const topVideo = card({ onTap: { watchEndpoint: { videoId: "tv1" } }, title: { runs: [{ text: "Vid" }] }, subtitle: { runs: [{ text: "Video • X • 1:00" }] }, thumbnail: thumb(480, 270) });
const topArtist = card({ onTap: { browseEndpoint: { browseId: "UCart", browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: "MUSIC_PAGE_TYPE_ARTIST" } } } }, title: { runs: [{ text: "Big Artist" }] }, subtitle: { runs: [{ text: "Artist • 10M" }] }, thumbnail: thumb(226, 226),
  contents: [item(song("a1", "Hit One", [{ text: "Song • 3:51" }])), item(song("a2", "Hit Two", [{ text: "Song" }, { text: " • " }, { text: "Other" }, { text: " • 2:00" }]))] });
const topVideosWord = card({ onTap: { browseEndpoint: { browseId: "PLvid", browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: "MUSIC_PAGE_TYPE_PLAYLIST" } } } }, title: { runs: [{ text: "50 videos" }] }, subtitle: { runs: [{ text: "x" }] } });
const rowsA = [
  song("s1", "Alpha", [{ text: "Song • Artist A • Album A • 3:00" }]), song("s1", "Alpha dup", [{ text: "Song • Artist A • 3:00" }]),
  song("v1", "Clip", [{ text: "Video • Artist B • 10M views • 4:10" }], 480, 270), song("s2", "Beta", [{ text: "Artist C • 2:22" }]),
  browse("MPREabc", "MUSIC_PAGE_TYPE_ALBUM", "An Album", ["Album", " • ", "Artist", " • ", "2020"]), browse("MPREabc", "MUSIC_PAGE_TYPE_ALBUM", "Same Album", ["Album"]),
  browse("UCxyz", "MUSIC_PAGE_TYPE_ARTIST", "An Artist", ["Artist • 3M monthly audience"]), browse("VLPL1", "MUSIC_PAGE_TYPE_PLAYLIST", "A Playlist", ["Playlist • 20 songs"]),
  browse("MPSPp1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE", "A Podcast", ["Podcast • Host"]), browse("UCuser", "MUSIC_PAGE_TYPE_USER_CHANNEL", "Profile", ["Profile"]),
  browse("PLvv", "MUSIC_PAGE_TYPE_PLAYLIST", "Best Music Videos", ["Playlist"]), browse("PLvv2", "MUSIC_PAGE_TYPE_PLAYLIST", "Fine", ["Playlist • 100 Videos"]),
  song("ep1", "Episode", [{ text: "Episode • Host • 40:00" }]), song("s3", "Gamma", [{ text: "Song • Artist D • 1:02:03" }], 226, 226, { subtitleBadges: [{ musicInlineBadgeRenderer: { icon: { iconType: "MUSIC_EXPLICIT_BADGE" } } }] }),
  { flexColumns: [col([{ text: "No id" }]), col([{ text: "Song" }])] },
];
const synthResponses = [
  resp([topSong, shelf(rowsA), cont]), resp([topVideo, shelf(rowsA)]), resp([topArtist, topVideosWord, shelf(rowsA), legacy]), resp([shelf(rowsA.slice(0, 3))]), resp([]), {}, null, resp([topSong, topSong, shelf(rowsA)]),
];
out.synth.responses = synthResponses;
out.synth.pages = synthResponses.map((r) => [Y.parseSearchPage(r, false), Y.parseSearchPage(r, true)]);
// suggestions
const suggResp = (texts, rows) => ({ contents: [{ searchSuggestionsSectionRenderer: { contents: texts.map((t) => ({ searchSuggestionRenderer: { suggestion: { runs: [{ text: t }] } } })).concat(rows.map(item)) } }] });
const sresp = [suggResp(["abc", "ABC ", "abd", "abe", "abf", "abg"], rowsA), suggResp([], rowsA.slice(0, 5)), suggResp(["x"], []), {}];
const queries = ["abc", "Abc", "zzz", "Beyoncé", ""];
out.synth.suggResponses = sresp;
out.synth.sugg = sresp.map((r) => queries.map((q) => Y.parseSearchSuggestions(r, q)));
const fx = load("search-suggestions");
out.sugg = queries.map((q) => Y.parseSearchSuggestions(fx, q));
// withSearchRows
out.synth.withRows = queries.slice(0, 3).map((q) => {
  const base = Y.parseSearchSuggestions(sresp[2], q);
  const page = Y.parseSearchPage(synthResponses[0], false);
  return Y.withSearchRows(base, page.rows);
});
out.withRowsFromFixtureBase = queries.slice(0, 2).map((q) => Y.withSearchRows(Y.parseSearchSuggestions(fx, q), out.synth.pages[0][0].rows));
fs.writeFileSync("ytm2.json", JSON.stringify(out));
console.log("pages", out.synth.pages.map((p) => p[0].rows.length + "/" + p[1].rows.length).join(" "), "sugg", out.sugg.map((s) => s.length).join(","));

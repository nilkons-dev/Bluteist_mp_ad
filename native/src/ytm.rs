//! YouTube Music response parsing, ported from electron/ytm.ts. Works on the raw InnerTube JSON, null-safe, never panics.
//! Checked against the TypeScript original on real response fixtures plus synthetic rows (tests/golden/ytm1.json).

use crate::artwork::best_thumb_url;
use fancy_regex::Regex;
use serde_json::{json, Map, Value};
use std::sync::OnceLock;

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new($pat).unwrap())
        }
    };
}
const B: &str = r"(?:(?<![A-Za-z0-9_])(?=[A-Za-z0-9_])|(?<=[A-Za-z0-9_])(?![A-Za-z0-9_]))";
re!(duration_re, r"^[0-9]+(?::[0-9]{2}){1,2}$");
re!(tally_re, &format!(r"(?i)[0-9.,]+\s*[KMB]?\s+(plays|views|likes|songs|tracks|subscribers|hours?|minutes?|seconds?){B}.*"));

const TYPE_WORDS: [&str; 9] = ["song", "video", "album", "single", "ep", "artist", "playlist", "podcast", "episode"];

// ---------------- tiny JSON navigation (null-safe) ----------------
static NULL: Value = Value::Null;

pub fn o<'a>(node: &'a Value, key: &str) -> &'a Value {
    match node.get(key) {
        Some(v) if v.is_object() => v,
        _ => &NULL,
    }
}
pub fn a<'a>(node: &'a Value, key: &str) -> Option<&'a Vec<Value>> {
    node.get(key).and_then(|v| v.as_array())
}
pub fn s(node: &Value, key: &str) -> Option<String> {
    match node.get(key) {
        Some(Value::String(x)) => Some(x.clone()),
        Some(Value::Number(n)) => Some(n.to_string()),
        _ => None,
    }
}
use crate::jsutil::js_trim;

/// {runs:[{text}]} | {simpleText} | string — joined.
pub fn text(v: &Value) -> String {
    match v {
        Value::Null => String::new(),
        Value::String(x) => x.clone(),
        Value::Object(_) => {
            if let Some(Value::String(x)) = v.get("simpleText") {
                return x.clone();
            }
            if let Some(runs) = v.get("runs").and_then(|r| r.as_array()) {
                return runs.iter().map(|r| s(r, "text").unwrap_or_default()).collect();
            }
            String::new()
        }
        _ => String::new(),
    }
}

/// Depth-first collection of a named renderer, preserving document order.
pub fn collect_renderers<'a>(root: &'a Value, name: &str) -> Vec<&'a Value> {
    fn visit<'a>(node: &'a Value, name: &str, out: &mut Vec<&'a Value>) {
        match node {
            Value::Array(items) => items.iter().for_each(|n| visit(n, name, out)),
            Value::Object(map) => {
                if let Some(v) = map.get(name) {
                    if v.is_object() || v.is_array() {
                        out.push(v);
                    }
                }
                for v in map.values() {
                    if v.is_object() || v.is_array() {
                        visit(v, name, out);
                    }
                }
            }
            _ => {}
        }
    }
    let mut out = Vec::new();
    visit(root, name, &mut out);
    out
}

fn page_type_of(endpoint: &Value) -> String {
    s(o(o(endpoint, "browseEndpointContextSupportedConfigs"), "browseEndpointContextMusicConfig"), "pageType").unwrap_or_default()
}

fn has_explicit_badge(node: &Value) -> bool {
    match node {
        Value::String(x) => x == "MUSIC_EXPLICIT_BADGE",
        Value::Array(v) => v.iter().any(has_explicit_badge),
        Value::Object(m) => m.values().any(has_explicit_badge),
        _ => false,
    }
}

fn row_thumbnails(renderer: &Value) -> &Value {
    o(o(o(renderer, "thumbnail"), "musicThumbnailRenderer"), "thumbnail").get("thumbnails").unwrap_or(&NULL)
}

fn num(v: Option<String>) -> f64 {
    match v {
        None => 0.0,
        Some(t) => {
            let t = t.trim();
            if t.is_empty() { 0.0 } else { t.parse::<f64>().unwrap_or(f64::NAN) }
        }
    }
}

/// Catalogue art is square; a music-video upload's thumbnail is widescreen.
fn is_not_square(thumbnails: &Value) -> bool {
    let Some(last) = thumbnails.as_array().and_then(|v| v.last()) else { return false };
    let (w, h) = (num(s(last, "width")), num(s(last, "height")));
    if !w.is_finite() || !h.is_finite() || w <= 0.0 || h <= 0.0 {
        return false;
    }
    !(w / h >= 0.85 && w / h <= 1.15)
}

#[derive(Default, Clone, Debug)]
pub struct Credits {
    pub artist_id: Option<String>,
    pub artist_name: Option<String>,
    pub album_id: Option<String>,
    pub album_name: Option<String>,
}

impl Credits {
    pub fn to_json(&self) -> Value {
        let mut m = serde_json::Map::new();
        if let Some(x) = &self.artist_id { m.insert("artistId".into(), json!(x)); }
        if let Some(x) = &self.artist_name { m.insert("artistName".into(), json!(x)); }
        if let Some(x) = &self.album_id { m.insert("albumId".into(), json!(x)); }
        if let Some(x) = &self.album_name { m.insert("albumName".into(), json!(x)); }
        Value::Object(m)
    }
    pub fn from_json(v: &Value) -> Credits {
        let g = |k: &str| v.get(k).and_then(|x| x.as_str()).map(String::from);
        Credits { artist_id: g("artistId"), artist_name: g("artistName"), album_id: g("albumId"), album_name: g("albumName") }
    }
}

/// The artist / album pages a run list links out to, and their names.
fn credits_of(runs: &[&Value]) -> Credits {
    let mut c = Credits::default();
    for run in runs {
        let browse = o(o(run, "navigationEndpoint"), "browseEndpoint");
        let Some(id) = s(browse, "browseId").filter(|x| !x.is_empty()) else { continue };
        let page_type = page_type_of(browse);
        if page_type.contains("ARTIST") && c.artist_id.is_none() {
            c.artist_id = Some(id);
            c.artist_name = s(run, "text");
        } else if page_type.contains("ALBUM") && c.album_id.is_none() {
            c.album_id = Some(id);
            c.album_name = s(run, "text");
        }
    }
    c
}

fn parse_duration_text(v: &str) -> i64 {
    let t = js_trim(v);
    if t.is_empty() || !duration_re().is_match(t).unwrap_or(false) {
        return 0;
    }
    t.split(':').map(|p| p.parse::<i64>().unwrap_or(0)).fold(0, |acc, p| acc * 60 + p)
}

fn put(m: &mut Map<String, Value>, k: &str, v: Option<String>) {
    if let Some(x) = v {
        m.insert(k.into(), Value::String(x));
    }
}

/// One track row (mobile parseResponsiveListItem). `fallback` is what the page it came from is billed to.
pub fn parse_responsive_list_item(renderer: &Value, fallback: &Credits) -> Option<Value> {
    if !renderer.is_object() {
        return None;
    }
    let play_overlay = o(o(o(o(renderer, "overlay"), "musicItemThumbnailOverlayRenderer"), "content"), "musicPlayButtonRenderer");
    let video_id = s(o(renderer, "playlistItemData"), "videoId")
        .or_else(|| s(o(o(play_overlay, "playNavigationEndpoint"), "watchEndpoint"), "videoId"))
        .filter(|x| !x.is_empty())?;

    let empty = Vec::new();
    let columns = a(renderer, "flexColumns").unwrap_or(&empty);
    let col0 = columns.first().unwrap_or(&NULL);
    let col1 = columns.get(1).unwrap_or(&NULL);
    let title = text(o(o(col0, "musicResponsiveListItemFlexColumnRenderer"), "text"));
    if js_trim(&title).is_empty() {
        return None;
    }
    let subtitle = text(o(o(col1, "musicResponsiveListItemFlexColumnRenderer"), "text"));
    let parts: Vec<String> = subtitle.split(" • ").map(|p| js_trim(p).to_string()).filter(|p| !p.is_empty()).collect();
    let is_dur = |t: &str| duration_re().is_match(t).unwrap_or(false);
    let last = parts.last().cloned().unwrap_or_default();
    let mut duration = if is_dur(&last) { last } else { String::new() };
    if duration.is_empty() {
        for column in a(renderer, "fixedColumns").unwrap_or(&empty) {
            let t = text(o(o(column, "musicResponsiveListItemFixedColumnRenderer"), "text"));
            let t = js_trim(&t);
            if is_dur(t) {
                duration = t.to_string();
                break;
            }
        }
    }
    let row_type = parts.iter().find(|p| TYPE_WORDS.contains(&p.to_lowercase().as_str()));
    let artist = parts
        .iter()
        .find(|p| !is_dur(p) && !TYPE_WORDS.contains(&p.to_lowercase().as_str()) && !tally_re().is_match(p).unwrap_or(false))
        .cloned()
        .unwrap_or_default();

    let mut all_runs: Vec<&Value> = Vec::new();
    for column in columns {
        let flex = o(column, "musicResponsiveListItemFlexColumnRenderer");
        let runs = a(o(flex, "text"), "runs").or_else(|| a(flex, "runs"));
        if let Some(r) = runs {
            all_runs.extend(r.iter());
        }
    }
    let credits = credits_of(&all_runs);
    let thumbnails = row_thumbnails(renderer);

    let mut m = Map::new();
    m.insert("id".into(), json!(video_id));
    m.insert("title".into(), json!(title));
    let artist_out = if !artist.is_empty() {
        artist
    } else {
        credits.artist_name.clone().filter(|x| !x.is_empty()).or_else(|| fallback.artist_name.clone().filter(|x| !x.is_empty())).unwrap_or_else(|| "Unknown artist".into())
    };
    m.insert("artist".into(), json!(artist_out));
    put(&mut m, "artistId", credits.artist_id.or_else(|| fallback.artist_id.clone()));
    put(&mut m, "albumId", credits.album_id.or_else(|| fallback.album_id.clone()));
    put(&mut m, "album", credits.album_name.or_else(|| fallback.album_name.clone()));
    m.insert("duration".into(), json!(parse_duration_text(&duration)));
    m.insert("thumb".into(), json!(best_thumb_url(thumbnails)));
    if has_explicit_badge(renderer.get("subtitleBadges").unwrap_or(&NULL)) {
        m.insert("explicit".into(), json!(true));
    }
    m.insert("isVideo".into(), json!(row_type.map_or(false, |t| t == "video") || is_not_square(thumbnails)));
    Some(Value::Object(m))
}

// =====================================================================================================
// browse items, search page, type-ahead (ytm.ts 466-718)
// =====================================================================================================
use std::collections::HashSet;
use unicode_normalization::UnicodeNormalization;

re!(video_word, &format!(r"(?i){B}videos?{B}"));

/// The next-page token of a result: new-style continuation item, else the legacy one.
pub fn continuation_token(root: &Value) -> Option<String> {
    if let Some(item) = collect_renderers(root, "continuationItemRenderer").first() {
        if let Some(t) = s(o(o(item, "continuationEndpoint"), "continuationCommand"), "token").filter(|x| !x.is_empty()) {
            return Some(t);
        }
    }
    collect_renderers(root, "nextContinuationData").first().and_then(|l| s(l, "continuation"))
}

fn browse_type(page_type: &str) -> &'static str {
    if page_type.contains("PODCAST") {
        "podcast"
    } else if page_type.contains("ALBUM") {
        "album"
    } else if page_type.contains("ARTIST") {
        "artist"
    } else if page_type.contains("PLAYLIST") {
        "playlist"
    } else {
        "other"
    }
}

fn nonnull(v: Option<&Value>) -> Option<&Value> {
    v.filter(|x| !x.is_null())
}

fn first_non_empty(a: String, b: String) -> String {
    if a.is_empty() { b } else { a }
}

fn browse_json(browse_id: String, title: String, subtitle: String, thumbnails: &Value, ty: &str) -> Value {
    json!({"browseId": browse_id, "title": title, "subtitle": subtitle, "thumb": best_thumb_url(thumbnails), "type": ty})
}

/// A search/browse row that opens a page rather than playing: album/artist/playlist/other.
pub fn parse_browse_item(renderer: &Value) -> Option<Value> {
    let endpoint = o(o(renderer, "navigationEndpoint"), "browseEndpoint");
    let browse_id = s(endpoint, "browseId").filter(|x| !x.is_empty())?;
    let page_type = page_type_of(endpoint);
    let empty = Vec::new();
    let columns = a(renderer, "flexColumns").unwrap_or(&empty);
    let col = |i: usize| text(o(o(columns.get(i).unwrap_or(&NULL), "musicResponsiveListItemFlexColumnRenderer"), "text"));
    let title = first_non_empty(col(0), text(o(renderer, "title")));
    if js_trim(&title).is_empty() {
        return None;
    }
    let subtitle = first_non_empty(col(1), text(o(renderer, "subtitle")));
    if video_word().is_match(&title).unwrap_or(false) || video_word().is_match(&subtitle).unwrap_or(false) {
        return None;
    }
    let first = nonnull(o(o(o(renderer, "thumbnail"), "musicThumbnailRenderer"), "thumbnail").get("thumbnails"));
    let second = nonnull(o(o(o(renderer, "thumbnailRenderer"), "musicThumbnailRenderer"), "thumbnail").get("thumbnails"));
    let thumbs = first.or(second).unwrap_or(&NULL);
    Some(browse_json(browse_id, title, subtitle, thumbs, browse_type(&page_type)))
}

fn parse_card_shelf_song(renderer: &Value) -> Option<Value> {
    let video_id = s(o(o(renderer, "onTap"), "watchEndpoint"), "videoId").filter(|x| !x.is_empty())?;
    let title = text(o(renderer, "title"));
    if js_trim(&title).is_empty() {
        return None;
    }
    let empty = Vec::new();
    let runs = a(o(renderer, "subtitle"), "runs").unwrap_or(&empty);
    let subtitle: String = runs.iter().map(|r| s(r, "text").unwrap_or_default()).collect();
    let parts: Vec<String> = subtitle.split(" • ").map(|p| js_trim(p).to_string()).filter(|p| !p.is_empty()).collect();
    let is_dur = |t: &str| duration_re().is_match(t).unwrap_or(false);
    let last = parts.last().cloned().unwrap_or_default();
    let duration = if is_dur(&last) { last } else { String::new() };
    let row_type = parts.iter().find(|p| TYPE_WORDS.contains(&p.to_lowercase().as_str()));
    let run_refs: Vec<&Value> = runs.iter().collect();
    let credits = credits_of(&run_refs);
    let artist = parts
        .iter()
        .find(|p| !is_dur(p) && !TYPE_WORDS.contains(&p.to_lowercase().as_str()) && !tally_re().is_match(p).unwrap_or(false))
        .cloned()
        .unwrap_or_default();
    let thumbnails = nonnull(o(o(o(renderer, "thumbnail"), "musicThumbnailRenderer"), "thumbnail").get("thumbnails")).unwrap_or(&NULL);

    let mut m = Map::new();
    m.insert("id".into(), json!(video_id));
    m.insert("title".into(), json!(title));
    let artist_out = credits.artist_name.clone().filter(|x| !x.is_empty()).or(Some(artist).filter(|x| !x.is_empty())).unwrap_or_else(|| "Unknown artist".into());
    m.insert("artist".into(), json!(artist_out));
    put(&mut m, "artistId", credits.artist_id);
    put(&mut m, "albumId", credits.album_id);
    put(&mut m, "album", credits.album_name);
    m.insert("duration".into(), json!(parse_duration_text(&duration)));
    m.insert("thumb".into(), json!(best_thumb_url(thumbnails)));
    if has_explicit_badge(renderer.get("subtitleBadges").unwrap_or(&NULL)) {
        m.insert("explicit".into(), json!(true));
    }
    m.insert("isVideo".into(), json!(row_type.map_or(false, |t| t == "video") || is_not_square(thumbnails)));
    Some(Value::Object(m))
}

fn parse_card_shelf_browse(renderer: &Value) -> Option<Value> {
    let endpoint = o(o(renderer, "onTap"), "browseEndpoint");
    let browse_id = s(endpoint, "browseId").filter(|x| !x.is_empty())?;
    let page_type = page_type_of(endpoint);
    let title = text(o(renderer, "title"));
    if js_trim(&title).is_empty() {
        return None;
    }
    let subtitle = text(o(renderer, "subtitle"));
    if video_word().is_match(&title).unwrap_or(false) || video_word().is_match(&subtitle).unwrap_or(false) {
        return None;
    }
    let thumbs = nonnull(o(o(o(renderer, "thumbnail"), "musicThumbnailRenderer"), "thumbnail").get("thumbnails")).unwrap_or(&NULL);
    Some(browse_json(browse_id, title, subtitle, thumbs, browse_type(&page_type)))
}

fn seen_add(seen: &mut HashSet<String>, key: String) -> bool {
    seen.insert(key)
}

/// One page of search rows plus the token for the next page (the mobile app's parseSearchPage).
pub fn parse_search_page(response: &Value, include_videos: bool) -> Value {
    let mut billed_to: Vec<(*const Value, Credits)> = Vec::new();
    let mut top_results: Vec<Value> = Vec::new();
    if !include_videos {
        for card in collect_renderers(response, "musicCardShelfRenderer") {
            if let Some(song) = parse_card_shelf_song(card) {
                if song["isVideo"] != json!(true) {
                    top_results.push(json!({"kind": "top", "song": song}));
                }
                continue;
            }
            let browse = parse_card_shelf_browse(card);
            if let Some(b) = &browse {
                if b["type"] == json!("artist") {
                    for row in a(card, "contents").unwrap_or(&Vec::new()) {
                        let item = o(row, "musicResponsiveListItemRenderer");
                        if item.is_object() {
                            billed_to.push((item as *const Value, Credits { artist_id: s(b, "browseId"), artist_name: s(b, "title"), ..Default::default() }));
                        }
                    }
                }
            }
            if let Some(b) = browse {
                top_results.push(json!({"kind": "browse", "item": b, "top": true}));
            }
        }
    }
    let rows = collect_renderers(response, "musicResponsiveListItemRenderer");
    let mut seen: HashSet<String> = HashSet::new();
    let mut parsed: Vec<Value> = Vec::new();
    for result in top_results {
        if result["kind"] == json!("top") {
            if seen_add(&mut seen, format!("v:{}", result["song"]["id"].as_str().unwrap_or(""))) {
                parsed.push(result);
            }
        } else if seen_add(&mut seen, format!("b:{}", result["item"]["browseId"].as_str().unwrap_or(""))) {
            parsed.push(result);
        }
    }
    let default_credits = Credits::default();
    for renderer in rows {
        if let Some(browse) = parse_browse_item(renderer) {
            if seen_add(&mut seen, format!("b:{}", browse["browseId"].as_str().unwrap_or(""))) {
                parsed.push(json!({"kind": "browse", "item": browse}));
            }
        } else {
            let fb = billed_to.iter().find(|(p, _)| std::ptr::eq(*p, renderer)).map(|(_, c)| c).unwrap_or(&default_credits);
            if let Some(song) = parse_responsive_list_item(renderer, fb) {
                let is_video = song["isVideo"] == json!(true);
                if is_video == include_videos && seen_add(&mut seen, format!("v:{}", song["id"].as_str().unwrap_or(""))) {
                    parsed.push(json!({"kind": "track", "song": song}));
                }
            }
        }
    }
    json!({"rows": parsed, "continuation": continuation_token(response)})
}

// ---------------- type-ahead ----------------
const SUGGEST_TEXT_MAX: usize = 3;
const SUGGEST_RICH_MAX: usize = 12;

fn fold_text(t: &str) -> String {
    js_trim(&t.nfc().collect::<String>()).to_lowercase()
}

fn browse_suggestion(item: &Value) -> Option<Value> {
    let ty = item["type"].as_str().unwrap_or("other");
    if ty == "other" {
        return None;
    }
    Some(json!({"kind": ty, "text": item["title"], "subtitle": item["subtitle"], "thumb": item["thumb"], "id": item["browseId"], "browse": item}))
}

fn play_suggestion(track: &Value, kind: &str, subtitle: &str) -> Value {
    json!({"kind": kind, "text": track["title"], "subtitle": subtitle, "thumb": track["thumb"], "id": track["id"], "track": track})
}

/// song | video | upload | episode, from the row's own music-video type (radio rows and suggestions).
pub fn radio_video_type(row: &Value, thumbnails: &Value) -> &'static str {
    let t = s(o(o(o(o(row, "navigationEndpoint"), "watchEndpoint"), "watchEndpointMusicSupportedConfigs"), "watchEndpointMusicConfig"), "musicVideoType").filter(|x| !x.is_empty());
    match t.as_deref() {
        Some("MUSIC_VIDEO_TYPE_ATV") => "song",
        Some("MUSIC_VIDEO_TYPE_UGC") => "upload",
        Some("MUSIC_VIDEO_TYPE_PODCAST_EPISODE") => "episode",
        Some(_) => "video",
        None => if is_not_square(thumbnails) { "video" } else { "song" },
    }
}

fn suggestion_row(renderer: &Value) -> Option<Value> {
    if let Some(browse) = parse_browse_item(renderer) {
        let ty = browse["type"].as_str().unwrap_or("other");
        let subtitle = browse["subtitle"].as_str().unwrap_or("");
        let first = js_trim(subtitle.split(" • ").next().unwrap_or("")).to_lowercase();
        let bare = ty == "artist" && !TYPE_WORDS.contains(&first.as_str());
        if bare {
            let mut b = browse.clone();
            let joined = ["Artist", subtitle].iter().filter(|x| !x.is_empty()).cloned().collect::<Vec<_>>().join(" • ");
            b["subtitle"] = json!(joined);
            return browse_suggestion(&b);
        }
        return browse_suggestion(&browse);
    }
    let song = parse_responsive_list_item(renderer, &Credits::default())?;
    let empty = Vec::new();
    let col1 = a(renderer, "flexColumns").unwrap_or(&empty).get(1).unwrap_or(&NULL);
    let subtitle = text(o(o(col1, "musicResponsiveListItemFlexColumnRenderer"), "text"));
    if radio_video_type(renderer, row_thumbnails(renderer)) == "episode" {
        let mut t = song.clone();
        t["episode"] = json!(true);
        return Some(play_suggestion(&t, "episode", &subtitle));
    }
    let kind = if song["isVideo"] == json!(true) { "video" } else { "song" };
    Some(play_suggestion(&song, kind, &subtitle))
}

fn add_rich(items: Vec<Value>, rows: Vec<Option<Value>>) -> Vec<Value> {
    let mut out = items;
    let twin = |s: &Value| -> String {
        if s["track"].is_object() {
            format!("{}|{}", fold_text(s["track"]["title"].as_str().unwrap_or("")), fold_text(s["track"]["artist"].as_str().unwrap_or("")))
        } else {
            String::new()
        }
    };
    let mut seen: HashSet<String> = HashSet::new();
    for s in &out {
        seen.insert(s["id"].as_str().unwrap_or("").to_string());
        seen.insert(twin(s));
    }
    let mut rich = out.iter().filter(|s| s["kind"].as_str().map_or(false, |k| !k.is_empty())).count();
    for row in rows.into_iter().flatten() {
        if rich >= SUGGEST_RICH_MAX {
            break;
        }
        let id = row["id"].as_str().unwrap_or("").to_string();
        let tw = twin(&row);
        if id.is_empty() || seen.contains(&id) || (!tw.is_empty() && seen.contains(&tw)) {
            continue;
        }
        seen.insert(id);
        seen.insert(tw);
        out.push(row);
        rich += 1;
    }
    out
}

/// The typeahead endpoint's answer: up to 3 completions (never the typed query), then its rich rows.
pub fn parse_search_suggestions(response: &Value, query: &str) -> Vec<Value> {
    let mut seen: HashSet<String> = HashSet::new();
    seen.insert(fold_text(query));
    let mut texts: Vec<Value> = Vec::new();
    for r in collect_renderers(response, "searchSuggestionRenderer") {
        if texts.len() >= SUGGEST_TEXT_MAX {
            break;
        }
        let t = text(o(r, "suggestion"));
        let t = js_trim(&t);
        if !t.is_empty() && seen_add(&mut seen, fold_text(t)) {
            texts.push(json!({"text": t}));
        }
    }
    let rows = collect_renderers(response, "musicResponsiveListItemRenderer").into_iter().map(suggestion_row).collect();
    add_rich(texts, rows)
}

/// The typeahead ships about five rich rows; the search page's own rows top them up to 12.
pub fn with_search_rows(items: Vec<Value>, rows: &[Value]) -> Vec<Value> {
    let mapped = rows
        .iter()
        .map(|row| {
            if row["kind"] == json!("browse") {
                browse_suggestion(&row["item"])
            } else {
                let episode = row["song"]["episode"] == json!(true);
                let (kind, word) = if episode { ("episode", "Episode") } else { ("song", "Song") };
                Some(play_suggestion(&row["song"], kind, &format!("{} • {}", word, row["song"]["artist"].as_str().unwrap_or(""))))
            }
        })
        .collect();
    add_rich(items, mapped)
}

// =====================================================================================================
// charts, moods, release / playlist / podcast pages (ytm.ts 151-271, 719-925)
// =====================================================================================================
re!(year_re, r"^[0-9]{4}$");
re!(spoken_length, r"^(?:([0-9]+) hr)? ?(?:([0-9]+) min)? ?(?:([0-9]+) sec)?$");

const HEADER_RENDERERS: [&str; 2] = ["musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer"];
const HEADER_CREDIT_LINES: [&str; 2] = ["straplineTextOne", "subtitle"];
const RELEASE_WORDS: [&str; 3] = ["album", "single", "ep"];

fn truthy(v: &Value) -> bool {
    !(v.is_null() || v == &json!(false) || v == &json!(0) || v == &json!(""))
}
fn sget<'a>(v: &'a Value, path: &[&str]) -> &'a Value {
    path.iter().fold(v, |n, k| n.get(*k).unwrap_or(&NULL))
}

/// YTM Charts page → up to 4 shelves of artists / albums / tracks.
pub fn parse_charts_shelves(res: &Value) -> Value {
    let mut out: Vec<Value> = Vec::new();
    let mut harvest = |title: String, rows: Vec<&Value>| {
        let mut items: Vec<Value> = Vec::new();
        for renderer in rows {
            if let Some(card) = parse_browse_item(renderer) {
                match card["type"].as_str().unwrap_or("") {
                    "artist" => items.push(json!({"kind": "artist", "artist": {"id": card["browseId"], "name": card["title"], "thumb": card["thumb"], "subtitle": card["subtitle"]}})),
                    "album" => {
                        let by = card["subtitle"].as_str().unwrap_or("").split(" • ").nth(1).map(|x| js_trim(x).to_string()).filter(|x| !x.is_empty()).unwrap_or_else(|| "Unknown artist".into());
                        items.push(json!({"kind": "album", "album": {"id": card["browseId"], "title": card["title"], "artist": by, "thumb": card["thumb"]}}));
                    }
                    _ => {}
                }
                if items.len() >= 24 {
                    break;
                }
                continue;
            }
            if let Some(song) = parse_responsive_list_item(renderer, &Credits::default()) {
                if song["isVideo"] != json!(true) && !song["id"].as_str().unwrap_or("").is_empty() && !song["title"].as_str().unwrap_or("").is_empty() {
                    items.push(json!({"kind": "track", "track": song}));
                }
            }
            if items.len() >= 24 {
                break;
            }
        }
        if items.len() >= 3 {
            let t = js_trim(&title).to_string();
            out.push(json!({"title": if t.is_empty() { "Charts".to_string() } else { t }, "items": items}));
        }
    };
    for shelf in collect_renderers(res, "musicCarouselShelfRenderer") {
        let t = text(sget(shelf, &["header", "musicCarouselShelfBasicHeaderRenderer", "title"]));
        let rows: Vec<&Value> = shelf["contents"].as_array().map(|v| v.as_slice()).unwrap_or(&[]).iter()
            .filter_map(|n| { let a = &n["musicResponsiveListItemRenderer"]; if !a.is_null() { Some(a) } else { let b = &n["musicTwoRowItemRenderer"]; if b.is_null() { None } else { Some(b) } } })
            .filter(|v| truthy(v)).collect();
        harvest(if t.is_empty() { "Charts".into() } else { t }, rows);
    }
    for shelf in collect_renderers(res, "musicShelfRenderer") {
        let t = first_non_empty(text(&shelf["title"]), text(sget(shelf, &["header", "musicHeaderRenderer", "title"])));
        let rows: Vec<&Value> = shelf["contents"].as_array().map(|v| v.as_slice()).unwrap_or(&[]).iter()
            .map(|n| &n["musicResponsiveListItemRenderer"]).filter(|v| truthy(v)).collect();
        harvest(if t.is_empty() { "Charts".into() } else { t }, rows);
    }
    out.truncate(4);
    Value::Array(out)
}

/// The mood / genre buttons of the Explore page.
pub fn parse_moods(res: &Value) -> Value {
    let mut out: Vec<Value> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let mut section_of: Vec<(*const Value, String)> = Vec::new();
    for grid in collect_renderers(res, "gridRenderer") {
        let heading = text(&sget(o(o(grid, "header"), "gridHeaderRenderer"), &["title"]).clone());
        let heading = js_trim(&heading).to_string();
        if heading.is_empty() {
            continue;
        }
        for item in a(grid, "items").unwrap_or(&Vec::new()) {
            let b = &item["musicNavigationButtonRenderer"];
            if !b.is_null() {
                section_of.push((b as *const Value, heading.clone()));
            }
        }
    }
    for button in collect_renderers(res, "musicNavigationButtonRenderer") {
        let title = text(&button["buttonText"]);
        let endpoint = o(o(button, "clickCommand"), "browseEndpoint");
        let browse_id = s(endpoint, "browseId").filter(|x| !x.is_empty());
        let Some(browse_id) = browse_id else { continue };
        if js_trim(&title).is_empty() || seen.contains(&title) {
            continue;
        }
        seen.insert(title.clone());
        let argb = sget(button, &["solid", "leftStripeColor"]).as_f64().filter(|f| f.is_finite() && *f >= 0.0);
        let color = argb.map(|f| format!("#{:06x}", (f.trunc().rem_euclid(4294967296.0) as u64 as u32) & 0xffffff));
        let section = section_of.iter().find(|(p, _)| std::ptr::eq(*p, button)).map(|(_, h)| h.clone());
        out.push(json!({"title": js_trim(&title), "browseId": browse_id, "params": s(endpoint, "params"), "color": color, "section": section}));
    }
    Value::Array(out)
}

/// Cover art of the first `max` cards of a mood page.
pub fn parse_mood_covers(res: &Value, max: usize) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for item in collect_renderers(res, "musicTwoRowItemRenderer") {
        let url = best_thumb_url(sget(item, &["thumbnailRenderer", "musicThumbnailRenderer", "thumbnail", "thumbnails"]));
        if !url.is_empty() && !out.contains(&url) {
            out.push(url);
        }
        if out.len() >= max {
            break;
        }
    }
    out
}

fn first_header(root: &Value) -> Option<&Value> {
    HEADER_RENDERERS.iter().find_map(|n| collect_renderers(root, n).into_iter().next())
}

/// What a release or playlist page calls itself.
pub fn parse_browse_header(root: &Value) -> Option<Value> {
    let header = first_header(root)?;
    let title = text(o(header, "title"));
    if js_trim(&title).is_empty() {
        return None;
    }
    let mut lines: Vec<String> = Vec::new();
    for k in HEADER_CREDIT_LINES {
        let t = text(o(header, k));
        if !js_trim(&t).is_empty() && !lines.contains(&t) {
            lines.push(t);
        }
    }
    let subtitle = lines.join(" • ");
    let mut artist_id: Option<String> = None;
    'outer: for k in HEADER_CREDIT_LINES {
        for run in a(o(header, k), "runs").unwrap_or(&Vec::new()) {
            let browse = o(o(run, "navigationEndpoint"), "browseEndpoint");
            if let Some(id) = s(browse, "browseId").filter(|x| !x.is_empty()) {
                if page_type_of(browse).contains("ARTIST") {
                    artist_id = Some(id);
                    break 'outer;
                }
            }
        }
    }
    let thumbs = collect_renderers(header, "musicThumbnailRenderer").into_iter().next().map(|r| o(r, "thumbnail").get("thumbnails").cloned().unwrap_or(Value::Null)).unwrap_or(Value::Null);
    let mut m = json!({"title": title, "subtitle": subtitle, "thumb": best_thumb_url(&thumbs)});
    if let Some(id) = artist_id {
        m["artistId"] = json!(id);
    }
    Some(m)
}

/// The artist a release page is billed to.
pub fn page_credit(root: &Value) -> Credits {
    let Some(header) = first_header(root) else { return Credits::default() };
    let lines: Vec<&Vec<Value>> = HEADER_CREDIT_LINES.iter().map(|k| a(o(header, k), "runs")).map(|r| r.unwrap_or_else(|| { static E: Vec<Value> = Vec::new(); &E })).collect();
    let mut parts: Vec<String> = Vec::new();
    for line in &lines {
        let joined: String = line.iter().map(|r| s(r, "text").unwrap_or_default()).collect();
        parts.extend(joined.split(" • ").map(|p| js_trim(p).to_string()));
    }
    if !parts.iter().any(|p| RELEASE_WORDS.contains(&p.to_lowercase().as_str())) {
        return Credits::default();
    }
    let flat: Vec<&Value> = lines.iter().flat_map(|l| l.iter()).collect();
    let mut credits = credits_of(&flat);
    if credits.artist_name.as_deref().map_or(false, |x| !x.is_empty()) {
        return credits;
    }
    credits.artist_name = parts
        .iter()
        .find(|p| !p.is_empty() && !TYPE_WORDS.contains(&p.to_lowercase().as_str()) && !tally_re().is_match(p).unwrap_or(false) && !year_re().is_match(p).unwrap_or(false) && !duration_re().is_match(p).unwrap_or(false))
        .cloned();
    credits
}

/// Every track row anywhere in a page, first occurrence of each id.
pub fn collect_songs_deep(root: &Value) -> Vec<Value> {
    let credit = page_credit(root);
    let mut out: Vec<Value> = Vec::new();
    let mut ids: HashSet<String> = HashSet::new();
    for r in collect_renderers(root, "musicResponsiveListItemRenderer") {
        if let Some(song) = parse_responsive_list_item(r, &credit) {
            if ids.insert(song["id"].as_str().unwrap_or("").to_string()) {
                out.push(song);
            }
        }
    }
    out
}

/// A playlist page's track shelf (first page or continuation): songs deduped by id, plus the next-page token.
pub fn parse_playlist_shelf(root: &Value) -> Option<(Vec<Value>, Option<String>)> {
    let scope = {
        let c = o(root, "continuationContents");
        if c.is_object() { c } else { o(o(o(root, "contents"), "twoColumnBrowseResultsRenderer"), "secondaryContents") }
    };
    if !scope.is_object() {
        return None;
    }
    let pc = o(scope, "musicPlaylistShelfContinuation");
    let playlist_scope = if pc.is_object() { pc } else { collect_renderers(scope, "musicPlaylistShelfRenderer").into_iter().next()? };
    let credit = page_credit(root);
    let mut ids: HashSet<String> = HashSet::new();
    let songs: Vec<Value> = collect_renderers(playlist_scope, "musicResponsiveListItemRenderer")
        .into_iter()
        .filter_map(|r| parse_responsive_list_item(r, &credit))
        .filter(|t| ids.insert(t["id"].as_str().unwrap_or("").to_string()))
        .collect();
    Some((songs, continuation_token(playlist_scope)))
}

/// The next page of a long playlist.
pub fn parse_playlist_continuation(response: &Value, credit: &Credits) -> (Vec<Value>, Option<String>) {
    let c = o(o(response, "continuationContents"), "musicPlaylistShelfContinuation");
    let scope = if c.is_object() { c } else { response };
    let songs = collect_renderers(scope, "musicResponsiveListItemRenderer").into_iter().filter_map(|r| parse_responsive_list_item(r, credit)).collect();
    (songs, continuation_token(scope))
}

pub fn parse_description(root: &Value) -> Option<String> {
    let shelf = text(o(collect_renderers(root, "musicDescriptionShelfRenderer").first().copied().unwrap_or(&NULL), "description"));
    if !js_trim(&shelf).is_empty() {
        return Some(shelf);
    }
    for name in HEADER_RENDERERS.iter().chain(["musicImmersiveHeaderRenderer"].iter()) {
        let t = text(o(collect_renderers(root, name).first().copied().unwrap_or(&NULL), "description"));
        if !js_trim(&t).is_empty() {
            return Some(t);
        }
    }
    None
}

/// An album or playlist page: header, tracks, next-page token and (albums) the editorial description.
pub fn parse_release_page(response: &Value, browse_id: &str) -> Value {
    let header = parse_browse_header(response);
    let shelf = parse_playlist_shelf(response);
    let playlist = shelf.is_some() || browse_id.starts_with("VL") || browse_id.starts_with("PL");
    let header_thumb = header.as_ref().and_then(|h| h["thumb"].as_str()).unwrap_or("").to_string();
    let (songs, continuation) = match &shelf {
        Some((songs, c)) => (songs.clone(), c.clone()),
        None => (collect_songs_deep(response), continuation_token(response)),
    };
    let tracks: Vec<Value> = songs
        .into_iter()
        .map(|mut t| {
            if t["thumb"].as_str().unwrap_or("").is_empty() {
                t["thumb"] = json!(header_thumb);
            }
            t
        })
        .collect();
    json!({
        "kind": if playlist { "playlist" } else if header.is_some() { "album" } else { "other" },
        "header": header,
        "tracks": tracks,
        "continuation": continuation,
        "description": if playlist { None } else { parse_description(response) },
    })
}

fn utf16_slice(t: &str, n: usize) -> String {
    let u: Vec<u16> = t.encode_utf16().take(n).collect();
    String::from_utf16_lossy(&u)
}

pub fn parse_podcast_episodes(root: &Value, show_title: &str, show_author: &str, show_thumb: &str) -> (Vec<Value>, Option<String>) {
    let mut episodes = Vec::new();
    for r in collect_renderers(root, "musicMultiRowListItemRenderer") {
        let video_id = s(o(o(r, "onTap"), "watchEndpoint"), "videoId").filter(|x| !x.is_empty());
        let title = text(o(r, "title"));
        let Some(video_id) = video_id else { continue };
        if js_trim(&title).is_empty() {
            continue;
        }
        let subtitle = text(o(r, "subtitle"));
        let description = text(o(r, "description"));
        let thumb = first_non_empty(best_thumb_url(row_thumbnails(r)), show_thumb.to_string());
        let mut m = json!({
            "id": video_id, "title": title, "artist": first_non_empty(show_author.to_string(), show_title.to_string()),
            "album": show_title, "thumb": thumb, "duration": 0, "episode": true,
        });
        if !subtitle.is_empty() {
            m["published"] = json!(js_trim(subtitle.split(" • ").last().unwrap_or("")));
        }
        if !description.is_empty() {
            m["description"] = json!(utf16_slice(&description, 500));
        }
        episodes.push(m);
    }
    (episodes, continuation_token(root))
}

pub fn parse_podcast_page(response: &Value, id: &str) -> Value {
    let header = parse_browse_header(response);
    let g = |k: &str, d: &str| header.as_ref().and_then(|h| h[k].as_str()).unwrap_or(d).to_string();
    let (title, author, thumb) = (g("title", "Podcast"), g("subtitle", ""), g("thumb", ""));
    let (episodes, continuation) = parse_podcast_episodes(response, &title, &author, &thumb);
    json!({"id": id, "title": title, "author": author, "thumb": thumb, "description": parse_description(response), "episodes": episodes, "continuation": continuation})
}

/// The Podcasts page's shelves of shows and episodes.
pub fn parse_podcast_shelves(res: &Value) -> Value {
    let mut out: Vec<Value> = Vec::new();
    for carousel in collect_renderers(res, "musicCarouselShelfRenderer") {
        let title = js_trim(&text(o(o(o(carousel, "header"), "musicCarouselShelfBasicHeaderRenderer"), "title"))).to_string();
        let mut shows: Vec<Value> = Vec::new();
        let mut episodes: Vec<Value> = Vec::new();
        for item in a(carousel, "contents").unwrap_or(&Vec::new()) {
            let card = o(item, "musicTwoRowItemRenderer");
            let id = s(o(o(card, "navigationEndpoint"), "browseEndpoint"), "browseId");
            let ctitle = text(o(card, "title"));
            if let Some(id) = id {
                if id.starts_with("MPSP") && !js_trim(&ctitle).is_empty() {
                    let thumbs = sget(card, &["thumbnailRenderer", "musicThumbnailRenderer", "thumbnail", "thumbnails"]);
                    shows.push(json!({"id": id, "title": ctitle, "author": text(o(card, "subtitle")), "thumb": best_thumb_url(thumbs)}));
                }
            }
            let row = o(item, "musicMultiRowListItemRenderer");
            if !row.is_object() {
                continue;
            }
            let show_title = first_non_empty(text(o(row, "secondTitle")), "Podcast".into());
            let (eps, _) = parse_podcast_episodes(item, &show_title, "", "");
            let printed = text(sget(row, &["playbackProgress", "musicPlaybackProgressRenderer", "durationText"]));
            let printed = printed.split('•').last().unwrap_or("").to_string();
            if let Some(mut episode) = eps.into_iter().next() {
                let t = js_trim(&printed).to_string();
                let caps = spoken_length().captures(&t).ok().flatten();
                let g = |i: usize| caps.as_ref().and_then(|c| c.get(i)).map_or(0.0, |m| m.as_str().parse::<f64>().unwrap_or(0.0));
                episode["duration"] = json!(g(1) * 3600.0 + g(2) * 60.0 + g(3));
                episodes.push(episode);
            }
        }
        if !title.is_empty() && (!shows.is_empty() || !episodes.is_empty()) {
            out.push(json!({"title": title, "shows": shows, "episodes": episodes}));
        }
    }
    Value::Array(out)
}

// =====================================================================================================
// two-row cards, mood page, artist page, remote playlist, queue credits, radio (ytm.ts 975-1342)
// =====================================================================================================
fn first_run_text(node: &Value) -> Option<String> {
    let runs = node.get("runs")?.as_array()?;
    runs.first().map(|r| s(r, "text")).unwrap_or(None)
}

/// JS `parseInt(x, 10)`: leading whitespace, optional sign, digits; NaN when none.
fn js_parse_int(t: &str) -> Option<i64> {
    let t = t.trim_start_matches(|c: char| c.is_whitespace() || c == '\u{feff}');
    let (neg, rest) = match t.strip_prefix('-') { Some(r) => (true, r), None => (false, t.strip_prefix('+').unwrap_or(t)) };
    let digits: String = rest.chars().take_while(|c| c.is_ascii_digit()).collect();
    if digits.is_empty() {
        return None;
    }
    let n = digits.parse::<i64>().unwrap_or(i64::MAX);
    Some(if neg { -n } else { n })
}

/// "3:43" / "1:02:33" → seconds; 0 when it isn't a clock.
fn clock_seconds(v: &str) -> i64 {
    let parts: Vec<Option<i64>> = js_trim(v).split(':').map(js_parse_int).collect();
    if parts.len() >= 2 && parts.iter().all(|p| p.is_some()) {
        parts.iter().fold(0, |acc, p| acc * 60 + p.unwrap())
    } else {
        0
    }
}

/// Home/carousel cards: `(item, browseId)`.
fn parse_two_row_item(renderer: &Value) -> Option<(Value, Option<String>)> {
    if !renderer.is_object() {
        return None;
    }
    let title = text(o(renderer, "title"));
    if js_trim(&title).is_empty() {
        return None;
    }
    let endpoint = o(renderer, "navigationEndpoint");
    let raw_browse = s(o(endpoint, "browseEndpoint"), "browseId").filter(|x| !x.is_empty());
    let video_id = s(o(endpoint, "watchEndpoint"), "videoId").or_else(|| raw_browse.as_ref().filter(|x| x.starts_with("MPED")).map(|x| x["MPED".len()..].to_string()));
    let browse_id = raw_browse.filter(|x| !x.starts_with("MPED"));
    let thumbnails = o(o(o(renderer, "thumbnailRenderer"), "musicThumbnailRenderer"), "thumbnail").get("thumbnails").unwrap_or(&NULL);
    let subtitle = text(o(renderer, "subtitle"));
    if browse_id.is_none() && video_id.as_deref().map_or(false, |v| !v.is_empty()) && is_not_square(thumbnails) {
        return None;
    }
    if browse_id.is_some() && (video_word().is_match(&title).unwrap_or(false) || video_word().is_match(&subtitle).unwrap_or(false)) {
        return None;
    }
    let thumb = best_thumb_url(thumbnails);
    let item = match (&browse_id, &video_id) {
        (Some(id), _) if id.starts_with("UC") => json!({"kind": "artist", "artist": {"id": id, "name": title, "thumb": thumb, "subtitle": subtitle}}),
        (Some(id), _) if id.starts_with("MPREb") => json!({"kind": "album", "album": {"id": id, "title": title, "artist": subtitle, "thumb": thumb}}),
        (Some(id), _) => json!({"kind": "playlist", "playlist": {"id": id, "title": title, "thumb": thumb, "subtitle": subtitle}}),
        (None, Some(v)) if !v.is_empty() => {
            json!({"kind": "track", "track": {"id": v, "title": title, "artist": if subtitle.is_empty() { "Unknown artist".to_string() } else { subtitle.clone() }, "duration": 0, "thumb": thumb}})
        }
        _ => return None,
    };
    Some((item, browse_id))
}

fn tab0_sections(res: &Value) -> &[Value] {
    let tabs = a(o(o(res, "contents"), "singleColumnBrowseResultsRenderer"), "tabs");
    let first = tabs.and_then(|t| t.first()).unwrap_or(&NULL);
    a(o(o(o(first, "tabRenderer"), "content"), "sectionListRenderer"), "contents").map(|v| v.as_slice()).unwrap_or(&[])
}

/// A Home feed page (first page or a continuation): its carousel shelves and the next-page token. Music only — a video
/// upload is the version mismatch that breaks sync, so rows keep to songs, albums, artists and playlists; a shelf needs
/// at least 3 cards, at most 24 are kept. Raw-JSON replacement for the youtubei.js node walk `getHome` used.
pub fn parse_home_page(res: &Value) -> Value {
    let continued = a(o(o(res, "continuationContents"), "sectionListContinuation"), "contents");
    let sections: &[Value] = continued.map(|v| v.as_slice()).unwrap_or_else(|| tab0_sections(res));
    let mut shelves: Vec<Value> = Vec::new();
    for section in sections {
        let (carousel, head_key) = if truthy(o(section, "musicCarouselShelfRenderer")) {
            (o(section, "musicCarouselShelfRenderer"), "musicCarouselShelfBasicHeaderRenderer")
        } else if truthy(o(section, "musicImmersiveCarouselShelfRenderer")) {
            (o(section, "musicImmersiveCarouselShelfRenderer"), "musicImmersiveCarouselShelfBasicHeaderRenderer")
        } else {
            continue;
        };
        let t = js_trim(&text(o(o(carousel, "header"), head_key).get("title").unwrap_or(&NULL))).to_string();
        let mut items: Vec<Value> = Vec::new();
        for card in a(carousel, "contents").map(|v| v.as_slice()).unwrap_or(&[]) {
            if truthy(o(card, "musicResponsiveListItemRenderer")) {
                if let Some(song) = parse_responsive_list_item(o(card, "musicResponsiveListItemRenderer"), &Credits::default()) {
                    if song["isVideo"] != json!(true) {
                        items.push(json!({"kind": "track", "track": song}));
                    }
                }
            } else if let Some((item, _)) = parse_two_row_item(o(card, "musicTwoRowItemRenderer")) {
                items.push(item);
            }
            if items.len() >= 24 {
                break;
            }
        }
        if items.len() >= 3 {
            shelves.push(json!({"title": if t.is_empty() { "For you".to_string() } else { t }, "items": items}));
        }
    }
    let next = collect_renderers(res, "nextContinuationData").first().and_then(|l| s(l, "continuation"));
    json!({"shelves": shelves, "continuation": next})
}

/// A moods & genres category page: its title and shelves in order.
pub fn parse_mood_page(res: &Value) -> Value {
    let title = js_trim(&text(o(o(o(res, "header"), "musicHeaderRenderer"), "title"))).to_string();
    let mut shelves: Vec<Value> = Vec::new();
    for section in tab0_sections(res) {
        let carousel = o(section, "musicCarouselShelfRenderer");
        let grid = o(section, "gridRenderer");
        let list = o(section, "musicShelfRenderer");
        let heading_node = if carousel.is_object() {
            o(o(o(carousel, "header"), "musicCarouselShelfBasicHeaderRenderer"), "title")
        } else if grid.is_object() {
            o(o(o(grid, "header"), "gridHeaderRenderer"), "title")
        } else {
            o(list, "title")
        };
        let heading = js_trim(&text(heading_node)).to_string();
        let mut items: Vec<Value> = Vec::new();
        for row in a(list, "contents").map(|v| v.as_slice()).unwrap_or(&[]) {
            if let Some(song) = parse_responsive_list_item(o(row, "musicResponsiveListItemRenderer"), &Credits::default()) {
                items.push(json!({"kind": "track", "track": song}));
            }
        }
        let cards = if carousel.is_object() { a(carousel, "contents") } else { a(grid, "items") };
        for card in cards.map(|v| v.as_slice()).unwrap_or(&[]) {
            if let Some((item, _)) = parse_two_row_item(o(card, "musicTwoRowItemRenderer")) {
                items.push(item);
            }
        }
        if !heading.is_empty() && !items.is_empty() {
            shelves.push(json!({"title": heading, "items": items}));
        }
    }
    json!({"title": title, "shelves": shelves})
}

fn artist_header_piece(header: &Value) -> &Value {
    let i = o(header, "musicImmersiveHeaderRenderer");
    if i.is_object() { i } else { o(header, "musicVisualHeaderRenderer") }
}

fn artist_thumbnail(header: &Value) -> String {
    if !header.is_object() {
        return String::new();
    }
    let immersive = o(header, "musicImmersiveHeaderRenderer");
    let visual = o(header, "musicVisualHeaderRenderer");
    let candidates = [
        o(o(immersive, "thumbnail"), "musicThumbnailRenderer"),
        o(o(visual, "foregroundThumbnail"), "musicThumbnailRenderer"),
        o(o(visual, "thumbnail"), "musicThumbnailRenderer"),
    ];
    let renderer = candidates.iter().find(|c| c.is_object()).copied().or_else(|| collect_renderers(header, "musicThumbnailRenderer").into_iter().next()).unwrap_or(&NULL);
    best_thumb_url(o(renderer, "thumbnail").get("thumbnails").unwrap_or(&NULL))
}

fn artist_name_of(header: &Value) -> Option<String> {
    let name = text(o(artist_header_piece(header), "title"));
    if js_trim(&name).is_empty() { None } else { Some(name) }
}

fn subscriber_count(header: &Value) -> Option<String> {
    let immersive = o(header, "musicImmersiveHeaderRenderer");
    if !immersive.is_object() {
        return None;
    }
    let b2 = o(o(immersive, "subscriptionButton2"), "subscribeButtonRenderer");
    let b1 = o(o(immersive, "subscriptionButton"), "subscribeButtonRenderer");
    [text(o(b2, "subscriberCountWithSubscribeText")), text(o(b1, "longSubscriberCountText")), text(o(b1, "shortSubscriberCountText"))]
        .iter()
        .map(|t| js_trim(t).to_string())
        .find(|t| !t.is_empty())
}

/// Artist landing page: top songs plus section carousels.
pub fn parse_artist_page(response: &Value) -> Value {
    let header = response.get("header").filter(|h| !h.is_null()).unwrap_or(&NULL);
    let credit = Credits { artist_name: artist_name_of(header), ..Credits::default() };
    let mut songs: Vec<Value> = Vec::new();
    let mut shelves: Vec<Value> = Vec::new();
    for section in tab0_sections(response) {
        let shelf = o(section, "musicShelfRenderer");
        if shelf.is_object() {
            for row in a(shelf, "contents").map(|v| v.as_slice()).unwrap_or(&[]) {
                if let Some(song) = parse_responsive_list_item(o(row, "musicResponsiveListItemRenderer"), &credit) {
                    if !songs.iter().any(|x| x["id"] == song["id"]) {
                        songs.push(song);
                    }
                }
            }
        }
        let carousel = o(section, "musicCarouselShelfRenderer");
        if carousel.is_object() {
            let title = text(o(o(o(carousel, "header"), "musicCarouselShelfBasicHeaderRenderer"), "title"));
            if video_word().is_match(&title).unwrap_or(false) {
                continue;
            }
            let mut items: Vec<Value> = Vec::new();
            for card in a(carousel, "contents").map(|v| v.as_slice()).unwrap_or(&[]) {
                if let Some((item, Some(_))) = parse_two_row_item(o(card, "musicTwoRowItemRenderer")) {
                    items.push(item);
                }
            }
            if !js_trim(&title).is_empty() && !items.is_empty() {
                shelves.push(json!({"title": title, "items": items}));
            }
        }
    }
    json!({
        "name": artist_name_of(header),
        "thumb": artist_thumbnail(header),
        "description": parse_description(response),
        "subscriberCount": subscriber_count(header),
        "monthlyListeners": first_run_text(o(o(header, "musicImmersiveHeaderRenderer"), "monthlyListenerCount")),
        "songs": songs,
        "shelves": shelves,
    })
}

fn facepile_name(header: &Value) -> Option<String> {
    let name = o(o(header, "facepile"), "avatarStackViewModel").get("text")?.get("content")?.as_str()?;
    let t = js_trim(name);
    if t.is_empty() { None } else { Some(t.to_string()) }
}

re!(view_re, r"(?i)view");

/// A remote (YouTube) playlist page's header + track list. `more_tracks` are later pages' tracks.
pub fn parse_remote_playlist_page(response: &Value, more_tracks: &[Value]) -> Value {
    let header = first_header(response).unwrap_or(&NULL);
    let shelf = parse_playlist_shelf(response);
    let page_thumb = collect_renderers(header, "musicThumbnailRenderer").into_iter().next().map(|r| best_thumb_url(o(r, "thumbnail").get("thumbnails").unwrap_or(&NULL))).unwrap_or_default();
    let mut seen: HashSet<String> = HashSet::new();
    let base = match shelf { Some((songs, _)) => songs, None => collect_songs_deep(response) };
    let tracks: Vec<Value> = base
        .into_iter()
        .chain(more_tracks.iter().cloned())
        .filter(|t| seen.insert(t["id"].as_str().map(String::from).unwrap_or_else(|| t["id"].to_string())))
        .map(|mut t| {
            let has = t["thumb"].as_str().map_or(false, |x| !x.is_empty());
            if !has {
                t["thumb"] = json!(page_thumb);
            }
            t
        })
        .collect();
    let parts: Vec<String> = HEADER_CREDIT_LINES.iter().flat_map(|k| text(o(header, k)).split('•').map(|p| js_trim(p).to_string()).collect::<Vec<_>>()).filter(|p| !p.is_empty()).collect();
    let year = parts.iter().rev().find(|p| year_re().is_match(p).unwrap_or(false)).cloned();
    let kind = parts.iter().find(|p| p.to_lowercase() == "playlist").cloned().unwrap_or_else(|| "Playlist".into());
    let mut credit = parts.iter().filter(|p| Some(*p) != year.as_ref() && p.to_lowercase() != "playlist").cloned().collect::<Vec<_>>().join(", ");
    if let Some(curator) = facepile_name(header) {
        if !credit.to_lowercase().contains(&curator.to_lowercase()) {
            credit = if credit.is_empty() { curator } else { format!("{curator}, {credit}") };
        }
    }
    let views = text(o(header, "secondSubtitle")).split('•').map(|p| js_trim(p).to_string()).find(|p| view_re().is_match(p).unwrap_or(false));
    if let Some(v) = views {
        if !credit.to_lowercase().contains(&v.to_lowercase()) {
            credit = if credit.is_empty() { v } else { format!("{credit}, {v}") };
        }
    }
    let count = if tracks.is_empty() { String::new() } else { format!("{} {}", tracks.len(), if tracks.len() == 1 { "track" } else { "tracks" }) };
    let meta = [Some(kind), year, Some(count)].into_iter().flatten().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(" • ").to_uppercase();
    let title = text(o(header, "title"));
    json!({"title": if title.is_empty() { "Playlist".to_string() } else { title }, "credit": credit, "meta": meta, "thumb": page_thumb, "tracks": tracks})
}

/// One track's credits off its own row of the watch queue.
pub fn parse_queue_credits(response: &Value, video_id: &str) -> Value {
    let Some(row) = collect_renderers(response, "playlistPanelVideoRenderer").into_iter().find(|r| s(r, "videoId").as_deref() == Some(video_id)) else { return Value::Null };
    let runs: Vec<&Value> = a(o(row, "longBylineText"), "runs").map(|v| v.iter().collect()).unwrap_or_default();
    let byline: Vec<String> = runs.iter().map(|r| s(r, "text").unwrap_or_default()).collect();
    let first_bullet = byline.iter().position(|t| t.contains('•'));
    let artist = js_trim(&match first_bullet { None => byline.concat(), Some(i) => byline[..i].concat() }).to_string();
    let credits = credits_of(&runs);
    let album = match credits.album_name {
        Some(n) => Some(n),
        None => first_bullet.and_then(|i| {
            byline[i + 1..].concat().split('•').map(|p| js_trim(p).to_string()).find(|p| !p.is_empty() && !year_re().is_match(p).unwrap_or(false) && !tally_re().is_match(p).unwrap_or(false))
        }),
    };
    let mut m = Map::new();
    m.insert("artist".into(), json!(artist));
    if let Some(al) = album.filter(|x| !x.is_empty()) {
        m.insert("album".into(), json!(al));
    }
    m.insert("durationSec".into(), json!(clock_seconds(&text(o(row, "lengthText")))));
    Value::Object(m)
}

fn byline_artist(runs: &[&Value]) -> String {
    let byline: Vec<String> = runs.iter().map(|r| s(r, "text").unwrap_or_default()).collect();
    let fb = byline.iter().position(|t| t.contains('•'));
    js_trim(&match fb { None => byline.concat(), Some(i) => byline[..i].concat() }).to_string()
}

fn radio_row(row: &Value) -> Option<Value> {
    let video_id = s(row, "videoId").or_else(|| s(o(o(row, "navigationEndpoint"), "watchEndpoint"), "videoId")).filter(|x| !x.is_empty())?;
    let title = js_trim(&text(o(row, "title"))).to_string();
    if title.is_empty() {
        return None;
    }
    let runs: Vec<&Value> = a(o(row, "longBylineText"), "runs").map(|v| v.iter().collect()).unwrap_or_default();
    let credits = credits_of(&runs);
    let thumbnails = o(row, "thumbnail").get("thumbnails").unwrap_or(&NULL);
    let by = byline_artist(&runs);
    let artist = if !by.is_empty() { by } else { credits.artist_name.clone().filter(|x| !x.is_empty()).unwrap_or_else(|| "Unknown artist".into()) };
    let mut m = Map::new();
    m.insert("id".into(), json!(video_id));
    m.insert("title".into(), json!(title));
    m.insert("artist".into(), json!(artist));
    put(&mut m, "artistId", credits.artist_id);
    put(&mut m, "album", credits.album_name);
    put(&mut m, "albumId", credits.album_id);
    m.insert("duration".into(), json!(clock_seconds(&text(o(row, "lengthText")))));
    m.insert("thumb".into(), json!(best_thumb_url(thumbnails)));
    if has_explicit_badge(row.get("badges").unwrap_or(&NULL)) {
        m.insert("explicit".into(), json!(true));
    }
    m.insert("videoType".into(), json!(radio_video_type(row, thumbnails)));
    Some(Value::Object(m))
}

fn queue_panel(response: &Value) -> &Value {
    let cont = o(o(response, "continuationContents"), "playlistPanelContinuation");
    if cont.is_object() { cont } else { collect_renderers(response, "playlistPanelRenderer").into_iter().next().unwrap_or(&NULL) }
}

/// The row an entry of a queue panel stands for: the song side of a song/video pair.
fn queue_row(item: &Value) -> &Value {
    let mut row = o(item, "playlistPanelVideoRenderer");
    let wrapper = o(item, "playlistPanelVideoWrapperRenderer");
    if wrapper.is_object() {
        let mut sides: Vec<&Value> = vec![o(o(wrapper, "primaryRenderer"), "playlistPanelVideoRenderer")];
        for c in a(wrapper, "counterpart").map(|v| v.as_slice()).unwrap_or(&[]) {
            sides.push(o(o(c, "counterpartRenderer"), "playlistPanelVideoRenderer"));
        }
        sides.retain(|x| x.is_object());
        row = sides.iter().find(|side| radio_row(side).map_or(false, |t| t["videoType"] == "song")).or(sides.first()).copied().unwrap_or(&NULL);
    }
    row
}

fn queue_next(panel: &Value) -> Option<String> {
    let cont = a(panel, "continuations").and_then(|v| v.first()).unwrap_or(&NULL);
    s(o(cont, "nextRadioContinuationData"), "continuation").or_else(|| s(o(cont, "nextContinuationData"), "continuation"))
}

/// One page of a song's radio (first page or continuation).
pub fn parse_radio_page(response: &Value, seed_id: &str) -> Value {
    let panel = queue_panel(response);
    let mut tracks: Vec<Value> = Vec::new();
    let mut seed: Value = Value::Null;
    for item in a(panel, "contents").map(|v| v.as_slice()).unwrap_or(&[]) {
        let row = queue_row(item);
        if !row.is_object() || o(row, "unplayableText").is_object() {
            continue;
        }
        let Some(track) = radio_row(row) else { continue };
        if row.get("selected") == Some(&json!(true)) || track["id"].as_str() == Some(seed_id) {
            if seed.is_null() {
                let mut m = Map::new();
                m.insert("artist".into(), track["artist"].clone());
                if let Some(id) = track.get("artistId") {
                    m.insert("artistId".into(), id.clone());
                }
                seed = Value::Object(m);
            }
            continue;
        }
        tracks.push(track);
    }
    let mut m = Map::new();
    m.insert("tracks".into(), json!(tracks));
    m.insert("next".into(), opt_str(queue_next(panel)));
    m.insert("seed".into(), seed);
    Value::Object(m)
}

/// One page of a pasted Mix: `{title, tracks, next}`. Unlike the radio, the first (selected) song stays in.
pub fn parse_mix_page(response: &Value) -> Value {
    let panel = queue_panel(response);
    let tracks: Vec<Value> = a(panel, "contents")
        .map(|v| v.as_slice())
        .unwrap_or(&[])
        .iter()
        .map(queue_row)
        .filter(|row| row.is_object() && !o(row, "unplayableText").is_object())
        .filter_map(radio_row)
        .collect();
    let title = panel.get("title").and_then(Value::as_str).map(str::to_string).unwrap_or_else(|| js_trim(&text(o(panel, "titleText"))).to_string());
    let mut m = Map::new();
    m.insert("title".into(), json!(title));
    m.insert("tracks".into(), json!(tracks));
    m.insert("next".into(), opt_str(queue_next(panel)));
    Value::Object(m)
}

/// "Single • Lana Del Rey • 2023" → an album card.
pub fn browse_to_album(item: &Value) -> Value {
    let sub = item["subtitle"].as_str().unwrap_or("");
    let parts: Vec<String> = sub.split('•').map(|p| js_trim(p).to_string()).collect();
    let year = parts.iter().find(|p| year_re().is_match(p).unwrap_or(false)).cloned();
    let credit: Vec<&String> = parts.iter().filter(|p| Some(*p) != year.as_ref() && !RELEASE_WORDS.contains(&p.to_lowercase().as_str()) && p.to_lowercase() != "playlist").collect();
    let joined = credit.iter().map(|x| x.as_str()).collect::<Vec<_>>().join(", ");
    let mut m = Map::new();
    m.insert("id".into(), item["browseId"].clone());
    m.insert("title".into(), item["title"].clone());
    m.insert("artist".into(), json!(if joined.is_empty() { "Unknown artist".to_string() } else { joined }));
    if let Some(y) = year {
        m.insert("year".into(), json!(y));
    }
    m.insert("thumb".into(), item["thumb"].clone());
    Value::Object(m)
}

pub fn browse_to_artist(item: &Value) -> Value {
    json!({"id": item["browseId"], "name": item["title"], "thumb": item["thumb"], "subtitle": item["subtitle"]})
}

fn opt_str(v: Option<String>) -> Value {
    v.map(Value::String).unwrap_or(Value::Null)
}

/// The signed-in library's playlists page (first page or continuation): `{items, next}`.
pub fn parse_library_playlists(response: &Value) -> Value {
    let mut items: Vec<Value> = Vec::new();
    let rows = collect_renderers(response, "musicTwoRowItemRenderer").into_iter().chain(collect_renderers(response, "musicResponsiveListItemRenderer"));
    for row in rows {
        let Some(id) = s(o(o(row, "navigationEndpoint"), "browseEndpoint"), "browseId").and_then(|b| b.strip_prefix("VL").map(str::to_string)) else { continue };
        let col = |i: usize| text(o(o(a(row, "flexColumns").and_then(|c| c.get(i)).unwrap_or(&NULL), "musicResponsiveListItemFlexColumnRenderer"), "text"));
        let pick = |key: &str, i: usize| { let t = text(o(row, key)); if t.is_empty() { col(i) } else { t } };
        let title = js_trim(&pick("title", 0)).to_string();
        if title.is_empty() {
            continue;
        }
        let holder = if row.get("thumbnailRenderer").is_some() { "thumbnailRenderer" } else { "thumbnail" };
        let thumbs = o(o(o(row, holder), "musicThumbnailRenderer"), "thumbnail").get("thumbnails").unwrap_or(&NULL);
        items.push(json!({"id": id, "title": title, "subtitle": pick("subtitle", 1), "thumb": best_thumb_url(thumbs)}));
    }
    json!({"items": items, "next": continuation_token(response)})
}

/// `account/account_menu`: `{name}` of the signed-in account, or null when nobody is.
pub fn parse_account(response: &Value) -> Value {
    let header = collect_renderers(response, "activeAccountHeaderRenderer").into_iter().next().unwrap_or(&NULL);
    let name = js_trim(&text(o(header, "accountName"))).to_string();
    if name.is_empty() { Value::Null } else { json!({"name": name}) }
}

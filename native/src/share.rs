//! Pure parts of `src/lib/ytLink.ts`, `playlistShare.ts`, `importSongs.ts` and `moodMix.ts`, golden-tested against the
//! original (tests/golden_share.rs). JS semantics kept: `\s`, `trim`, UTF-16 lengths and slices, `Number()`, `Math.round`.

use crate::jsutil::{js_trim, js_trim_start, JS_S};
use crate::matching::{artist_key, recording_key};
use regex::Regex;
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};

const MAX_IMPORT: usize = 5000;

macro_rules! re {
    ($pattern:expr) => {{
        static R: std::sync::OnceLock<Regex> = std::sync::OnceLock::new();
        R.get_or_init(|| Regex::new(&$pattern).expect("regex"))
    }};
}

fn len16(s: &str) -> usize {
    s.encode_utf16().count()
}

/// `s.slice(0, max)` in UTF-16 units; a surrogate pair cut in half is dropped whole.
fn take16(s: &str, max: usize) -> String {
    let mut n = 0;
    s.chars().take_while(|c| { n += c.len_utf16(); n <= max }).collect()
}

/// JavaScript's `Number(string)`; None = NaN.
pub(crate) fn js_number(s: &str) -> Option<f64> {
    let t = js_trim(s);
    if t.is_empty() {
        return Some(0.0);
    }
    for (prefix, radix) in [("0x", 16), ("0X", 16), ("0o", 8), ("0O", 8), ("0b", 2), ("0B", 2)] {
        if let Some(d) = t.strip_prefix(prefix) {
            if d.is_empty() || !d.chars().all(|c| c.is_digit(radix)) {
                return None;
            }
            return Some(d.chars().fold(0.0, |a, c| a * radix as f64 + c.to_digit(radix).unwrap() as f64));
        }
    }
    match t {
        "Infinity" | "+Infinity" => Some(f64::INFINITY),
        "-Infinity" => Some(f64::NEG_INFINITY),
        _ if t.chars().all(|c| c.is_ascii_digit() || "+-.eE".contains(c)) => t.parse().ok(),
        _ => None,
    }
}

fn seconds(d: f64) -> i64 {
    if d.is_finite() && d > 0.0 && d < 86_400.0 { (d + 0.5).floor() as i64 } else { 0 }
}

fn video_id_ok(s: &str) -> bool {
    s.len() == 11 && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

/* ---- ytLink.ts ---- */

pub fn parse_youtube_link(raw: &str) -> Value {
    let text = js_trim(raw);
    if text.is_empty() || len16(text) > 600 || text.chars().any(crate::jsutil::is_js_space) {
        return Value::Null;
    }
    if !re!(r"^(?i-u:(?:https?://)?(?:[a-z0-9-]+\.)+[a-z]{2,}(?:[/?#]|$))").is_match(text) {
        return Value::Null;
    }
    let full = if re!(r"^(?i-u:https?://)").is_match(text) { text.to_string() } else { format!("https://{text}") };
    let Ok(url) = url::Url::parse(&full) else { return Value::Null };
    if url.scheme() != "https" && url.scheme() != "http" {
        return Value::Null;
    }
    let host = url.host_str().unwrap_or("");
    let parts: Vec<&str> = url.path().split('/').filter(|p| !p.is_empty()).collect();
    let video = |id: Option<&str>| id.filter(|i| video_id_ok(i)).map(|i| json!({"kind": "video", "videoId": i}));
    let query = |k: &str| url.query_pairs().find(|(n, _)| n == k).map(|(_, v)| v.into_owned());

    if re!(r"^(?i-u:(?:www\.)?youtu\.be)$").is_match(host) {
        return video(parts.first().copied()).unwrap_or(Value::Null);
    }
    if !re!(r"^(?i-u:(?:www\.|m\.|music\.)?youtube(?:-nocookie)?\.com)$").is_match(host) {
        return Value::Null;
    }
    let first = parts.first().map(|p| p.to_lowercase());
    let first = first.as_deref();
    if first == Some("watch") || parts.is_empty() {
        if let Some(v) = video(query("v").as_deref()) {
            return v;
        }
    } else if matches!(first, Some("shorts" | "embed" | "live" | "v")) {
        if let Some(v) = video(parts.get(1).copied()) {
            return v;
        }
    }
    let list = query("list").filter(|l| (10..=80).contains(&l.len()) && l.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-'));
    match list {
        Some(l) if matches!(first, Some("playlist" | "watch")) => json!({"kind": "playlist", "listId": l}),
        _ => Value::Null,
    }
}

/* ---- playlistShare.ts ---- */

fn str_of<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(Value::as_str).unwrap_or("")
}

fn shareable(tracks: &[Value]) -> impl Iterator<Item = &Value> {
    tracks.iter().filter(|t| video_id_ok(str_of(t, "id")))
}

/// `t.duration` when truthy, rounded.
fn rounded_duration(t: &Value) -> Option<i64> {
    t.get("duration").and_then(Value::as_f64).filter(|d| *d != 0.0).map(|d| (d + 0.5).floor() as i64)
}

pub fn playlist_to_json(name: &str, tracks: &[Value]) -> String {
    let rows: Vec<Value> = shareable(tracks)
        .map(|t| {
            let mut o = Map::new();
            for k in ["id", "title", "artist"] {
                o.insert(k.into(), json!(str_of(t, k)));
            }
            if !str_of(t, "album").is_empty() {
                o.insert("album".into(), json!(str_of(t, "album")));
            }
            if let Some(d) = rounded_duration(t) {
                o.insert("duration".into(), json!(d));
            }
            Value::Object(o)
        })
        .collect();
    serde_json::to_string_pretty(&json!({"format": "bytune-playlist", "version": 1, "name": name, "tracks": rows})).unwrap_or_default()
}

pub fn playlist_to_m3u8(name: &str, tracks: &[Value]) -> String {
    let clean = |s: &str| js_trim(&re!(r"[\r\n]+").replace_all(s, " ")).to_string();
    let mut out = format!("#EXTM3U\n#PLAYLIST:{}\n", clean(name));
    for t in shareable(tracks) {
        let d = rounded_duration(t).unwrap_or(-1);
        out += &format!("#EXTINF:{d},{} - {}\n", clean(str_of(t, "artist")), clean(str_of(t, "title")));
        out += &format!("https://music.youtube.com/watch?v={}\n", str_of(t, "id"));
    }
    out
}

fn track_from(id: &str, title: &str, artist: &str, duration: f64, album: Option<String>) -> Value {
    let or = |s: &str, d: &str| { let c = take16(s, 300); if c.is_empty() { d.to_string() } else { c } };
    let mut o = json!({
        "id": id,
        "title": or(title, "Unknown title"),
        "artist": or(artist, "Unknown artist"),
        "duration": seconds(duration),
        "thumb": format!("https://i.ytimg.com/vi/{id}/hqdefault.jpg"),
    });
    if let Some(a) = album {
        o["album"] = json!(a);
    }
    o
}

pub fn parse_playlist_file(text: &str, fallback: &str) -> Value {
    let body = text.strip_prefix('\u{FEFF}').unwrap_or(text);
    let mut tracks: Vec<Value> = Vec::new();
    let mut skipped = 0usize;
    let result = |name: String, tracks: Vec<Value>, skipped: usize| json!({"name": name, "tracks": tracks, "skipped": skipped});
    if js_trim_start(body).starts_with('{') {
        // JSON.parse accepts only JSON whitespace around the document, as serde does.
        let Ok(doc) = serde_json::from_str::<Value>(body) else { return result(fallback.into(), tracks, 0) };
        let empty = Vec::new();
        let rows = match (doc.get("format").and_then(Value::as_str), doc.get("tracks").and_then(Value::as_array)) {
            (Some("bytune-playlist"), Some(r)) => r,
            _ => &empty,
        };
        let text_of = |r: &Value, k: &str| take16(str_of(r, k), 300);
        for r in rows {
            let id = text_of(r, "id");
            if !video_id_ok(&id) || tracks.len() >= MAX_IMPORT {
                skipped += 1;
                continue;
            }
            let duration = match r.get("duration") {
                Some(Value::Number(n)) => n.as_f64().unwrap_or(0.0),
                Some(Value::String(s)) => js_number(s).unwrap_or(0.0),
                Some(Value::Bool(true)) => 1.0,
                _ => 0.0,
            };
            let album = Some(text_of(r, "album")).filter(|a| !a.is_empty());
            tracks.push(track_from(&id, &text_of(r, "title"), &text_of(r, "artist"), duration, album));
        }
        let name = js_trim(str_of(&doc, "name"));
        let name = if name.is_empty() { fallback.to_string() } else { take16(name, 200) };
        return result(name, tracks, skipped);
    }
    let mut name = fallback.to_string();
    let mut pending: Option<(String, String, f64)> = None;
    for raw in body.split('\n') {
        let line = js_trim(raw);
        if line.is_empty() {
            continue;
        }
        if let Some(rest) = line.strip_prefix("#PLAYLIST:") {
            let n = take16(js_trim(rest), 200);
            if !n.is_empty() {
                name = n;
            }
        } else if line.starts_with("#EXTINF:") {
            let m = re!("^#EXTINF:(-?[0-9]+)[^,]*,([^\n\r\u{2028}\u{2029}]*)$").captures(line);
            let info = m.as_ref().map_or("", |m| m.get(2).unwrap().as_str());
            let duration = m.as_ref().and_then(|m| js_number(&m[1])).unwrap_or(0.0);
            pending = Some(match info.find(" - ").filter(|d| *d > 0) {
                Some(d) => (js_trim(&info[d + 3..]).into(), js_trim(&info[..d]).into(), duration),
                None => (js_trim(info).into(), String::new(), duration),
            });
        } else if !line.starts_with('#') {
            let id = re!(r"(?:[?&]v=|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})").captures(line);
            match id {
                Some(c) if tracks.len() < MAX_IMPORT => {
                    let (title, artist, duration) = pending.take().unwrap_or_default();
                    tracks.push(track_from(&c[1], &title, &artist, duration, None));
                }
                _ => skipped += 1,
            }
            pending = None;
        }
    }
    result(name, tracks, skipped)
}

/* ---- importSongs.ts ---- */

fn csv_cells(line: &str) -> Vec<String> {
    let mut cells = Vec::new();
    let mut cell = String::new();
    let mut quoted = false;
    let mut chars = line.chars().peekable();
    while let Some(c) = chars.next() {
        if quoted {
            if c == '"' && chars.peek() == Some(&'"') {
                cell.push('"');
                chars.next();
            } else if c == '"' {
                quoted = false;
            } else {
                cell.push(c);
            }
        } else if c == '"' {
            quoted = true;
        } else if c == ',' {
            cells.push(js_trim(&cell).to_string());
            cell.clear();
        } else {
            cell.push(c);
        }
    }
    cells.push(js_trim(&cell).to_string());
    cells
}

/// `split(/\r?\n/)`
fn lines(s: &str) -> impl Iterator<Item = &str> {
    let count = s.matches('\n').count();
    s.split('\n').enumerate().map(move |(i, l)| if i < count { l.strip_suffix('\r').unwrap_or(l) } else { l })
}

fn csv_rows(text: &str) -> Vec<Vec<String>> {
    let mut rows = Vec::new();
    let mut row = String::new();
    let mut quotes = 0usize;
    for line in lines(text) {
        quotes += line.matches('"').count();
        if row.is_empty() {
            row = line.to_string();
        } else {
            row.push('\n');
            row.push_str(line);
        }
        if quotes % 2 == 0 {
            if !js_trim(&row).is_empty() {
                rows.push(csv_cells(&row));
            }
            row.clear();
            quotes = 0;
        }
    }
    rows
}

/// "3:45" or "225" → seconds.
fn clock(v: &str) -> f64 {
    let mut total = 0.0;
    for part in js_trim(v).split(':') {
        match js_number(part).filter(|n| n.is_finite()) {
            Some(n) => total = total * 60.0 + n,
            None => return 0.0,
        }
    }
    total
}

pub fn parse_song_list(text: &str) -> Vec<Value> {
    let body = js_trim(text.strip_prefix('\u{FEFF}').unwrap_or(text));
    if body.is_empty() {
        return Vec::new();
    }
    let first = lines(body).next().unwrap_or("");
    let rows = if first.contains(',') { csv_rows(body) } else { Vec::new() };
    let header: Vec<String> = rows.first().map(|r| r.iter().map(|h| h.to_lowercase()).collect()).unwrap_or_default();
    let column = |names: &[&Regex]| header.iter().position(|h| names.iter().any(|n| n.is_match(h)));
    let title = column(&[re!(r"^(track|song)( name)?$"), re!(r"^title$"), re!(r"^name$")]);
    let mut songs = Vec::new();
    if let Some(title) = title {
        let artist = column(&[re!(r"^artist( name)?(\(s\))?s?$"), re!(r"^artists?$")]);
        let album = column(&[re!(r"^album( name)?$")]);
        let ms = column(&[re!(r"^duration( \(ms\)|_ms)$"), re!(r"^track duration \(ms\)$")]);
        let sec = column(&[re!(r"^duration$"), re!(r"^length$")]);
        let semi = re!(format!("[{JS_S}]*;[{JS_S}]*"));
        for r in rows.iter().skip(1) {
            let cell = |i: usize| r.get(i).map(String::as_str);
            let t = js_trim(cell(title).unwrap_or(""));
            if t.is_empty() {
                continue;
            }
            let duration = match (ms, sec) {
                (Some(i), _) => cell(i).and_then(js_number).map_or(f64::NAN, |n| n / 1000.0),
                (None, Some(i)) => clock(cell(i).unwrap_or("")),
                _ => 0.0,
            };
            let who = semi.replace_all(artist.and_then(cell).unwrap_or(""), ", ").into_owned();
            let mut o = json!({"title": take16(t, 300), "artist": take16(&who, 300)});
            let al = js_trim(album.and_then(cell).unwrap_or(""));
            if !al.is_empty() {
                o["album"] = json!(take16(al, 300));
            }
            o["duration"] = json!(seconds(duration));
            songs.push(o);
            if songs.len() == MAX_IMPORT {
                break;
            }
        }
        return songs;
    }
    let prefix = re!(format!("^[{JS_S}]*(?:[0-9]{{1,4}}[.)][{JS_S}]+|[-*•][{JS_S}]+)"));
    let dash = re!(format!("[{JS_S}][-–—][{JS_S}]"));
    for raw in lines(body) {
        let stripped = prefix.replace(raw, "");
        let line = js_trim(&stripped);
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let (artist, title) = match dash.find(line) {
            Some(m) => (take16(js_trim(&line[..m.start()]), 300), take16(js_trim(&line[m.end()..]), 300)),
            None => (String::new(), take16(line, 300)),
        };
        if !title.is_empty() {
            songs.push(json!({"artist": artist, "title": title, "duration": 0}));
            if songs.len() == MAX_IMPORT {
                break;
            }
        }
    }
    songs
}

pub fn is_spotify_link(text: &str) -> bool {
    re!(format!(
        "^(?:(?i-u:https?://(?:open\\.spotify\\.com|spotify\\.link))/[^{JS_S}]+|(?i-u:spotify:)(?:(?i-u:user:)[^{JS_S}]+:)?(?i-u:playlist:)[^{JS_S}]+)$"
    ))
    .is_match(js_trim(text))
}

/* ---- moodMix.ts ---- */

pub const MIX_SIZE: usize = 60;
const MIX_PER_ARTIST: usize = 3;

pub fn is_upload_title(title: &str) -> bool {
    re!(format!(
        "(?-u:\\b)(?i-u:lyrical|lyrics? video|video song|full video|official video|music video|promo|teaser|trailer|jukebox)(?-u:\\b)|[{JS_S}]\\|[{JS_S}]"
    ))
    .is_match(title)
}

pub fn build_mix(lists: &[Value], size: usize) -> Vec<Value> {
    let lists: Vec<&Vec<Value>> = lists.iter().filter_map(Value::as_array).collect();
    let mut out = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let mut per_artist: HashMap<String, usize> = HashMap::new();
    let longest = lists.iter().map(|l| l.len()).max().unwrap_or(0);
    let mut i = 0;
    while i < longest && out.len() < size {
        for list in &lists {
            let Some(t) = list.get(i).filter(|t| t.is_object()) else { continue };
            let (id, title, artist) = (str_of(t, "id"), str_of(t, "title"), str_of(t, "artist"));
            if t.get("episode").and_then(Value::as_bool) == Some(true) || seen.contains(id) || is_upload_title(title) {
                continue;
            }
            let rec = recording_key(title, artist);
            let who = artist_key(artist);
            if (!rec.is_empty() && seen.contains(&rec)) || (!who.is_empty() && per_artist.get(&who).copied().unwrap_or(0) >= MIX_PER_ARTIST) {
                continue;
            }
            seen.insert(id.to_string());
            if !rec.is_empty() {
                seen.insert(rec);
            }
            if !who.is_empty() {
                *per_artist.entry(who).or_default() += 1;
            }
            out.push(t.clone());
            if out.len() >= size {
                break;
            }
        }
        i += 1;
    }
    out
}

/// Dispatched from `recs_op`.
pub fn op(name: &str, a: &Value) -> Option<Value> {
    let list = |k: &str| a.get(k).and_then(Value::as_array).cloned().unwrap_or_default();
    Some(match name {
        "shareYtLink" => parse_youtube_link(str_of(a, "raw")),
        "shareJson" => json!(playlist_to_json(str_of(a, "name"), &list("tracks"))),
        "shareM3u8" => json!(playlist_to_m3u8(str_of(a, "name"), &list("tracks"))),
        "shareParseFile" => parse_playlist_file(str_of(a, "text"), str_of(a, "fallbackName")),
        "shareSongList" => Value::Array(parse_song_list(str_of(a, "text"))),
        "shareSpotifyLink" => json!(is_spotify_link(str_of(a, "text"))),
        "shareUploadTitle" => json!(is_upload_title(str_of(a, "title"))),
        "shareBuildMix" => Value::Array(build_mix(&list("lists"), a.get("size").and_then(Value::as_u64).map_or(MIX_SIZE, |n| n as usize))),
        _ => return None,
    })
}

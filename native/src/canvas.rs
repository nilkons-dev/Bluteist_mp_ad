//! Canvas (electron/canvas.ts): the pure parts of the looping-video-artwork lookup — title/artist matching, the Apple hit score and
//! ranking, Tidal and community picks, HLS playlist reading, JWT expiry. The network calls, the token and the cache stay in Kotlin
//! (`backend/Canvas.kt`). Golden-tested against the original TypeScript.

use crate::jsutil::{js_trim, JS_S};
use crate::recs::{n, s};
use crate::stats::js_string;
use regex::Regex;
use serde_json::{json, Value};
use std::sync::OnceLock;
use unicode_normalization::UnicodeNormalization;
use url::Url;

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new(&$pat).unwrap())
        }
    };
}
/// JS `.` (no line terminators).
const DOT: &str = "[^\\n\\r\\u{2028}\\u{2029}]";

re!(re_marks, r"\p{M}+".to_string());
re!(re_brackets, format!(r"\({DOT}*?\)|\[{DOT}*?]"));
re!(re_feat, format!(r"(?-u:\b)(?:feat|ft|featuring|with)(?-u:\b){DOT}*\z"));
re!(re_nonalnum, r"[^a-z0-9 ]+".to_string());
re!(re_spaces, format!(r"[{JS_S}]+"));
re!(re_split, r"(?i-u),|;| & | x | and ".to_string());
re!(re_noise, r"(?i)\((?:from|official|lyrical|video|audio)[^)]*\)|\[[^\]]*]|(?-u:\b)(?:official (?:video|audio|music video)|lyrical|full song|4k video)(?-u:\b)".to_string());
re!(re_single, format!(r"(?i)[{JS_S}]+-[{JS_S}]+(?:single|ep)\z"));

pub fn normalize_for_match(x: &str) -> String {
    let nfd: String = x.nfd().collect();
    let t = re_marks().replace_all(&nfd, "").to_lowercase();
    let t = re_brackets().replace_all(&t, " ");
    let t = re_feat().replace(&t, "");
    let t = re_nonalnum().replace_all(&t, " ");
    let t = re_spaces().replace_all(&t, " ");
    js_trim(&t).to_string()
}

pub fn split_artists(artist: &str) -> Vec<String> {
    re_split().split(artist).map(normalize_for_match).filter(|a| a.chars().count() > 1).collect()
}

pub fn is_match(got_name: &str, got_artists: &[String], want_name: &str, want_artist: &str) -> bool {
    if normalize_for_match(got_name) != normalize_for_match(want_name) {
        return false;
    }
    let wanted = split_artists(want_artist);
    let credited: Vec<String> = got_artists.iter().map(|a| normalize_for_match(a)).filter(|a| !a.is_empty()).collect();
    if wanted.is_empty() || credited.is_empty() {
        return false;
    }
    wanted.iter().all(|w| credited.iter().any(|c| c == w))
}

/// YouTube's packaging off before searching.
pub fn cleaned(x: &str) -> String {
    let t = re_noise().replace_all(x, " ");
    let first = t.split(" | ").next().unwrap_or("");
    let r = js_trim(&re_spaces().replace_all(first, " ")).to_string();
    if r.is_empty() { x.to_string() } else { r }
}

pub fn url_ok(u: &str) -> bool {
    Url::parse(u).map_or(false, |p| p.scheme() == "https")
}

/* ---------------------------------------------------------------- apple */

const EDITION_WORDS: [&str; 8] = ["deluxe", "expanded", "remastered", "remix", "version", "edit", "mix", "bonus"];
const COMPILATION_MARKERS: [&str; 8] = ["playlist", "set list", "essentials", "dj mix", "mixed", "apple music", "today's hits", "session"];
pub const APPLE_MIN_SCORE: f64 = 12.0;

fn is_compilation(name: &str) -> bool {
    let l = name.to_lowercase();
    COMPILATION_MARKERS.iter().any(|m| l.contains(m))
}
fn album_key(album: &str) -> String {
    normalize_for_match(&re_single().replace(album, ""))
}

pub fn apple_score(name: &str, artist_name: &str, album_name: &str, title: &str, artist: &str, album: Option<&str>) -> Option<f64> {
    if is_compilation(name) || is_compilation(album_name) {
        return None;
    }
    let wanted = split_artists(artist);
    let credited = split_artists(artist_name);
    if wanted.is_empty() || credited.is_empty() || !wanted.iter().all(|w| credited.contains(w)) {
        return None;
    }
    let want = normalize_for_match(title);
    let got = normalize_for_match(name);
    let mut score = 10.0 + if got == want { 15.0 } else if got.contains(&want) || want.contains(&got) { 7.0 } else { -10.0 };
    if let Some(al) = album.filter(|a| !a.is_empty()) {
        if !album_name.is_empty() {
            let (wa, ga) = (album_key(al), album_key(album_name));
            score += if ga == wa { 20.0 } else if ga.contains(&wa) || wa.contains(&ga) { 10.0 } else { 0.0 };
        }
    }
    let (lt, ln) = (title.to_lowercase(), name.to_lowercase());
    for w in EDITION_WORDS {
        let (iw, ih) = (lt.contains(w), ln.contains(w));
        if iw && ih { score += 5.0 } else if ih { score -= 3.0 }
    }
    Some(score)
}

/// The search term: everything known, the artist only when the title lacks it.
pub fn apple_term(title: &str, artist: &str, album: Option<&str>) -> String {
    let lower = title.to_lowercase();
    let a = if lower.contains(&artist.to_lowercase()) { "" } else { artist };
    let al = match album { Some(x) if !x.is_empty() && !lower.contains(&x.to_lowercase()) => x, _ => "" };
    [a, title, al].iter().filter(|p| !p.is_empty()).cloned().collect::<Vec<_>>().join(" ")
}

fn link(video: &Value, key: &str) -> Option<String> {
    let asset = video.get(key)?;
    let pick = ["video", "videoUrl", "hlsUrl", "url"].iter().filter_map(|k| asset.get(k)).find(|v| !v.is_null())?;
    pick.as_str().filter(|x| !x.is_empty()).map(str::to_string)
}
/// The renditions to try: square, raw, then 3:4.
pub fn motion_urls(video: &Value) -> Vec<String> {
    let cands = [
        link(video, "motionDetailSquare").or_else(|| link(video, "motionSquareVideo1x1")),
        link(video, "motionDetailRaw"),
        link(video, "motionDetailTall").or_else(|| link(video, "motionTallVideo3x4")),
    ];
    let mut out: Vec<String> = Vec::new();
    for u in cands.into_iter().flatten() {
        if url_ok(&u) && !out.contains(&u) {
            out.push(u);
        }
    }
    out
}

/// Ranked, eligible Apple hits: `[{index, score, urls[], albumId}]`, best first (stable); only hits that clear the floor and pass
/// the last-word check (same title, same album when both sides know it).
pub fn apple_rank(songs: &[Value], title: &str, artist: &str, album: Option<&str>) -> Vec<Value> {
    let mut ranked: Vec<(usize, f64)> = Vec::new();
    for (i, song) in songs.iter().enumerate() {
        let a = song.get("attributes").filter(|x| x.is_object()).cloned().unwrap_or(json!({}));
        let name = a.get("name").map_or(String::new(), |x| if x.is_null() { String::new() } else { js_string(x) });
        let artist_name = a.get("artistName").map_or(String::new(), |x| if x.is_null() { String::new() } else { js_string(x) });
        let album_name = a.get("albumName").map_or(String::new(), |x| if x.is_null() { String::new() } else { js_string(x) });
        if let Some(sc) = apple_score(&name, &artist_name, &album_name, title, artist, album) {
            if sc >= APPLE_MIN_SCORE {
                ranked.push((i, sc));
            }
        }
    }
    ranked.sort_by(|x, y| y.1.partial_cmp(&x.1).unwrap_or(std::cmp::Ordering::Equal));
    let mut out = Vec::new();
    for (i, sc) in ranked {
        let song = &songs[i];
        let a = song.get("attributes").cloned().unwrap_or(json!({}));
        let name = a.get("name").map_or(String::new(), |x| if x.is_null() { String::new() } else { js_string(x) });
        let album_name = a.get("albumName").map_or(String::new(), |x| if x.is_null() { String::new() } else { js_string(x) });
        if normalize_for_match(&name) != normalize_for_match(title) {
            continue;
        }
        if let Some(al) = album.filter(|x| !x.is_empty()) {
            if !album_name.is_empty() && album_key(&album_name) != album_key(al) {
                continue;
            }
        }
        let video = a.get("editorialVideo").filter(|v| js_truthy(v));
        let (urls, album_id) = match video {
            Some(v) => (motion_urls(v), Value::Null),
            None => {
                let rel = song.pointer("/relationships/albums/data/0/id").filter(|x| !x.is_null()).cloned();
                let id = rel.or_else(|| {
                    let u = a.get("url").map_or(String::new(), |x| if x.is_null() { String::new() } else { js_string(x) });
                    album_url_id(&u).map(Value::String)
                });
                // only a string of digits can be an album id
                let id = id.filter(|v| v.as_str().map_or(false, |x| !x.is_empty() && x.bytes().all(|b| b.is_ascii_digit())));
                (Vec::new(), id.unwrap_or(Value::Null))
            }
        };
        out.push(json!({ "index": i, "score": sc, "hasVideo": video.is_some(), "urls": urls, "albumId": album_id }));
    }
    out
}

fn js_truthy(v: &Value) -> bool {
    match v {
        Value::Null => false,
        Value::Bool(b) => *b,
        Value::Number(x) => x.as_f64().map_or(false, |f| f != 0.0),
        Value::String(t) => !t.is_empty(),
        _ => true,
    }
}
/// `/\/album\/[^/?]+\/(\d+)/` — the album id in a song's web address.
fn album_url_id(u: &str) -> Option<String> {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(r"/album/[^/?]+/([0-9]+)").unwrap()).captures(u).map(|c| c[1].to_string())
}

/* ----------------------------------------------------------------- hls */

re!(re_codecs, r#"CODECS="[^"]*(?-u:\b)avc1\."#.to_string());
re!(re_res, r"RESOLUTION=([0-9]+)x([0-9]+)".to_string());
re!(re_bw, r"[:,]BANDWIDTH=([0-9]+)".to_string());
re!(re_map, r#"#EXT-X-MAP:URI="([^"]+)""#.to_string());

fn js_lines(t: &str) -> Vec<&str> {
    t.split('\n').map(|l| l.strip_suffix('\r').unwrap_or(l)).collect()
}

/// The H.264 rendition with the most pixels, at its lowest rate.
pub fn hls_variant(master: &str, base: &str) -> Option<String> {
    let lines = js_lines(master);
    let base = Url::parse(base).ok()?;
    let mut best: Option<(String, f64, f64)> = None;
    for i in 0..lines.len() {
        if !lines[i].starts_with("#EXT-X-STREAM-INF:") || !re_codecs().is_match(lines[i]) {
            continue;
        }
        let Some(size) = re_res().captures(lines[i]) else { continue };
        let uri = lines.get(i + 1).map(|l| js_trim(l));
        let Some(uri) = uri.filter(|u| !u.is_empty() && !u.starts_with('#')) else { continue };
        let px = size[1].parse::<f64>().unwrap_or(f64::NAN) * size[2].parse::<f64>().unwrap_or(f64::NAN);
        let bw = re_bw().captures(lines[i]).and_then(|c| c[1].parse::<f64>().ok()).unwrap_or(f64::INFINITY);
        let better = match &best { None => true, Some((_, bp, bb)) => px > *bp || (px == *bp && bw < *bb) };
        if better {
            let href = base.join(uri).ok()?.to_string();
            best = Some((href, px, bw));
        }
    }
    best.map(|b| b.0)
}

/// The one file behind an HLS media playlist whose segments are all byte ranges of its init file.
pub fn hls_single_file(media: &str, base: &str) -> Option<String> {
    let init = re_map().captures(media).map(|c| c[1].to_string())?;
    let segments: Vec<&str> = js_lines(media).into_iter().map(js_trim).filter(|l| !l.is_empty() && !l.starts_with('#')).collect();
    if segments.is_empty() || segments.iter().any(|s| *s != init) {
        return None;
    }
    let u = Url::parse(base).ok()?.join(&init).ok()?.to_string();
    if url_ok(&u) { Some(u) } else { None }
}

/* --------------------------------------------------------------- jwt */

fn b64url_lenient(x: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let (mut acc, mut bits) = (0u32, 0u32);
    for c in x.bytes() {
        let v = match c {
            b'A'..=b'Z' => c - b'A',
            b'a'..=b'z' => c - b'a' + 26,
            b'0'..=b'9' => c - b'0' + 52,
            b'-' | b'+' => 62,
            b'_' | b'/' => 63,
            _ => continue,
        };
        acc = (acc << 6) | v as u32;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
            acc &= (1 << bits) - 1;
        }
    }
    out
}

/// A JWT's expiry (ms) and whether it names itself the web player's; null without a usable `exp`.
pub fn read_jwt(jwt: &str) -> Value {
    let mut parts = jwt.split('.').map(|p| String::from_utf8_lossy(&b64url_lenient(p)).to_string());
    let header = parts.next().unwrap_or_default();
    let payload = parts.next();
    static R: OnceLock<Regex> = OnceLock::new();
    let re = R.get_or_init(|| Regex::new(r#""exp"[\t\n\x0B\x0C\r \x{A0}\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*:[\t\n\x0B\x0C\r \x{A0}\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*([0-9]+)"#).unwrap());
    let exp = payload.as_deref().and_then(|p| re.captures(p)).and_then(|c| c[1].parse::<f64>().ok()).unwrap_or(0.0);
    if exp == 0.0 || !exp.is_finite() {
        return Value::Null;
    }
    let web = header.contains("WebPlayKid") || payload.as_deref().map_or(false, |p| p.contains("AMPWebPlay"));
    json!({ "expiresAt": crate::recs::num(exp * 1000.0), "webPlayer": web })
}

/* ---------------------------------------------------------- tidal/community */

pub fn tidal_cover_url(id: &str) -> Option<String> {
    let parts: Vec<&str> = id.split('-').collect();
    if parts.len() != 5 { None } else { Some(format!("https://resources.tidal.com/videos/{}/1280x1280.mp4", parts.join("/"))) }
}

fn names_of(v: Option<&Value>) -> Vec<String> {
    v.and_then(|x| x.as_array()).map(|a| a.iter().map(|x| x.get("name").filter(|n| !n.is_null()).map_or(String::new(), js_string)).collect()).unwrap_or_default()
}
fn str_of(v: Option<&Value>) -> String {
    v.filter(|x| !x.is_null()).map_or(String::new(), js_string)
}

/// First Tidal album item that matches and carries a video cover.
pub fn tidal_pick_album(items: &[Value], album: &str, artist: &str) -> Option<String> {
    for rec in items {
        if !is_match(&str_of(rec.get("title")), &names_of(rec.get("artists")), album, artist) {
            continue;
        }
        if let Some(id) = rec.get("videoCover").and_then(|x| x.as_str()).filter(|x| !x.is_empty()) {
            if let Some(u) = tidal_cover_url(id) {
                return Some(u);
            }
        }
    }
    None
}
pub fn tidal_pick_track(items: &[Value], title: &str, artist: &str) -> Option<String> {
    for item in items {
        if !is_match(&str_of(item.get("title")), &names_of(item.get("artists")), title, artist) {
            continue;
        }
        if let Some(id) = item.pointer("/album/videoCover").and_then(|x| x.as_str()).filter(|x| !x.is_empty()) {
            if let Some(u) = tidal_cover_url(id) {
                return Some(u);
            }
        }
    }
    None
}

/// The community manifest, cleaned: entries with a song, an artist and an https url.
pub fn community_parse(arr: &Value) -> Vec<Value> {
    let f = |o: &Value, k: &str| o.get(k).filter(|x| !x.is_null()).map_or(String::new(), js_string);
    arr.as_array().map(|a| a.iter().filter(|o| o.is_object()).map(|o| (f(o, "song"), f(o, "artist"), f(o, "album"), f(o, "url")))
        .filter(|(s, a, _, u)| !s.is_empty() && !a.is_empty() && url_ok(u))
        .map(|(s, a, al, u)| json!({ "song": s, "artist": a, "album": al, "url": u })).collect()).unwrap_or_default()
}
/// (non-object entries read as all-empty fields in the original, and are filtered out the same way)

pub fn community_pick(index: &[Value], title: &str, artist: &str, album: Option<&str>) -> Option<String> {
    let want_title = normalize_for_match(title);
    let want_artist = normalize_for_match(artist);
    let want_album = album.filter(|a| !a.is_empty()).map(normalize_for_match);
    for e in index {
        let song = normalize_for_match(s(e, "song"));
        let credited = normalize_for_match(s(e, "artist"));
        let listed = normalize_for_match(s(e, "album"));
        let title_ok = !song.is_empty() && (want_title.contains(&song) || song.contains(&want_title));
        let artist_ok = !credited.is_empty() && (want_artist.contains(&credited) || credited.contains(&want_artist));
        let album_ok = listed.is_empty() || want_album.as_ref().map_or(true, |w| listed == *w);
        if title_ok && artist_ok && album_ok {
            return Some(s(e, "url").to_string());
        }
    }
    None
}

/// The cache key `canvasFor` uses (and whether the track is searchable at all).
pub fn cache_key(title: &str, artist: &str, album: Option<&str>) -> Option<String> {
    let (t, a) = (normalize_for_match(title), normalize_for_match(artist));
    if t.is_empty() || a.is_empty() {
        return None;
    }
    Some(format!("{t}|{a}|{}", album.map_or(String::new(), normalize_for_match)))
}

fn opt(a: &Value, k: &str) -> Option<String> {
    a.get(k).and_then(|x| x.as_str()).filter(|x| !x.is_empty()).map(str::to_string)
}
fn vec_of(a: &Value, k: &str) -> Vec<Value> {
    a.get(k).and_then(|x| x.as_array()).cloned().unwrap_or_default()
}
fn or_null(o: Option<String>) -> Value {
    o.map_or(Value::Null, Value::String)
}

pub fn op(name: &str, a: &Value) -> Option<Value> {
    let album = opt(a, "album");
    Some(match name {
        "canvasNormalize" => json!(normalize_for_match(s(a, "text"))),
        "canvasCleaned" => json!(cleaned(s(a, "text"))),
        "canvasUrlOk" => json!(url_ok(s(a, "url"))),
        "canvasIsMatch" => {
            let got: Vec<String> = vec_of(a, "gotArtists").iter().map(|x| js_string(x)).collect();
            json!(is_match(s(a, "gotName"), &got, s(a, "wantName"), s(a, "wantArtist")))
        }
        "canvasAppleScore" => apple_score(s(a, "name"), s(a, "artistName"), s(a, "albumName"), s(a, "title"), s(a, "artist"), album.as_deref())
            .map_or(Value::Null, crate::recs::num),
        "canvasIsCompilation" => json!(is_compilation(s(a, "name"))),
        "canvasAppleTerm" => json!(apple_term(s(a, "title"), s(a, "artist"), album.as_deref())),
        "canvasAppleRank" => Value::Array(apple_rank(&vec_of(a, "songs"), s(a, "title"), s(a, "artist"), album.as_deref())),
        "canvasMotionUrls" => json!(motion_urls(&a["video"])),
        "canvasHlsVariant" => or_null(hls_variant(s(a, "master"), s(a, "base"))),
        "canvasHlsSingle" => or_null(hls_single_file(s(a, "media"), s(a, "base"))),
        "canvasJwt" => read_jwt(s(a, "jwt")),
        "canvasTidalAlbum" => or_null(tidal_pick_album(&vec_of(a, "items"), s(a, "album"), s(a, "artist"))),
        "canvasTidalTrack" => or_null(tidal_pick_track(&vec_of(a, "items"), s(a, "title"), s(a, "artist"))),
        "canvasCommunityParse" => Value::Array(community_parse(&a["manifest"])),
        "canvasCommunityPick" => or_null(community_pick(&vec_of(a, "index"), s(a, "title"), s(a, "artist"), album.as_deref())),
        "canvasKey" => or_null(cache_key(s(a, "title"), s(a, "artist"), album.as_deref())),
        _ => return None,
    })
}
#[allow(dead_code)]
fn _unused() { let _ = n; }

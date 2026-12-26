//! Which YouTube Music song is a song from somewhere else (electron/track-match.ts) and which radio songs AutoPlay queues
//! (src/lib/radio-filter.ts). Ported 1:1 and checked against the TypeScript originals with golden cases
//! (tests/golden/matching.json). JS semantics kept: UTF-16 lengths, ASCII `\b`, JS `\s`, first-match-wins `split`.

use crate::jsutil::{js_trim, JS_S};
use regex::{Captures, Regex};
use serde_json::{json, Map, Value};
use std::collections::{BTreeSet, HashMap, HashSet};
use std::sync::OnceLock;
use unicode_normalization::UnicodeNormalization;

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new(&$pat).unwrap())
        }
    };
}

const MAX_LENGTH_GAP: f64 = 15.0;
const MIN_TITLE_SIMILARITY: f64 = 0.85;
const MAX_VIDEO_LENGTH_GAP: f64 = 25.0;
const LANGUAGE_WORDS: [&str; 10] = ["telugu", "tamil", "hindi", "kannada", "malayalam", "english", "bengali", "marathi", "punjabi", "gujarati"];

// `\s` of JS, ASCII `\b`.
re!(version_group, r"(?i)remix|cover|live|acoustic|instrumental|unplugged|karaoke|slowed|reverb|sped|lo-?fi|version");
re!(bracket_group, r"[(\[【「][^)\]】」]*[)\]】」]");
re!(official_tail, format!(r"[{JS_S}]+-[{JS_S}]+(?:official|lyrics?|audio|video|visuali[sz]er|from)(?-u:\b)[^\n\r\u{{2028}}\u{{2029}}]*$"));
re!(feat_tail, format!(r"[{JS_S}](?:feat\.?|ft\.?|featuring)[{JS_S}][^\n\r\u{{2028}}\u{{2029}}]*$"));
re!(non_word, r"[^\p{L}\p{M}\p{N}]+");
re!(version_marks_re, r"(?-u:\b)(?:remix|live|acoustic|instrumental|unplugged|karaoke|slowed|reverb|sped|nightcore|lo-?fi|cover|reprise|mashup|8d)(?-u:\b)");
re!(packaging, r"[(\[{【「『][^)\]}】」』]*[)\]}】」』]");
re!(dash_tail, format!(r"[{JS_S}][-–—][{JS_S}][^\n\r\u{{2028}}\u{{2029}}]*$"));
re!(artist_split, format!(r"(?i)[{s}]*(?:,|&|\+|/|;|、|[{s}]x[{s}]|[{s}]and[{s}]|[{s}](?:feat|ft)\.?[{s}]|[{s}]featuring[{s}]|[{s}]with[{s}]|[{s}]vs\.?[{s}])[{s}]*", s = JS_S));
re!(first_artist_split, format!(r"(?i)[{s}]*(?:,|&|[{s}]x[{s}]|[{s}](?:feat|ft)\.?[{s}])[{s}]*", s = JS_S));
re!(artist_key_split, format!(r"(?i),|&|[{s}]+x[{s}]+|[{s}]+(?:feat\.?|ft\.?)[{s}]+", s = JS_S));
re!(spaces, format!(r"[{JS_S}]+"));
re!(not_the_song, r"(?-u:\b)(?:reaction|reacts|tutorial|lesson|how to play|ringtone|whatsapp status|shorts|trailer|teaser|interview|review)(?-u:\b)");

fn nfkc_lower(s: &str) -> String {
    s.nfkc().collect::<String>().to_lowercase()
}

fn len16(s: &str) -> usize {
    s.encode_utf16().count()
}

/// `normalizeTitle` of radio-filter.ts.
pub fn normalize_title(title: &str) -> String {
    let folded = nfkc_lower(title);
    let s = bracket_group().replace_all(&folded, |c: &Captures| {
        let g = c.get(0).unwrap().as_str();
        if version_group().is_match(g) { g.to_string() } else { " ".to_string() }
    });
    let s = official_tail().replace(&s, " ");
    let s = feat_tail().replace(&s, " ");
    let s = non_word().replace_all(&s, " ");
    js_trim(&s).to_string()
}

/// `artistKey`: the first credited artist, normalized.
pub fn artist_key(artist: &str) -> String {
    normalize_title(artist_key_split().split(artist).next().unwrap_or(""))
}

/// `recordingKey`: one recording's identity across its song, video and lyric uploads ("" = unknown).
pub fn recording_key(title: &str, artist: &str) -> String {
    let name = normalize_title(title);
    if name.is_empty() { String::new() } else { format!("{}|{}", name, artist_key(artist)) }
}

pub fn title_words(title: &str) -> String {
    let b = packaging().replace_all(title, " ");
    let bare = dash_tail().replace(&b, " ");
    let n = normalize_title(&bare);
    if n.is_empty() { normalize_title(title) } else { n }
}

pub fn version_marks(title: &str) -> String {
    let folded = nfkc_lower(title);
    let mut set = BTreeSet::new();
    for m in version_marks_re().find_iter(&folded) {
        set.insert(m.as_str().replacen('-', "", 1));
    }
    set.into_iter().collect::<Vec<_>>().join(" ")
}

pub fn match_artist_names(artist: &str) -> Vec<String> {
    artist_split()
        .split(artist)
        .map(|n| spaces().replace_all(&normalize_title(n), "").into_owned())
        .filter(|n| !n.is_empty())
        .collect()
}

/// Dice similarity over UTF-16 pairs, spaces ignored.
pub fn similarity(a: &str, b: &str) -> f64 {
    let x = spaces().replace_all(a, "").into_owned();
    let y = spaces().replace_all(b, "").into_owned();
    if x == y {
        return 1.0;
    }
    let (xu, yu): (Vec<u16>, Vec<u16>) = (x.encode_utf16().collect(), y.encode_utf16().collect());
    if xu.len() < 2 || yu.len() < 2 {
        return 0.0;
    }
    let mut pairs: HashMap<(u16, u16), i32> = HashMap::new();
    for w in xu.windows(2) {
        *pairs.entry((w[0], w[1])).or_insert(0) += 1;
    }
    let mut shared = 0;
    for w in yu.windows(2) {
        let n = pairs.entry((w[0], w[1])).or_insert(0);
        if *n > 0 {
            shared += 1;
            *n -= 1;
        }
    }
    (2 * shared) as f64 / ((xu.len() - 1 + yu.len() - 1) as f64)
}

pub fn language_of(text: &str) -> Option<&'static str> {
    let folded = nfkc_lower(text);
    LANGUAGE_WORDS.iter().copied().find(|l| Regex::new(&format!(r"(?-u:\b){l}(?-u:\b)")).unwrap().is_match(&folded))
}

fn s_of<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(|x| x.as_str()).unwrap_or("")
}
/// JS truthy number: a finite non-zero value.
fn num(v: &Value, k: &str) -> f64 {
    match v.get(k) {
        Some(Value::Number(n)) => n.as_f64().unwrap_or(0.0),
        _ => 0.0,
    }
}

pub fn match_score(target: &Value, song: &Value, prefer: &str) -> Option<f64> {
    let (title, artist) = (s_of(target, "title"), s_of(target, "artist"));
    if version_marks(title) != version_marks(s_of(song, "title")) {
        return None;
    }
    let words = title_words(title);
    let sim = similarity(&words, &title_words(s_of(song, "title")));
    if sim < MIN_TITLE_SIMILARITY {
        return None;
    }
    let (td, sd) = (num(target, "duration"), num(song, "duration"));
    let gap = if td != 0.0 && sd != 0.0 { Some((td - sd).abs()) } else { None };
    if gap.map_or(false, |g| g > MAX_LENGTH_GAP) {
        return None;
    }
    let wanted = match_artist_names(artist);
    let credited = match_artist_names(s_of(song, "artist"));
    let shared = wanted.iter().filter(|w| credited.contains(w)).count();
    if !wanted.is_empty() && !credited.is_empty() && shared == 0 {
        return None;
    }
    let mut score = sim * 100.0 + if shared > 0 { 30.0 + 10.0 * (shared as f64 / wanted.len() as f64) } else { 0.0 };
    if let Some(g) = gap {
        score += if g <= 3.0 { 20.0 } else if g <= 8.0 { 10.0 } else { 0.0 };
    }
    let (ta, sa) = (s_of(target, "album"), s_of(song, "album"));
    if !ta.is_empty() && !sa.is_empty() && title_words(ta) == title_words(sa) {
        score += 10.0;
    }
    let own = language_of(&format!("{} {}", title, ta)).map(String::from).unwrap_or_default();
    let lang = if own.is_empty() { prefer.to_string() } else { own };
    if !lang.is_empty() {
        let got = language_of(&format!("{} {}", s_of(song, "title"), sa));
        match got {
            Some(g) if g == lang => score += 15.0,
            Some(_) => score -= 40.0,
            None => {}
        }
    }
    Some(score)
}

pub fn best_match(target: &Value, candidates: &[Value], prefer: &str) -> Value {
    let mut best: Option<&Value> = None;
    let mut best_score = f64::NEG_INFINITY;
    for song in candidates {
        if s_of(song, "id").is_empty() {
            continue;
        }
        if let Some(sc) = match_score(target, song, prefer) {
            if sc > best_score {
                best = Some(song);
                best_score = sc;
            }
        }
    }
    best.cloned().unwrap_or(Value::Null)
}

fn dedupe(v: Vec<String>) -> Vec<String> {
    let mut seen = HashSet::new();
    v.into_iter().filter(|s| seen.insert(s.clone())).collect()
}

pub fn search_queries(target: &Value) -> Vec<String> {
    let t = s_of(target, "title");
    let b = packaging().replace_all(t, " ");
    let b = dash_tail().replace(&b, " ");
    let title = js_trim(&spaces().replace_all(&b, " ")).to_string();
    let base = if title.is_empty() { js_trim(t).to_string() } else { title };
    let marks = version_marks(t);
    let name = [base, marks].into_iter().filter(|s| !s.is_empty()).collect::<Vec<_>>().join(" ");
    let first = js_trim(first_artist_split().split(s_of(target, "artist")).next().unwrap_or("")).to_string();
    let a = if first.is_empty() { name.clone() } else { format!("{name} {first}") };
    dedupe(vec![a, name]).into_iter().filter(|s| !s.is_empty()).collect()
}

pub fn video_match_score(target: &Value, video: &Value, prefer: &str) -> Option<f64> {
    let vtitle = s_of(video, "title");
    if s_of(video, "id").is_empty() || vtitle.is_empty() {
        return None;
    }
    let title = s_of(target, "title");
    if version_marks(title) != version_marks(vtitle) {
        return None;
    }
    let have_full = normalize_title(vtitle);
    if not_the_song().is_match(&nfkc_lower(vtitle)) {
        return None;
    }
    let want = title_words(title);
    if want.is_empty() {
        return None;
    }
    let sim = similarity(&want, &title_words(vtitle));
    let inside = len16(&want) >= 3 && format!(" {have_full} ").contains(&format!(" {want} "));
    if !inside && sim < MIN_TITLE_SIMILARITY {
        return None;
    }
    let (td, vd) = (num(target, "duration"), num(video, "duration"));
    let gap = if td != 0.0 && vd != 0.0 { Some((td - vd).abs()) } else { None };
    if gap.map_or(false, |g| g > MAX_VIDEO_LENGTH_GAP) {
        return None;
    }
    let wanted = match_artist_names(s_of(target, "artist"));
    let haystack = spaces().replace_all(&normalize_title(&format!("{} {}", vtitle, s_of(video, "artist"))), "").into_owned();
    let shared = wanted.iter().filter(|w| len16(w) >= 2 && haystack.contains(w.as_str())).count();
    if !wanted.is_empty() && shared == 0 {
        return None;
    }
    let mut score = (if inside { sim.max(0.9) } else { sim }) * 100.0
        + if shared > 0 { 30.0 + 10.0 * (shared as f64 / (wanted.len().max(1)) as f64) } else { 0.0 };
    if let Some(g) = gap {
        score += if g <= 3.0 { 20.0 } else if g <= 10.0 { 10.0 } else { 0.0 };
    }
    if match_artist_names(s_of(video, "artist")).iter().any(|c| wanted.contains(c)) {
        score += 8.0;
    }
    let own = language_of(&format!("{} {}", title, s_of(target, "album"))).map(String::from).unwrap_or_default();
    let lang = if own.is_empty() { prefer.to_string() } else { own };
    if !lang.is_empty() {
        match language_of(vtitle) {
            Some(g) if g == lang => score += 10.0,
            Some(_) => score -= 40.0,
            None => {}
        }
    }
    Some(score)
}

pub fn best_video_match(target: &Value, candidates: &[Value], prefer: &str) -> Value {
    let mut best: Option<&Value> = None;
    let mut best_score = f64::NEG_INFINITY;
    for v in candidates {
        if let Some(sc) = video_match_score(target, v, prefer) {
            if sc > best_score {
                best = Some(v);
                best_score = sc;
            }
        }
    }
    best.cloned().unwrap_or(Value::Null)
}

pub fn video_search_queries(target: &Value) -> Vec<String> {
    let q = search_queries(target);
    let by_artist = q.get(0).cloned();
    let plain = q.get(1).cloned();
    let album = js_trim(s_of(target, "album")).to_string();
    let with_album = match (&plain, album.is_empty()) {
        (Some(p), false) if !p.is_empty() => format!("{p} {album}"),
        _ => String::new(),
    };
    let audio = format!("{} audio", by_artist.clone().unwrap_or_else(|| "undefined".into()));
    dedupe(vec![by_artist.unwrap_or_default(), with_album, audio]).into_iter().filter(|s| !s.is_empty()).collect()
}

/// `pickSuggestions`: opts = `{excludeIds:[…], excludeKeys:[…], seedArtist?, limit}`; candidates may carry `videoType`.
pub fn pick_suggestions(candidates: &[Value], opts: &Value) -> Vec<Value> {
    const PER_ARTIST: i32 = 2;
    const SEED_ARTIST: i32 = 3;
    const FEW_SONGS: usize = 3;
    let set_of = |k: &str| -> HashSet<String> {
        opts.get(k).and_then(|a| a.as_array()).map(|a| a.iter().filter_map(|v| v.as_str().map(String::from)).collect()).unwrap_or_default()
    };
    let (exclude_ids, exclude_keys) = (set_of("excludeIds"), set_of("excludeKeys"));
    let seed = opts.get("seedArtist").and_then(|v| v.as_str());
    let limit = opts.get("limit").and_then(|v| v.as_f64()).unwrap_or(0.0);
    let (mut songs, mut videos, mut uploads) = (Vec::new(), Vec::new(), Vec::new());
    for c in candidates {
        let id = s_of(c, "id");
        if id.is_empty() || exclude_ids.contains(id) || s_of(c, "videoType") == "episode" {
            continue;
        }
        let d = num(c, "duration");
        if d > 0.0 && (d < 60.0 || d > 900.0) {
            continue;
        }
        match s_of(c, "videoType") {
            "upload" => uploads.push(c),
            "video" => videos.push(c),
            _ => songs.push(c),
        }
    }
    let mut picked: Vec<Value> = Vec::new();
    let mut keys: HashSet<String> = HashSet::new();
    let mut per_artist: HashMap<String, i32> = HashMap::new();
    let mut take = |pool: &[&Value], picked: &mut Vec<Value>| {
        for c in pool {
            if picked.len() as f64 >= limit {
                return;
            }
            let key = recording_key(s_of(c, "title"), s_of(c, "artist"));
            if !key.is_empty() && (exclude_keys.contains(&key) || keys.contains(&key)) {
                continue;
            }
            let ak = artist_key(s_of(c, "artist"));
            let who = if s_of(c, "artistId").is_empty() { ak.clone() } else { s_of(c, "artistId").to_string() };
            let seeded = !who.is_empty() && (Some(who.as_str()) == seed || Some(ak.as_str()) == seed);
            let cap = if seeded { SEED_ARTIST } else { PER_ARTIST };
            let n = *per_artist.get(&who).unwrap_or(&0);
            if !who.is_empty() && n >= cap {
                continue;
            }
            if !who.is_empty() {
                per_artist.insert(who, n + 1);
            }
            if !key.is_empty() {
                keys.insert(key);
            }
            picked.push((*c).clone());
        }
    };
    take(&songs, &mut picked);
    if picked.len() < FEW_SONGS {
        take(&videos, &mut picked);
    }
    if picked.is_empty() {
        take(&uploads, &mut picked);
    }
    picked
        .into_iter()
        .map(|c| {
            let mut m: Map<String, Value> = c.as_object().cloned().unwrap_or_default();
            m.remove("videoType");
            Value::Object(m)
        })
        .collect()
}

/// JNI entry: ops 0 normalizeTitle, 1 artistKey, 2 recordingKey (arg = artist), 3 bestMatch (input = candidates JSON,
/// arg = {target, prefer}), 4 searchQueries, 5 bestVideoMatch, 6 videoSearchQueries, 7 pickSuggestions (arg = opts),
/// 8 matchScore (input = song, arg = {target, prefer}), 9 videoMatchScore.
pub fn match_op(op: i32, input: &str, arg: &str) -> Value {
    let parsed: Value = serde_json::from_str(input).unwrap_or(Value::Null);
    let argv: Value = serde_json::from_str(arg).unwrap_or(Value::Null);
    let prefer = s_of(&argv, "prefer").to_string();
    let list = |v: &Value| v.as_array().cloned().unwrap_or_default();
    let strings = |v: Vec<String>| Value::Array(v.into_iter().map(Value::String).collect());
    match op {
        0 => json!(normalize_title(input)),
        1 => json!(artist_key(input)),
        2 => json!(recording_key(input, arg)),
        3 => best_match(&argv["target"], &list(&parsed), &prefer),
        4 => strings(search_queries(&parsed)),
        5 => best_video_match(&argv["target"], &list(&parsed), &prefer),
        6 => strings(video_search_queries(&parsed)),
        7 => Value::Array(pick_suggestions(&list(&parsed), &argv)),
        8 => match_score(&argv["target"], &parsed, &prefer).map_or(Value::Null, |s| json!(s)),
        9 => video_match_score(&argv["target"], &parsed, &prefer).map_or(Value::Null, |s| json!(s)),
        _ => Value::Null,
    }
}

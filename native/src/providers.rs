//! The pure parts of the lyric providers (LyricsPlus, PaxSenix, KuGou, LRCLIB), ported from electron/lyrics.ts.
//! Network access lives in Kotlin; everything here maps a provider's JSON / LRC text to lyrics, or picks among hits.
//! Checked against the TypeScript original (tests/golden/providers.json).

use crate::jsutil::{is_js_space, js_trim};
use crate::lyrics::{self, Line};
use crate::jsutil::JS_S;
use crate::names::{same_name, artist_names, clean_title, names_recording, plain_words, recording_name, within_tolerance, NameCheck};
use crate::ttml::to_result;
use regex::Regex;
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

/// What the providers need to know about the playing track.
pub struct Query {
    pub title: String,
    pub artist: String,
    /// "" when unknown
    pub album: String,
    /// seconds, 0 = unknown
    pub duration: f64,
}
impl Query {
    pub fn from_json(v: &Value) -> Query {
        Query {
            title: v["title"].as_str().unwrap_or("").to_string(),
            artist: v["artist"].as_str().unwrap_or("").to_string(),
            album: v["album"].as_str().unwrap_or("").to_string(),
            duration: v["duration"].as_f64().unwrap_or(0.0),
        }
    }
}

// ---------------------------------------------------------------- JS coercions
/// JS `Number(x)` for the JSON values a provider can send (null → 0, numeric strings parse, anything else NaN).
fn js_number(v: &Value) -> f64 {
    match v {
        Value::Number(n) => n.as_f64().unwrap_or(f64::NAN),
        Value::Null => 0.0,
        Value::Bool(b) => *b as u8 as f64,
        Value::String(s) => {
            let t = js_trim(s);
            if t.is_empty() { 0.0 } else { t.parse::<f64>().unwrap_or(f64::NAN) }
        }
        _ => f64::NAN,
    }
}
fn is_nullish(v: &Value) -> bool {
    v.is_null()
}
/// JS `String(x ?? "")`.
fn js_string_or_empty(v: &Value) -> String {
    match v {
        Value::Null => String::new(),
        Value::String(s) => s.clone(),
        Value::Number(n) => n.to_string(),
        Value::Bool(b) => b.to_string(),
        Value::Array(a) => a.iter().map(|x| if x.is_null() { String::new() } else { js_string_or_empty(x) }).collect::<Vec<_>>().join(","),
        Value::Object(_) => "[object Object]".into(),
    }
}
/// `Object.values` in JS order: integer-like keys ascending first, then the rest in insertion order.
fn js_values(obj: &Map<String, Value>) -> Vec<&Value> {
    let is_index = |k: &str| k == "0" || (!k.starts_with('0') && !k.is_empty() && k.len() <= 10 && k.bytes().all(|b| b.is_ascii_digit()) && k.parse::<u64>().map_or(false, |n| n < 4294967295));
    let mut idx: Vec<(u64, &Value)> = obj.iter().filter(|(k, _)| is_index(k)).map(|(k, v)| (k.parse().unwrap(), v)).collect();
    idx.sort_by_key(|(n, _)| *n);
    idx.into_iter().map(|(_, v)| v).chain(obj.iter().filter(|(k, _)| !is_index(k)).map(|(_, v)| v)).collect()
}

fn word(start: f64, end: f64, text: &str) -> Value {
    json!({"start": start, "end": end, "text": text})
}
fn sort_by_time(lines: &mut Vec<Value>) {
    lines.sort_by(|a, b| a["time"].as_f64().partial_cmp(&b["time"].as_f64()).unwrap_or(std::cmp::Ordering::Equal));
}

// ---------------------------------------------------------------- LyricsPlus
struct W {
    start: f64,
    end: f64,
    text: String,
}

/// Glue syllables back into words — a trailing space marks the boundary; without any boundary each syllable is a word.
fn merge_plus_syllables(syllables: &[Value]) -> Vec<W> {
    let usable = |s: &Value| -> Option<(String, f64, f64)> {
        let text = s.get("text")?.as_str()?;
        if js_trim(text).is_empty() || is_nullish(s.get("time").unwrap_or(&Value::Null)) {
            return None;
        }
        let dur = s.get("duration").map_or(0.0, |d| if d.is_null() { 0.0 } else { js_number(d) });
        Some((text.to_string(), js_number(&s["time"]) / 1000.0, dur / 1000.0))
    };
    let mut words: Vec<W> = Vec::new();
    let (mut text, mut start, mut end, mut boundary) = (String::new(), 0.0f64, 0.0f64, false);
    for syl in syllables {
        let Some((raw, t, d)) = usable(syl) else { continue };
        if text.is_empty() {
            start = t;
        }
        text.push_str(js_trim(&raw));
        end = t + d;
        if raw.chars().last().map_or(false, is_js_space) {
            words.push(W { start, end: end.max(start), text: std::mem::take(&mut text) });
            boundary = true;
        }
    }
    if !text.is_empty() {
        if boundary {
            words.push(W { start, end: end.max(start), text });
        } else {
            for syl in syllables {
                let Some((raw, t, d)) = usable(syl) else { continue };
                words.push(W { start: t, end: (t + d).max(t), text: js_trim(&raw).to_string() });
            }
        }
    }
    words
}

/// `{lyrics: [...]}` of the YouLy+ backend → word-timed lines.
pub fn parse_plus_response(response: &Value) -> Vec<Value> {
    let mut out: Vec<Value> = Vec::new();
    for line in response.get("lyrics").and_then(|l| l.as_array()).map(|v| v.as_slice()).unwrap_or(&[]) {
        let Some(t) = line.get("time").filter(|t| !t.is_null()) else { continue };
        let start = js_number(t) / 1000.0;
        let syl = line.get("syllabus").and_then(|s| s.as_array()).map(|v| v.as_slice()).unwrap_or(&[]);
        let words = merge_plus_syllables(syl);
        if !words.is_empty() {
            out.push(json!({
                "time": start.min(words[0].start),
                "text": words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" "),
                "words": words.iter().map(|w| word(w.start, w.end, &w.text)).collect::<Vec<_>>(),
                "end": words.last().unwrap().end,
            }));
            continue;
        }
        let text = line.get("text").and_then(|t| t.as_str()).map(js_trim).unwrap_or("");
        if !text.is_empty() {
            let mut m = Map::new();
            m.insert("time".into(), json!(start));
            m.insert("text".into(), json!(text));
            if let Some(d) = line.get("duration").map(js_number).filter(|d| *d > 0.0 && !d.is_nan()) {
                m.insert("end".into(), json!(start + d / 1000.0));
            }
            out.push(Value::Object(m));
        }
    }
    sort_by_time(&mut out);
    out
}

// ---------------------------------------------------------------- PaxSenix
fn find_content(node: &Value) -> Option<&Vec<Value>> {
    match node {
        Value::Array(items) => items.iter().find_map(find_content),
        Value::Object(obj) => {
            if let Some(Value::Array(c)) = obj.get("content") {
                if c.iter().any(|row| (row.is_object() || row.is_array()) && row.get("timestamp").map_or(false, |t| !t.is_null())) {
                    return Some(c);
                }
            }
            js_values(obj).into_iter().find_map(find_content)
        }
        _ => None,
    }
}

fn ts(v: &Value, k: &str) -> Option<f64> {
    v.get(k).and_then(|x| if x.is_number() { x.as_f64() } else { None })
}

/// PaxSenix's structured word-timed answer (`content: [{timestamp, text: [{text, timestamp}]}]`) anywhere in the payload.
pub fn parse_pax_structured(root: &Value) -> Vec<Value> {
    let Some(rows) = find_content(root).filter(|r| !r.is_empty()) else { return Vec::new() };
    let mut out: Vec<Value> = Vec::new();
    for (i, row) in rows.iter().enumerate() {
        let (Some(start), Some(word_rows)) = (ts(row, "timestamp").map(|t| t / 1000.0), row.get("text").and_then(|t| t.as_array())) else { continue };
        let next_start = rows.get(i + 1).and_then(|r| ts(r, "timestamp")).map(|t| t / 1000.0);
        let mut words: Vec<W> = Vec::new();
        for (w, wr) in word_rows.iter().enumerate() {
            let text = wr.get("text").and_then(|t| t.as_str()).map(js_trim).unwrap_or("");
            let Some(word_start) = ts(wr, "timestamp").map(|t| t / 1000.0) else { continue };
            if text.is_empty() {
                continue;
            }
            let word_end = ts_of(word_rows.get(w + 1)).map(|t| t / 1000.0).or(next_start).unwrap_or(word_start + 0.8);
            words.push(W { start: word_start, end: word_end.max(word_start), text: text.to_string() });
        }
        if words.is_empty() {
            continue;
        }
        out.push(json!({
            "time": start.min(words[0].start),
            "text": words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" "),
            "words": words.iter().map(|w| word(w.start, w.end, &w.text)).collect::<Vec<_>>(),
            "end": next_start.unwrap_or(words.last().unwrap().end),
        }));
    }
    sort_by_time(&mut out);
    out
}
fn ts_of(v: Option<&Value>) -> Option<f64> {
    v.and_then(|v| ts(v, "timestamp"))
}

// ---------------------------------------------------------------- opening-name helpers
re!(credit_line_head, r"^[^:：]+");

/// `^[^:：]{1,40}[:：]\s*\S` — "Lyrics by：…", "作曲：…": a credit stamped like a lyric. (`{1,40}` counts UTF-16 units.)
fn is_credit_line(text: &str) -> bool {
    let Some(head) = credit_line_head().find(text) else { return false };
    let n16 = head.as_str().encode_utf16().count();
    if !(1..=40).contains(&n16) {
        return false;
    }
    let rest = &text[head.end()..];
    let mut chars = rest.chars();
    chars.next(); // the colon
    chars.any(|c| !is_js_space(c))
}

fn blank(l: &Line) -> bool {
    js_trim(&l.text).is_empty()
}

/// The "Title - Artist" line QQ and KuGou stamp at the head of a file, split at its last " - ".
fn opening_name(lines: &[Line]) -> Option<(String, String)> {
    let first = lines.iter().find(|l| !blank(l))?;
    if first.time > 2.0 {
        return None;
    }
    let text = js_trim(&first.text);
    let cut = text.rfind(" - ")?;
    if cut == 0 {
        return None;
    }
    Some((text[..cut].to_string(), text[cut + 3..].to_string()))
}

/// Whether the opening name line names the playing recording, read either way round; None when the file has none.
fn opening_name_fits(lines: &[Line], q: &Query, length: f64) -> Option<bool> {
    let (a, b) = opening_name(lines)?;
    let check = NameCheck { length, plain_text: false };
    Some(names_recording(&a, &b, &q.title, &q.artist, q.duration, &check) || names_recording(&b, &a, &q.title, &q.artist, q.duration, &check))
}

/// Index range of the lyrics without the opening name line and the credits stamped next to it or at the very end.
fn opening_bounds(lines: &[Line]) -> (usize, usize) {
    let mut start = match opening_name(lines) {
        Some(_) => lines.iter().position(|l| !blank(l)).map_or(0, |i| i + 1),
        None => 0,
    };
    while start < lines.len() && (blank(&lines[start]) || is_credit_line(&lines[start].text)) {
        start += 1;
    }
    let mut end = lines.len();
    while end > start && (blank(&lines[end - 1]) || is_credit_line(&lines[end - 1].text)) {
        end -= 1;
    }
    (start, end)
}

fn without_opening(lines: &[Line]) -> Vec<Line> {
    let (start, end) = opening_bounds(lines);
    lines[start..end].to_vec()
}

/// Portato's answer: QQ's file names its own recording in its opening line, and a file still sung after the track
/// has ended is another song's. Returns `{"plain":…}`, `{"lines":[…]}` (opening and credits removed) or null = skip this form.
fn portato_filter(body: &str, q: &Query) -> Value {
    let parsed = crate::ttml::parse_provider_any(body);
    if let Some(plain) = parsed.get("plain") {
        return json!({ "plain": plain });
    }
    let Some(vals) = parsed.get("lines").and_then(|l| l.as_array()) else { return Value::Null };
    let slim: Vec<Line> = vals
        .iter()
        .map(|v| Line { time: js_number(&v["time"]), text: v["text"].as_str().unwrap_or("").to_string(), words: None, end: None })
        .collect();
    if opening_name_fits(&slim, q, f64::NAN) == Some(false) {
        return Value::Null;
    }
    if q.duration > 0.0 && slim.iter().any(|l| !blank(l) && l.time > q.duration + LRCRED_TOLERANCE_SEC) {
        return Value::Null;
    }
    let (start, end) = opening_bounds(&slim);
    json!({ "lines": vals[start..end].to_vec() })
}

// ---------------------------------------------------------------- KuGou
re!(stamped, r"^\[[0-9]{2}:[0-9]{2}\.[0-9]{2,3}\]");
re!(credit_in_lrc, r"[^\n\r\u{2028}\u{2029}]+\][^\[]+[:：][^\n\r\u{2028}\u{2029}]+");
re!(pure_music, r"纯音乐|純音樂");
re!(tag_line_ti, &format!(r"(?i)^\[ti:(.*)\][{}]*$", crate::jsutil::JS_S));
re!(tag_line_ar, &format!(r"(?i)^\[ar:(.*)\][{}]*$", crate::jsutil::JS_S));

fn js_lines(s: &str) -> Vec<&str> {
    s.split(|c| matches!(c, '\n' | '\r' | '\u{2028}' | '\u{2029}')).collect()
}

/// KuGou's files open with 词/曲 credits and may end with some; cut both, keeping only stamped lines.
pub fn kugou_strip_credits(lrc: &str) -> String {
    let lines: Vec<&str> = lrc.split('\n').map(|l| l.strip_suffix('\r').unwrap_or(l)).filter(|l| stamped().is_match(l)).collect();
    if lines.is_empty() {
        return String::new();
    }
    let credit = |l: &str| credit_in_lrc().is_match(l);
    let head_limit = 30.min(lines.len() - 1);
    let mut head_cut = 0;
    for i in (0..=head_limit).rev() {
        if credit(lines[i]) {
            head_cut = i + 1;
            break;
        }
    }
    let body = &lines[head_cut..];
    let mut tail_cut = 0;
    if !body.is_empty() {
        for i in 0..=30.min(body.len() - 1) {
            if credit(body[body.len() - 1 - i]) {
                tail_cut = i + 1;
                break;
            }
        }
    }
    body[..body.len() - tail_cut].join("\n")
}

fn tag_value(lrc: &str, ti: bool) -> String {
    let re = if ti { tag_line_ti() } else { tag_line_ar() };
    js_lines(lrc).into_iter().find_map(|l| re.captures(l)).map_or(String::new(), |c| js_trim(&c[1]).to_string())
}

/// A downloaded KuGou file as lyrics. None for its "pure music" notice and when the file names another recording
/// (opening "Title - Artist" line, else [ti:]/[ar:] tags). `must_name`: a file that names nothing is refused.
pub fn kugou_lines(lrc: &str, q: &Query, must_name: bool, length: f64) -> Option<Vec<Line>> {
    let lines = lyrics::parse_lrc(&kugou_strip_credits(lrc));
    if lines.is_empty() || lines.iter().all(|l| blank(l) || pure_music().is_match(&l.text)) {
        return None;
    }
    let mut fits = opening_name_fits(&lyrics::parse_lrc(lrc), q, length);
    if fits.is_none() {
        let ti = tag_value(lrc, true);
        if !ti.is_empty() {
            let ar = tag_value(lrc, false);
            fits = Some(names_recording(&ti, &ar, &q.title, &q.artist, q.duration, &NameCheck { length, plain_text: false }));
        }
    }
    if fits == Some(false) || (must_name && fits != Some(true)) {
        return None;
    }
    let sung = without_opening(&lines);
    if sung.is_empty() { None } else { Some(sung) }
}

// ---------------------------------------------------------------- LRCLIB
fn lines_json(lines: &[Line]) -> Vec<Value> {
    lines.iter().map(|l| serde_json::to_value(l).unwrap()).collect()
}

fn lrclib_record(rec: &Value) -> Value {
    let non_empty = |k: &str| rec.get(k).and_then(|v| v.as_str()).filter(|s| !js_trim(s).is_empty());
    let synced = non_empty("syncedLyrics").map(lyrics::parse_lrc);
    if let Some(s) = synced.as_ref().filter(|s| s.len() >= 3) {
        return to_result("LRCLIB", &lines_json(s));
    }
    if let Some(plain) = non_empty("plainLyrics") {
        return json!({"source": "LRCLIB", "wordSynced": false, "lines": [], "plainText": plain});
    }
    match synced {
        Some(s) if !s.is_empty() => to_result("LRCLIB", &lines_json(&s)),
        _ => Value::Null,
    }
}

/// Of LRCLIB's search hits, the synced one that names the playing recording and runs closest to its length.
pub fn pick_lrclib_search_hit(results: &Value, q: &Query) -> Value {
    let Some(list) = results.as_array() else { return Value::Null };
    let synced: Vec<&Value> = list
        .iter()
        .filter(|rec| {
            rec.get("syncedLyrics").and_then(|s| s.as_str()).map_or(false, |s| !js_trim(s).is_empty())
                && names_recording(
                    &js_string_or_empty(rec.get("trackName").unwrap_or(&Value::Null)),
                    &js_string_or_empty(rec.get("artistName").unwrap_or(&Value::Null)),
                    &q.title,
                    &q.artist,
                    q.duration,
                    &NameCheck { length: js_number(rec.get("duration").unwrap_or(&Value::Null)), plain_text: false },
                )
        })
        .collect();
    if synced.is_empty() {
        return Value::Null;
    }
    let credited = !artist_names(&q.artist).is_empty();
    let seconds = js_round(q.duration);
    if seconds <= 0.0 {
        return if credited { lrclib_record(synced[0]) } else { Value::Null };
    }
    let dur = |r: &Value| js_number(r.get("duration").unwrap_or(&Value::Null));
    let near: Vec<&Value> = synced.iter().copied().filter(|r| within_tolerance(dur(r), seconds)).collect();
    if !credited && near.is_empty() {
        return Value::Null;
    }
    let pool = if near.is_empty() { &synced } else { &near };
    let dist = |r: &Value| (match r.get("duration") { Some(d) if !d.is_null() => js_number(d), _ => 1e9 } - seconds).abs();
    let mut best = pool[0];
    for b in &pool[1..] {
        if dist(b) < dist(best) {
            best = b;
        }
    }
    lrclib_record(best)
}

/// JS `Math.round`: halves round toward +∞.
fn js_round(x: f64) -> f64 {
    (x + 0.5).floor()
}

// ---------------------------------------------------------------- lrc.red / BiniLyrics
const LRCRED_TOLERANCE_SEC: f64 = 3.0;
re!(isrc_format, r"^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$");

/// `https://lrc.red/s/{ISRC}.ttml` for a well-formed ISRC only: nothing else may go into a path.
pub fn lrc_red_document(isrc: &str) -> Option<String> {
    let code = js_trim(isrc).to_uppercase();
    if isrc_format().is_match(&code) { Some(format!("https://lrc.red/s/{code}.ttml")) } else { None }
}

/// An album name without the store's " - Single" / " - EP" suffix.
fn release_name(album: &str) -> String {
    let c = clean_title(album);
    // `\s+[-–]\s+(?:single|ep)\s*$`: at least one space on each side of the dash.
    let re = Regex::new(&format!(r"(?i)[{JS_S}]+[-–][{JS_S}]+(?:single|ep)[{JS_S}]*$")).unwrap();
    re.replace(&c, "").to_string()
}

/// The playing release named as the release is (YT Music files "Despacito (Versión Pop)" as "Despacito"), only on the playing album.
fn names_release_recording(name: &str, artist: &str, album: &str, q: &Query) -> bool {
    if q.album.is_empty() || plain_words(&release_name(album)) != plain_words(&release_name(&q.album)) {
        return false;
    }
    let release = release_name(&q.album);
    let r = recording_name(&release, false);
    let t = recording_name(&q.title, false);
    !r.versions.is_empty() && t.versions.is_empty() && r.core == t.core && names_recording(name, artist, &release, &q.artist, 0.0, &NameCheck { length: f64::NAN, plain_text: false })
}

fn s_of<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(|x| x.as_str()).unwrap_or("")
}
fn num_of(v: &Value, k: &str) -> f64 {
    js_number(v.get(k).unwrap_or(&Value::Null))
}
fn num_or_undef(v: &Value, k: &str) -> f64 {
    // Number(undefined) is NaN where Number(null) is 0
    match v.get(k) { None => f64::NAN, Some(x) => js_number(x) }
}
fn cmp_f(x: f64) -> std::cmp::Ordering {
    x.partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal)
}

/// The lrc.red search hit that is the playing recording, or null when none surely is.
pub fn pick_lrc_red_hit(hits: &Value, q: &Query) -> Value {
    let Some(list) = hits.as_array() else { return Value::Null };
    let timed = q.duration > 0.0;
    if !timed && artist_names(&q.artist).is_empty() {
        return Value::Null;
    }
    let gap = |h: &Value| if timed && h.get("duration").map_or(false, |d| !d.is_null()) { (num_of(h, "duration") - q.duration).abs() } else { 0.0 };
    let album = plain_words(&release_name(&q.album));
    let from_album = |h: &Value| -> f64 { if !album.is_empty() && plain_words(&release_name(s_of(h, "album"))) == album { 0.0 } else { 1.0 } };
    let mut fits: Vec<&Value> = list
        .iter()
        .filter(|h| {
            h.is_object()
                && lrc_red_document(s_of(h, "isrc")).is_some()
                && (names_recording(s_of(h, "title"), s_of(h, "artist"), &q.title, &q.artist, q.duration, &NameCheck { length: num_or_undef(h, "duration"), plain_text: false })
                    || names_release_recording(s_of(h, "title"), s_of(h, "artist"), s_of(h, "album"), q))
                && gap(h) <= LRCRED_TOLERANCE_SEC
        })
        .collect();
    fits.sort_by(|a, b| {
        let first: f64 = from_album(a) - from_album(b);
        cmp_f(if first != 0.0 && !first.is_nan() { first } else { gap(a) - gap(b) })
    });
    fits.first().map_or(Value::Null, |h| (*h).clone())
}

/// The BiniLyrics row that IS the playing recording (see lyrics.ts for the ranking rules).
pub fn pick_lrc_red_row(rows: &Value, q: &Query) -> Value {
    let Some(list) = rows.as_array() else { return Value::Null };
    let timed = q.duration > 0.0;
    if !timed && artist_names(&q.artist).is_empty() {
        return Value::Null;
    }
    let gap = |r: &Value| if timed { (num_or_undef(r, "duration") - q.duration).abs() } else { 0.0 };
    let close = |r: &Value| !timed || gap(r) <= LRCRED_TOLERANCE_SEC;
    let video = q.album.is_empty() && recording_name(&q.title, false).versions.is_empty() && !artist_names(&q.artist).is_empty();
    let mut fits: Vec<&Value> = list
        .iter()
        .filter(|r| {
            r.is_object()
                && lrc_red_document(s_of(r, "isrc")).is_some()
                && r.get("lyricsUrl").map_or(false, |u| u.as_str().map_or(false, |s| !s.is_empty()) || (!u.is_null() && !u.is_string() && u != &json!(false) && u != &json!(0)))
                && matches!(s_of(r, "timing_type"), "word" | "line")
                && (names_recording(s_of(r, "track_name"), s_of(r, "artist_name"), &q.title, &q.artist, q.duration, &NameCheck { length: num_or_undef(r, "duration"), plain_text: false })
                    || names_release_recording(s_of(r, "track_name"), s_of(r, "artist_name"), s_of(r, "album_name"), q))
                && (close(r) || (video && !artist_names(s_of(r, "artist_name")).is_empty() && num_or_undef(r, "duration") < q.duration))
        })
        .collect();
    let album = plain_words(&release_name(&q.album));
    let from_album = |r: &Value| -> f64 { if !album.is_empty() && plain_words(&release_name(s_of(r, "album_name"))) == album { 0.0 } else { 1.0 } };
    let word = |r: &Value| if s_of(r, "timing_type") == "word" { 1.0 } else { 0.0 };
    fits.sort_by(|a, b| {
        let steps = [
            (close(b) as u8 as f64) - (close(a) as u8 as f64),
            from_album(a) - from_album(b),
            word(b) - word(a),
            gap(a) - gap(b),
        ];
        // `a || b || c`: the first step that is neither 0 nor NaN decides; the last one is returned as is.
        let decided = steps[..3].iter().copied().find(|s| *s != 0.0 && !s.is_nan()).unwrap_or(steps[3]);
        cmp_f(decided)
    });
    fits.first().map_or(Value::Null, |r| (*r).clone())
}

// ---------------------------------------------------------------- Musixmatch
fn truthy(v: &Value) -> bool {
    !(v.is_null() || v == &json!(false) || v == &json!(0) || v == &json!("") || v.as_f64().map_or(false, |f| f.is_nan()))
}

/// How well a Musixmatch track matches the playing title / artist / length.
pub fn mx_score(track: &Value, title: &str, artist: &str, seconds: f64) -> f64 {
    let mut score = 0.0;
    let name = js_trim(s_of(track, "trackName")).to_lowercase();
    let want_title = js_trim(title).to_lowercase();
    if name == want_title {
        score += 80.0;
    } else if name.contains(&want_title) || want_title.contains(&name) {
        score += 40.0;
    }
    let have_artist = js_trim(s_of(track, "artistName")).to_lowercase();
    let want_artist = js_trim(artist).to_lowercase();
    if !want_artist.is_empty() && have_artist.contains(&want_artist) {
        score += 40.0;
    }
    let len = track.get("trackLength").cloned().unwrap_or(Value::Null);
    if truthy(&len) && seconds > 0.0 {
        let diff = (js_number(&len) - seconds).abs();
        score += if diff <= 2.0 { 30.0 } else if diff <= 5.0 { 15.0 } else if diff <= 10.0 { 5.0 } else { -20.0 };
    }
    score
}

/// `Number(x) || 0`.
fn num_or_zero(v: Option<&Value>) -> f64 {
    let n = v.map_or(0.0, js_number);
    if n.is_nan() { 0.0 } else { n }
}

struct Frag {
    start: f64,
    end: f64,
    text: String,
}

/// Musixmatch's rich-sync JSON decoded without flattening it through line LRC.
pub fn parse_musixmatch_richsync(body: &str) -> Vec<Value> {
    let Ok(Value::Array(entries)) = serde_json::from_str::<Value>(body) else { return Vec::new() };
    let mut out: Vec<Value> = Vec::new();
    for entry in &entries {
        let line_start = num_or_zero(entry.get("ts"));
        let te = num_or_zero(entry.get("te"));
        let line_end = line_start.max(if te == 0.0 { line_start } else { te });
        let fragments: &[Value] = entry.get("l").and_then(|l| l.as_array()).map(|v| v.as_slice()).unwrap_or(&[]);
        let mut words: Vec<Frag> = Vec::new();
        let mut cur: Option<Frag> = None;
        let mut prev_start = line_start;
        let flush = |cur: &mut Option<Frag>, words: &mut Vec<Frag>| {
            if let Some(c) = cur.take() {
                let text = js_trim(&c.text).to_string();
                if !text.is_empty() {
                    words.push(Frag { start: c.start, end: c.start.max(c.end), text });
                }
            }
        };
        for (index, fragment) in fragments.iter().enumerate() {
            let raw = fragment.get("c").and_then(|c| c.as_str()).unwrap_or("");
            if raw.is_empty() {
                continue;
            }
            let start = line_start.max(prev_start).max(line_start + num_or_zero(fragment.get("o")));
            let next_offset = fragments.get(index + 1).filter(|f| truthy(f)).map(|f| num_or_zero(f.get("o")));
            let next = next_offset.map_or(line_end, |o| line_start + o);
            let end = start.max(line_end.min(next));
            prev_start = start;
            if raw.chars().next().map_or(false, is_js_space) {
                flush(&mut cur, &mut words);
            }
            let content = js_trim(raw);
            if !content.is_empty() {
                match cur.as_mut() {
                    None => cur = Some(Frag { start, end, text: content.to_string() }),
                    Some(c) => {
                        c.text.push_str(content);
                        c.end = end;
                    }
                }
            }
            if raw.chars().last().map_or(false, is_js_space) {
                flush(&mut cur, &mut words);
            }
        }
        flush(&mut cur, &mut words);
        let x = js_trim(&js_string_or_empty(entry.get("x").unwrap_or(&Value::Null))).to_string();
        let text = if x.is_empty() { words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ") } else { x };
        if text.is_empty() {
            continue;
        }
        let mut m = Map::new();
        m.insert("time".into(), json!(line_start.min(words.first().map_or(line_start, |w| w.start))));
        m.insert("text".into(), json!(text));
        m.insert("words".into(), Value::Array(words.iter().map(|w| word(w.start, w.end, &w.text)).collect()));
        if line_end > line_start {
            m.insert("end".into(), json!(line_end));
        }
        out.push(Value::Object(m));
    }
    sort_by_time(&mut out);
    out
}

/// Musixmatch's `mxm` subtitle JSON as LRC text, for the line-sync fallback.
pub fn mx_subtitle_to_lrc(body: &str) -> Option<String> {
    let Ok(Value::Array(lines)) = serde_json::from_str::<Value>(body) else { return None };
    let mut out: Vec<String> = Vec::new();
    for line in &lines {
        let text = js_string_or_empty(line.get("text").unwrap_or(&Value::Null));
        if js_trim(&text).is_empty() {
            continue;
        }
        let total = num_or_zero(line.get("time").and_then(|t| t.get("total")));
        let total_ms = js_round(total * 1000.0);
        let mm = (total_ms / 60000.0).floor();
        let ss = ((total_ms % 60000.0) / 1000.0).floor();
        let ms = total_ms % 1000.0;
        out.push(format!("[{:0>2}:{:0>2}.{:0>3}]{}", (mm as i64).to_string(), (ss as i64).to_string(), (ms as i64).to_string(), text));
    }
    if out.is_empty() { None } else { Some(out.join("\n")) }
}

// ---------------------------------------------------------------- Genius
re!(g_symbols, r"[♪♫★☆【】《》「」~_]");
fn g_bracket_credit() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i)[{JS_S}]*[(\[][{JS_S}]*(?:from|feat\.?|ft\.?|featuring|with|prod\.?|produced by|official|lyrical|video|audio|remix|music video|visualizer|mv|hd|4k|hq|full song)[^)\]]*[)\]]")).unwrap())
}
fn g_video_words() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i)[{JS_S}]*(?-u:\b)(?:official[{JS_S}]+(?:music[{JS_S}]+)?(?:video|audio)|lyrical(?:[{JS_S}]+video)?|full[{JS_S}]+song|4k[{JS_S}]+video|hd[{JS_S}]+video|music[{JS_S}]+video)(?-u:\b)")).unwrap())
}
fn g_prod_tail() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i)(?-u:\b)(?:prod(?:uced)?\.?(?:[{JS_S}]+by)?)[{JS_S}]+[^\n\r\u{{2028}}\u{{2029}}]*$")).unwrap())
}
fn g_spaces() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"[{JS_S}]+")).unwrap())
}

/// A title / artist reduced to what Genius's search wants.
pub fn genius_clean_query(text: &str) -> String {
    let a = g_symbols().replace_all(text, " ").to_string();
    let b = g_bracket_credit().replace_all(&a, " ").to_string();
    let c = g_video_words().replace_all(&b, " ").to_string();
    let d = g_prod_tail().replace(&c, "").to_string();
    let first = d.split(" | ").next().unwrap_or("");
    let cleaned = js_trim(&g_spaces().replace_all(first, " ")).to_string();
    if cleaned.is_empty() { js_trim(text).to_string() } else { cleaned }
}

/// The URL of the Genius search hit that is the playing song, or null.
pub fn genius_best_match(candidates: &Value, title: &str, artist: &str, q: &Query) -> Option<String> {
    let norm_title = title.to_lowercase();
    let norm_artist = artist.to_lowercase();
    let mut best_url: Option<String> = None;
    let mut best_score = 0.0;
    for item in candidates.as_array().map(|v| v.as_slice()).unwrap_or(&[]) {
        let item_title = js_string_or_empty(item.get("title").unwrap_or(&Value::Null));
        let item_artist = js_string_or_empty(item.get("artistNames").unwrap_or(&Value::Null));
        if !names_recording(&item_title, &item_artist, &q.title, &q.artist, q.duration, &NameCheck { length: f64::NAN, plain_text: true }) {
            continue;
        }
        let t = item_title.to_lowercase();
        let a = item_artist.to_lowercase();
        let title_matches = !norm_title.is_empty() && (t == norm_title || t.contains(&norm_title) || norm_title.contains(&t));
        let artist_matches = !norm_artist.is_empty() && (a == norm_artist || a.contains(&norm_artist) || norm_artist.contains(&a));
        let mut score = 0.0;
        if t == norm_title {
            score += 50.0;
        } else if title_matches {
            score += 25.0;
        }
        if artist_matches {
            score += if a == norm_artist { 40.0 } else { 20.0 };
        }
        let path = js_string_or_empty(item.get("path").unwrap_or(&Value::Null)).to_lowercase();
        if path.contains("translation") && !norm_title.contains("translation") {
            score -= 30.0;
        }
        if path.contains("türkçe") || path.contains("polskie-tlumaczenie") {
            score -= 40.0;
        }
        if path.contains("tracklist") || path.contains("album-art") {
            score -= 50.0;
        }
        if score > best_score {
            best_score = score;
            best_url = item.get("url").and_then(|u| u.as_str()).map(String::from);
        }
    }
    if best_score > 0.0 { best_url } else { None }
}

re!(g_might_like, r"(?i)[0-9]*You might also like");
re!(g_embed_tail, &format!(r"(?i)[0-9]*Embed[{}]*$", JS_S));

/// The text of a Genius page's lyric containers (joined by the caller) without the site's furniture; None when nothing is left.
pub fn genius_clean_text(joined: &str) -> Option<String> {
    let spaced: String = joined.chars().map(|c| if matches!(c, '\u{A0}' | '\u{200B}' | '\u{FEFF}') { ' ' } else { c }).collect();
    let a = js_trim(&g_might_like().replace_all(&spaced, "")).to_string();
    let b = js_trim(&g_embed_tail().replace(&a, "")).to_string();
    if b.is_empty() { None } else { Some(b) }
}

// ---------------------------------------------------------------- embedded lyrics tag
/// A local file's own lyrics tag when it is timed LRC: `{source, wordSynced, synced, plain: null}` or null.
pub fn embedded_lrc(raw: &str) -> Value {
    let word = lyrics::parse_enhanced_lrc(raw);
    let lines = if word.is_empty() { lyrics::parse_lrc(raw) } else { word };
    let r = to_result("this file", &lines_json(&lines));
    let has_text = r["lines"].as_array().map_or(false, |l| l.iter().any(|x| !js_trim(x["text"].as_str().unwrap_or("")).is_empty()));
    if has_text {
        json!({"source": r["source"], "wordSynced": r["wordSynced"], "synced": r["lines"], "plain": null})
    } else {
        Value::Null
    }
}

// ---------------------------------------------------------------- small query helpers
fn apple_clean_re() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i)[{JS_S}]*[(\[](?:official|video|audio|lyrics?|visualizer|hd|hq|4k|remaster[A-Za-z0-9_]*|live|version|feat\.?|ft\.?)[^)\]]*[)\]]")).unwrap())
}

/// Apple's search wants no "(Official Video)"-style brackets in the artist / title.
pub fn apple_clean(s: &str) -> String {
    js_trim(&apple_clean_re().replace_all(s, "")).to_string()
}

re!(paren_group, r"[(（][^\n\r\u{2028}\u{2029}]*?[)）]");

/// `s.replace(/[(（].*?[)）]/g, "").trim() || s` — KuGou's keyword without bracketed asides.
pub fn kugou_strip_paren(s: &str) -> String {
    let t = js_trim(&paren_group().replace_all(s, "")).to_string();
    if t.is_empty() { s.to_string() } else { t }
}

/// Whether two titles are the same recording by name (version words included).
pub fn same_recording_name(a: &str, b: &str) -> bool {
    same_name(&recording_name(a, false), &recording_name(b, false))
}

// ---------------------------------------------------------------- JNI-facing dispatcher
/// op 0 LyricsPlus response, 1 PaxSenix payload, 2 KuGou file (`arg` = {title,artist,duration,mustName,length}),
/// 3 LRCLIB search hits (`arg` = query JSON), 4 LRCLIB record → result.
pub fn provider_op(op: i32, input: &str, arg: &str) -> Value {
    let parsed = || serde_json::from_str::<Value>(input).unwrap_or(Value::Null);
    let argv: Value = serde_json::from_str(arg).unwrap_or(Value::Null);
    match op {
        0 => Value::Array(parse_plus_response(&parsed())),
        1 => Value::Array(parse_pax_structured(&parsed())),
        2 => {
            let q = Query::from_json(&argv);
            let length = argv.get("length").map_or(f64::NAN, js_number);
            match kugou_lines(input, &q, argv["mustName"].as_bool().unwrap_or(false), length) {
                Some(l) => Value::Array(lines_json(&l)),
                None => Value::Null,
            }
        }
        3 => pick_lrclib_search_hit(&parsed(), &Query::from_json(&argv)),
        4 => lrclib_record(&parsed()),
        5 => lrc_red_document(input).map_or(Value::Null, Value::String),
        6 => pick_lrc_red_hit(&parsed(), &Query::from_json(&argv)),
        7 => pick_lrc_red_row(&parsed(), &Query::from_json(&argv)),
        8 => json!(mx_score(&parsed(), s_of(&argv, "title"), s_of(&argv, "artist"), num_of(&argv, "seconds"))),
        9 => Value::Array(parse_musixmatch_richsync(input)),
        10 => mx_subtitle_to_lrc(input).map_or(Value::Null, Value::String),
        11 => json!(genius_clean_query(input)),
        12 => {
            // `title` / `artist` are the cleaned search terms; the playing track itself arrives as qTitle / qArtist.
            let q = Query { title: s_of(&argv, "qTitle").into(), artist: s_of(&argv, "qArtist").into(), album: String::new(), duration: num_of(&argv, "duration") };
            genius_best_match(&parsed(), s_of(&argv, "title"), s_of(&argv, "artist"), &q).map_or(Value::Null, Value::String)
        }
        13 => genius_clean_text(input).map_or(Value::Null, Value::String),
        14 => embedded_lrc(input),
        15 => json!(same_recording_name(input, arg)),
        16 => json!(apple_clean(input)),
        17 => json!(kugou_strip_paren(input)),
        18 => portato_filter(input, &Query::from_json(&argv)),
        _ => Value::Null,
    }
}

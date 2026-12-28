//! Apple-style TTML parsing and the provider-payload sniffing around it, ported from electron/lyrics.ts
//! (`parseTtml`, `parseProviderAny`, `providerExtractString`, `toResult`, `withInstrumentalGaps`).
//! Checked against the TypeScript original (tests/golden/ttml.json). All times are SECONDS.

use crate::jsutil::{collapse_spaces, is_js_space, js_trim, js_trim_start, JS_S};
use crate::lyrics::{self, decode_entities};
use regex::Regex;
use serde_json::{json, Map, Value};
use std::sync::OnceLock;

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new(&$pat).unwrap())
        }
    };
}

// `(?-u:\b)` is the ASCII word boundary JS uses; `\s` becomes the JS whitespace class.
re!(roles_roman, r#"(?:ttm:role|x-role)\s*=\s*"x-roman""#.replace(r"\s", &format!("[{JS_S}]")));
re!(roles_side, r#"(?:ttm:role|x-role)\s*=\s*"(?:x-translation|x-roman)""#.replace(r"\s", &format!("[{JS_S}]")));
re!(roles_bg, r#"(?:ttm:role|x-role)\s*=\s*"x-bg""#.replace(r"\s", &format!("[{JS_S}]")));
re!(p_blocks, r"<p(?-u:\b)[^>]*>(?s:.)*?</p>|<p(?-u:\b)[^>]*/>");
re!(p_open, r"<p(?-u:\b)([^>]*)>");
re!(itunes_key, format!(r#"itunes:key[{JS_S}]*=[{JS_S}]*"([^"]+)""#));
re!(tokens, r"<span(?-u:\b)([^>]*)>|</span>|<[^>]*>|[^<]+");
re!(self_closing, format!(r"/[{JS_S}]*$"));
re!(transl_block, r"<transliteration(?-u:\b)[^>]*>((?s:.)*?)</transliteration>");
re!(transl_text, format!(r#"<text(?-u:\b)[^>]*(?-u:\b)for[{JS_S}]*=[{JS_S}]*"([^"]+)"[^>]*>((?s:.)*?)</text>"#));
re!(begin_attr, format!(r#"begin[{JS_S}]*=[{JS_S}]*"([^"]+)""#));
re!(end_attr, format!(r#"end[{JS_S}]*=[{JS_S}]*"([^"]+)""#));
re!(tags, r"<[^>]+>");
re!(ms_time, r"^([0-9]+(?:\.[0-9]+)?)ms$");
re!(num_part, r"^[0-9]+(\.[0-9]+)?$");
re!(tt_escaped, r"(?i)&lt;(?:tt[\s>]|/tt)".replace(r"\s", &format!("[{JS_S}]")));
re!(tt_tag, r"(?i)<tt[\s>]".replace(r"\s", &format!("[{JS_S}]")));
re!(tag_meta_line, r"^\[[A-Za-z]+:[^\n\r\u{2028}\u{2029}]*\]$");
re!(unavailable, r"(?i)(?-u:\b)(?:lyrics? (?:not found|unavailable)|error)(?-u:\b)");

fn plain_text(markup: &str) -> String {
    collapse_spaces(&decode_entities(&tags().replace_all(markup, "")))
}

/// TTML time → seconds: "27.395", "12.5s", "800ms", "H:MM:SS.mmm", "M:SS.mmm", "02:39".
fn attr_time_seconds(attrs: &str, name: &str) -> Option<f64> {
    let re = if name == "begin" { begin_attr() } else { end_attr() };
    let v = js_trim(re.captures(attrs)?.get(1)?.as_str()).to_string();
    if let Some(m) = ms_time().captures(&v) {
        return Some(m[1].parse::<f64>().ok()? / 1000.0);
    }
    let body = v.strip_suffix('s').unwrap_or(&v);
    let parts: Vec<&str> = body.split(':').collect();
    if parts.len() > 3 || !parts.iter().all(|p| num_part().is_match(p)) {
        return None;
    }
    Some(parts.iter().fold(0.0, |sum, p| sum * 60.0 + p.parse::<f64>().unwrap_or(0.0)))
}

struct Piece {
    begin: f64,
    end: Option<f64>,
    text: String,
    boundary: bool,
}
#[derive(Clone)]
struct W {
    start: f64,
    end: f64,
    text: String,
}

fn starts_with_space(t: &str) -> bool {
    t.chars().next().map_or(false, is_js_space)
}
fn ends_with_space(t: &str) -> bool {
    t.chars().last().map_or(false, is_js_space)
}

fn pieces_to_words(timed: &[Piece]) -> Vec<W> {
    let mut words: Vec<W> = Vec::new();
    let mut cur: Option<W> = None;
    let close = |cur: &mut Option<W>, words: &mut Vec<W>| {
        if let Some(c) = cur.take() {
            words.push(W { start: c.start, end: c.end, text: js_trim(&c.text).to_string() });
        }
    };
    for sp in timed {
        if sp.text.is_empty() {
            continue;
        }
        if cur.is_none() || sp.boundary || starts_with_space(&sp.text) {
            close(&mut cur, &mut words);
            cur = Some(W { start: sp.begin, end: sp.end.unwrap_or(sp.begin), text: sp.text.clone() });
        } else if let Some(c) = cur.as_mut() {
            c.text.push_str(&sp.text);
            c.end = sp.end.unwrap_or(c.end);
        }
        if cur.as_ref().map_or(false, |c| ends_with_space(&c.text)) {
            close(&mut cur, &mut words);
        }
    }
    close(&mut cur, &mut words);
    if words.iter().filter(|w| !w.text.is_empty()).count() <= 1 && timed.len() > 1 {
        words.clear();
        for sp in timed {
            if js_trim(&sp.text).is_empty() {
                continue;
            }
            words.push(W { start: sp.begin, end: sp.end.unwrap_or(sp.begin).max(sp.begin), text: js_trim(&sp.text).to_string() });
        }
    }
    let mut clean: Vec<W> = words.into_iter().filter(|w| !w.text.is_empty()).collect();
    for w in clean.iter_mut() {
        if w.end < w.start {
            w.end = w.start;
        }
    }
    clean
}

fn words_json(ws: &[W]) -> Value {
    Value::Array(ws.iter().map(|w| json!({"start": w.start, "end": w.end, "text": w.text})).collect())
}

struct Span {
    id: usize,
    begin: Option<f64>,
    skip: bool,
    bg: bool,
    in_bg: bool,
    roman: bool,
    end: Option<f64>,
}

/// Apple Music TTML, word-timed; see the TypeScript original for the format notes.
pub fn parse_ttml(ttml: &str) -> Vec<Value> {
    let mut lines: Vec<(f64, Value)> = Vec::new();
    // Head transliterations keyed by itunes:key.
    let mut romans: Vec<(String, String)> = Vec::new();
    if let Some(block) = transl_block().captures(ttml).and_then(|c| c.get(1)) {
        for m in transl_text().captures_iter(block.as_str()) {
            let text = plain_text(&m[2]);
            if !text.is_empty() {
                // Map.set: a repeated key keeps its slot and takes the new text.
                match romans.iter_mut().find(|(k, _)| *k == m[1]) {
                    Some(slot) => slot.1 = text,
                    None => romans.push((m[1].to_string(), text)),
                }
            }
        }
    }
    for block in p_blocks().find_iter(ttml).map(|m| m.as_str()) {
        let Some(open) = p_open().captures(block) else { continue };
        let attrs = open.get(1).map_or("", |m| m.as_str());
        if roles_side().is_match(attrs) {
            continue;
        }
        let Some(begin) = attr_time_seconds(attrs, "begin") else { continue };
        let end = attr_time_seconds(attrs, "end");
        let key = itunes_key().captures(attrs).map(|c| c[1].to_string());

        let mut main: Vec<Piece> = Vec::new();
        let mut backing: Vec<Piece> = Vec::new();
        let mut stack: Vec<Span> = Vec::new();
        // `owner` is the identity of the span that last received text (JS compares object identity, not depth).
        let mut owner: Option<usize> = None;
        let mut next_id = 0usize;
        let mut gap = String::new();
        let mut all = String::new();
        let mut roman = String::new();
        for t in tokens().captures_iter(block) {
            let tag = t.get(0).unwrap().as_str();
            if tag.starts_with("<span") {
                // JS reads t[1] even when the token was matched by the generic tag branch (e.g. "<spanx>"): then it is the string "undefined".
                let a = t.get(1).map_or("undefined", |m| m.as_str());
                if self_closing().is_match(a) {
                    continue;
                }
                let parent = stack.last();
                next_id += 1;
                let span = Span {
                    id: next_id,
                    begin: attr_time_seconds(a, "begin"),
                    end: attr_time_seconds(a, "end"),
                    skip: parent.map_or(false, |p| p.skip) || roles_side().is_match(a),
                    bg: roles_bg().is_match(a),
                    in_bg: parent.map_or(false, |p| p.in_bg) || roles_bg().is_match(a),
                    roman: parent.map_or(false, |p| p.roman) || roles_roman().is_match(a),
                };
                if span.bg {
                    gap.push(' ');
                }
                stack.push(span);
            } else if tag == "</span>" {
                if stack.pop().map_or(false, |s| s.bg) {
                    gap.push(' ');
                }
            } else if !tag.starts_with('<') {
                let Some(top_idx) = stack.len().checked_sub(1) else {
                    // No span open: text outside any span is gap text.
                    all.push_str(tag);
                    gap.push_str(tag);
                    continue;
                };
                let top = &stack[top_idx];
                if top.roman {
                    roman.push_str(tag);
                }
                if top.skip {
                    continue;
                }
                all.push_str(tag);
                match top.begin {
                    None => gap.push_str(tag),
                    Some(b) => {
                        let into = if top.in_bg { &mut backing } else { &mut main };
                        if owner == Some(top.id) && !into.is_empty() {
                            into.last_mut().unwrap().text.push_str(&decode_entities(tag));
                        } else {
                            into.push(Piece { begin: b, end: top.end, text: decode_entities(tag), boundary: gap.chars().any(is_js_space) });
                            owner = Some(top.id);
                            gap.clear();
                        }
                    }
                }
            } else if stack.last().map_or(true, |s| s.begin.is_none()) {
                gap.push(' ');
            }
        }
        let roman_text = key.as_ref().and_then(|k| romans.iter().find(|(kk, _)| kk == k).map(|(_, v)| v.clone())).or_else(|| {
            let p = plain_text(&roman);
            if p.is_empty() { None } else { Some(p) }
        });

        if main.is_empty() && backing.is_empty() {
            let text = js_trim(&decode_entities(&all)).to_string();
            if text.is_empty() {
                continue;
            }
            let mut m = Map::new();
            m.insert("time".into(), json!(begin));
            m.insert("text".into(), json!(text));
            if let Some(e) = end.filter(|e| *e > begin) {
                m.insert("end".into(), json!(e));
            }
            if let Some(r) = roman_text {
                m.insert("roman".into(), json!(r));
            }
            lines.push((begin, Value::Object(m)));
            continue;
        }

        let mut words = pieces_to_words(&main);
        let mut bg_words = pieces_to_words(&backing);
        if words.is_empty() {
            words = std::mem::take(&mut bg_words);
        }
        if words.is_empty() {
            continue;
        }
        let first_start = words[0].start.min(bg_words.first().map_or(f64::INFINITY, |w| w.start));
        let last_end = words.last().unwrap().end.max(bg_words.last().map_or(0.0, |w| w.end));
        let time = begin.min(first_start);
        let mut m = Map::new();
        m.insert("time".into(), json!(time));
        m.insert("text".into(), json!(words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ")));
        m.insert("words".into(), words_json(&words));
        m.insert("end".into(), json!(end.filter(|e| *e > begin).unwrap_or(last_end)));
        if !bg_words.is_empty() {
            m.insert("bg".into(), json!({"text": bg_words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" "), "words": words_json(&bg_words)}));
        }
        if let Some(r) = roman_text {
            m.insert("roman".into(), json!(r));
        }
        lines.push((time, Value::Object(m)));
    }
    lines.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap_or(std::cmp::Ordering::Equal));
    lines.into_iter().map(|(_, v)| v).collect()
}

// ------------------------------------------------------------------------------------------------
// provider payload sniffing
// ------------------------------------------------------------------------------------------------

const PROVIDER_CONTENT_KEYS: [&str; 15] = [
    "ttml", "ttmlContent", "lyrics", "lyricContent", "lrc", "content", "text", "plainLyrics", "syncedLyrics", "line", "lines", "lyric", "data", "result", "response",
];

fn provider_extract_string(el: &Value, depth: u32) -> Option<String> {
    if depth > 6 || el.is_null() {
        return None;
    }
    match el {
        Value::String(s) => {
            let text = js_trim(s);
            if text.is_empty() {
                return None;
            }
            if (text.starts_with('{') && text.ends_with('}')) || (text.starts_with('[') && text.ends_with(']')) {
                return match serde_json::from_str::<Value>(text) {
                    Ok(v) => provider_extract_string(&v, depth + 1),
                    Err(_) => Some(text.to_string()),
                };
            }
            Some(text.to_string())
        }
        Value::Array(items) => {
            let parts: Vec<String> = items.iter().filter_map(|v| provider_extract_string(v, depth + 1)).collect();
            if parts.is_empty() { None } else { Some(parts.join("\n")) }
        }
        Value::Object(obj) => {
            if obj.get("isError") == Some(&Value::Bool(true)) || obj.get("ok") == Some(&Value::Bool(false)) {
                return None;
            }
            match obj.get("error") {
                None | Some(Value::Null) | Some(Value::Bool(false)) => {}
                Some(Value::String(s)) if s.is_empty() || s == "false" => {}
                Some(_) => return None,
            }
            for key in PROVIDER_CONTENT_KEYS {
                if let Some(v) = obj.get(key) {
                    if let Some(found) = provider_extract_string(v, depth + 1) {
                        return Some(found);
                    }
                }
            }
            match obj.get("metadata") {
                Some(m @ Value::Object(_)) => provider_extract_string(m, depth + 1),
                _ => None,
            }
        }
        _ => None,
    }
}

/// `{"lines": [...]}` for synced lyrics, `{"plain": "..."}` for untimed text, null when nothing usable.
pub fn parse_provider_any(raw: &str) -> Value {
    let mut value = js_trim(raw.strip_prefix('\u{FEFF}').unwrap_or(raw)).to_string();
    if value.starts_with("```") {
        let mut lines: Vec<&str> = split_lines(&value);
        if lines.len() > 1 && js_trim(lines[lines.len() - 1]) == "```" {
            lines.pop();
        }
        value = js_trim(&lines[1.min(lines.len())..].join("\n")).to_string();
    }
    if value.is_empty() {
        return Value::Null;
    }
    let mut content = value.clone();
    if let Ok(parsed) = serde_json::from_str::<Value>(&value) {
        match provider_extract_string(&parsed, 0) {
            Some(x) => content = x,
            None => return Value::Null,
        }
    }
    if tt_escaped().is_match(&content) {
        content = decode_entities(&content);
    }
    if tt_tag().is_match(&content) || content.to_lowercase().contains("http://www.w3.org/ns/ttml") {
        let ttml = parse_ttml(&content);
        if !ttml.is_empty() {
            return json!({"lines": ttml});
        }
    }
    if lyrics::karaoke_looks_like(&content) {
        let k = lyrics::parse_karaoke_lrc(&content);
        if !k.is_empty() {
            return json!({"lines": k});
        }
    }
    if js_trim_start(&content).starts_with('<') {
        return Value::Null;
    }
    let enhanced = lyrics::parse_enhanced_lrc(&content);
    if !enhanced.is_empty() {
        return json!({"lines": enhanced});
    }
    let lrc = lyrics::parse_lrc(&content);
    if !lrc.is_empty() {
        return json!({"lines": lrc});
    }
    if unavailable().is_match(&content) {
        return Value::Null;
    }
    let plain = split_lines(&content)
        .into_iter()
        .map(js_trim)
        .filter(|l| !l.is_empty())
        .filter(|l| !tag_meta_line().is_match(l))
        .collect::<Vec<_>>()
        .join("\n");
    if plain.is_empty() { Value::Null } else { json!({"plain": plain}) }
}

/// JS `split(/\r?\n/)`.
fn split_lines(s: &str) -> Vec<&str> {
    s.split('\n').map(|l| l.strip_suffix('\r').unwrap_or(l)).collect()
}

// ------------------------------------------------------------------------------------------------
// result shaping
// ------------------------------------------------------------------------------------------------

fn f(v: &Value, k: &str) -> Option<f64> {
    v.get(k).and_then(|x| x.as_f64())
}

fn line_end_sec(line: &Value, next_start: f64) -> f64 {
    if let Some(e) = f(line, "end") {
        return e;
    }
    if let Some(w) = line.get("words").and_then(|w| w.as_array()).and_then(|w| w.last()) {
        if let Some(e) = f(w, "end") {
            return e;
        }
    }
    let t = f(line, "time").unwrap_or(0.0);
    t + 8.0f64.min(2.0f64.max(next_start - t))
}

/// Insert gap markers where ≥5 s of nobody sings.
pub fn with_instrumental_gaps(lines: &[Value]) -> Vec<Value> {
    let mut out = Vec::with_capacity(lines.len());
    for (i, line) in lines.iter().enumerate() {
        out.push(line.clone());
        let Some(next) = lines.get(i + 1) else { break };
        let next_time = f(next, "time").unwrap_or(0.0);
        let end = line_end_sec(line, next_time);
        if next_time - end >= 5.0 {
            out.push(json!({"time": end, "text": "", "gap": true}));
        }
    }
    out
}

/// A provider answer: `{source, wordSynced, lines}` / `{source, wordSynced:false, lines:[], plainText}` / null.
pub fn to_result(source: &str, lines: &[Value]) -> Value {
    if lines.is_empty() {
        return Value::Null;
    }
    let has_time = lines.iter().any(|l| f(l, "time").unwrap_or(0.0) > 0.0 || l.get("words").and_then(|w| w.as_array()).map_or(false, |w| !w.is_empty()));
    if !has_time {
        let plain = lines.iter().map(|l| js_trim(l["text"].as_str().unwrap_or("")).to_string()).filter(|t| !t.is_empty()).collect::<Vec<_>>().join("\n");
        return if plain.is_empty() { Value::Null } else { json!({"source": source, "wordSynced": false, "lines": [], "plainText": plain}) };
    }
    let word_synced = lines.iter().any(|l| l.get("words").and_then(|w| w.as_array()).map_or(false, |w| !w.is_empty()));
    json!({"source": source, "wordSynced": word_synced, "lines": with_instrumental_gaps(lines)})
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn times() {
        assert_eq!(attr_time_seconds(r#" begin="1:02.5" "#, "begin"), Some(62.5));
        assert_eq!(attr_time_seconds(r#"end="800ms""#, "end"), Some(0.8));
        assert_eq!(attr_time_seconds(r#"begin="1:2:3:4""#, "begin"), None);
    }
}

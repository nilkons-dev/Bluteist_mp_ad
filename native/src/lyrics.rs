//! LRC / enhanced-LRC / karaoke (QRC, YRC) parsing, ported from electron/lyrics.ts. All timings are SECONDS.
//! Checked against the TypeScript original with golden fixtures (tests/golden/lyrics.json, produced by running the
//! original functions), so behaviour is identical, quirks included.

use regex::{Captures, Regex};
use serde::Serialize;
use std::sync::OnceLock;

#[derive(Serialize, Debug, Clone, PartialEq)]
pub struct Word {
    pub start: f64,
    pub end: f64,
    pub text: String,
}

#[derive(Serialize, Debug, Clone, PartialEq)]
pub struct Line {
    pub time: f64,
    pub text: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub words: Option<Vec<Word>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub end: Option<f64>,
}

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new($pat).unwrap())
        }
    };
}

re!(hex_ent, r"&#x([0-9a-fA-F]+);");
re!(dec_ent, r"&#([0-9]+);");
re!(lrc_line, r"^\[([0-9]{1,3}):([0-9]{2})[.:]([0-9]{2,3})\](.*)$");
re!(inline_stamp, r"<[0-9]{1,3}:[0-9]{2}[.:][0-9]{2,3}>");
re!(word_stamp, r"<([0-9]{1,3}):([0-9]{2})[.:]([0-9]{2,3})>([^<]*)");
re!(karaoke_line, r"^\[([0-9]{1,8}),([0-9]{1,8})\](.*)$");
re!(k_prefix, r"\(([0-9]{1,8}),([0-9]{1,8})(?:,[0-9]{1,8})?\)([^()]*)");
re!(k_suffix, r"([^()]*)\(([0-9]{1,8}),([0-9]{1,8})(?:,[0-9]{1,8})?\)");
re!(k_word_time, r"\([0-9]{1,8},[0-9]{1,8}(?:,[0-9]{1,8})?\)");
re!(k_lookslike_a, r"\([0-9]{1,8},[0-9]{1,8}(?:,[0-9]{1,8})?\)[^()]");
re!(k_lookslike_b, r"[^()]\([0-9]{1,8},[0-9]{1,8}(?:,[0-9]{1,8})?\)");
re!(lyric_content, r#"(?i)LyricContent\s*=\s*"([^"]*)""#);

use crate::jsutil::js_trim;

fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

pub(crate) fn decode_entities(s: &str) -> String {
    let s = hex_ent().replace_all(s, |c: &Captures| {
        u32::from_str_radix(&c[1], 16).ok().and_then(char::from_u32).map(String::from).unwrap_or_else(|| c[0].to_string())
    });
    let s = dec_ent().replace_all(&s, |c: &Captures| {
        c[1].parse::<u32>().ok().and_then(char::from_u32).map(String::from).unwrap_or_else(|| c[0].to_string())
    });
    s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}

/// [mm:ss.xx] or [mm:ss.xxx] -> milliseconds. Hundredths (two digits) get x10.
fn stamp_ms(min: &str, sec: &str, frac: &str) -> f64 {
    let m: f64 = min.parse().unwrap_or(0.0);
    let s: f64 = sec.parse().unwrap_or(0.0);
    let f: f64 = if frac.len() == 2 { format!("{frac}0") } else { frac.to_string() }.parse().unwrap_or(0.0);
    (m * 60.0 + s) * 1000.0 + f
}

fn lines_of(raw: &str) -> impl Iterator<Item = &str> {
    raw.split('\n').map(|l| l.strip_suffix('\r').unwrap_or(l))
}

pub fn parse_lrc(lrc: &str) -> Vec<Line> {
    let mut rows: Vec<Line> = Vec::new();
    for raw in lines_of(lrc) {
        let Some(m) = lrc_line().captures(js_trim(raw)) else { continue };
        let stripped = inline_stamp().replace_all(&m[4], "");
        let text = decode_entities(js_trim(&stripped));
        rows.push(Line { time: stamp_ms(&m[1], &m[2], &m[3]) / 1000.0, text, words: None, end: None });
    }
    rows.sort_by(|a, b| a.time.partial_cmp(&b.time).unwrap());
    rows
}

pub fn parse_enhanced_lrc(lrc: &str) -> Vec<Line> {
    struct Row {
        time: f64,
        words: Vec<(f64, String)>,
        plain: String,
    }
    let mut rows: Vec<Row> = Vec::new();
    for raw in lines_of(lrc) {
        let Some(m) = lrc_line().captures(js_trim(raw)) else { continue };
        let time = stamp_ms(&m[1], &m[2], &m[3]) / 1000.0;
        let rest = decode_entities(&m[4]);
        let words = word_stamp()
            .captures_iter(&rest)
            .map(|w| (stamp_ms(&w[1], &w[2], &w[3]) / 1000.0, js_trim(&w[4]).to_string()))
            .collect();
        let plain = js_trim(&inline_stamp().replace_all(&rest, "")).to_string();
        rows.push(Row { time, words, plain });
    }
    rows.sort_by(|a, b| a.time.partial_cmp(&b.time).unwrap());
    if !rows.iter().any(|r| !r.words.is_empty()) {
        return vec![]; // ordinary LRC, not rich
    }
    let mut out = Vec::new();
    for i in 0..rows.len() {
        let row = &rows[i];
        if row.words.is_empty() {
            if !row.plain.is_empty() {
                out.push(Line { time: row.time, text: row.plain.clone(), words: None, end: None });
            }
            continue;
        }
        let line_end = rows.get(i + 1).map(|r| r.time).unwrap_or(row.words.last().unwrap().0 + 4.0);
        // filter() keeps the original index for "next word", exactly as the TS does (row.words[wi + 1] after filtering)
        let kept: Vec<&(f64, String)> = row.words.iter().filter(|w| !w.1.is_empty()).collect();
        let mut words: Vec<Word> = kept
            .iter()
            .enumerate()
            .map(|(wi, w)| Word { start: w.0, end: row.words.get(wi + 1).map(|n| n.0).unwrap_or(line_end), text: w.1.clone() })
            .collect();
        if words.is_empty() {
            continue;
        }
        for w in words.iter_mut() {
            if w.end < w.start {
                w.end = w.start;
            }
        }
        let text = words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ");
        out.push(Line { time: row.time.min(words[0].start), text, end: Some(words.last().unwrap().end), words: Some(words) });
    }
    out
}

fn karaoke_content(raw: &str) -> String {
    match lyric_content().captures(raw) {
        None => raw.to_string(),
        Some(m) => m[1].replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&"),
    }
}

pub fn karaoke_looks_like(raw: &str) -> bool {
    for source in lines_of(&karaoke_content(raw)).map(|s| s.to_string()).collect::<Vec<_>>() {
        if let Some(m) = karaoke_line().captures(js_trim(&source)) {
            if k_lookslike_a().is_match(&m[3]) || k_lookslike_b().is_match(&m[3]) {
                return true;
            }
        }
    }
    false
}

pub fn parse_karaoke_lrc(raw: &str) -> Vec<Line> {
    struct P {
        start: f64,
        dur: f64,
        text: String,
    }
    let mut rows: Vec<Line> = Vec::new();
    let content = karaoke_content(raw);
    for source in lines_of(&content) {
        let Some(m) = karaoke_line().captures(js_trim(source)) else { continue };
        let line_start = m[1].parse::<f64>().unwrap_or(0.0) / 1000.0;
        let line_dur = m[2].parse::<f64>().unwrap_or(0.0) / 1000.0;
        let body = m.get(3).unwrap().as_str();
        let prefixed: Vec<P> = k_prefix()
            .captures_iter(body)
            .map(|w| P { start: w[1].parse::<f64>().unwrap() / 1000.0, dur: w[2].parse::<f64>().unwrap() / 1000.0, text: decode_entities(&w[3]) })
            .collect();
        let suffixed: Vec<P> = k_suffix()
            .captures_iter(body)
            .map(|w| P { start: w[2].parse::<f64>().unwrap() / 1000.0, dur: w[3].parse::<f64>().unwrap() / 1000.0, text: decode_entities(&w[1]) })
            .collect();
        let len = |l: &Vec<P>| l.iter().map(|w| utf16_len(&w.text)).sum::<usize>();
        let picked = if len(&prefixed) >= len(&suffixed) { prefixed } else { suffixed };
        let mut words = Vec::new();
        for w in &picked {
            let text = js_trim(&w.text);
            if text.is_empty() {
                continue;
            }
            words.push(Word { start: w.start, end: (w.start + w.dur).max(w.start), text: text.to_string() });
        }
        if words.is_empty() {
            continue;
        }
        let text = decode_entities(&k_word_time().replace_all(body, "")).trim().to_string();
        let text = js_trim(&text).to_string();
        if text.is_empty() {
            continue;
        }
        let end = if line_dur > 0.0 { line_start + line_dur } else { words.last().unwrap().end };
        rows.push(Line { time: line_start.min(words[0].start), text, end: Some(end), words: Some(words) });
    }
    rows.sort_by(|a, b| a.time.partial_cmp(&b.time).unwrap());
    rows
}

/// Entry point shared by JNI and tests. Never panics on odd input: a bad mode or empty text gives "[]".
pub fn parse_to_json(raw: &str, mode: i32) -> String {
    let lines = match mode {
        0 => parse_lrc(raw),
        1 => parse_enhanced_lrc(raw),
        2 => parse_karaoke_lrc(raw),
        3 => return karaoke_looks_like(raw).to_string(),
        _ => vec![],
    };
    serde_json::to_string(&lines).unwrap_or_else(|_| "[]".to_string())
}

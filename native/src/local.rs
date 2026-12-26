//! Local library pure logic — port of the filesystem-free parts of `electron/local-library.ts`:
//! track ids, file-name titles, the non-music filter, folder-path normalisation and `seedLibraryFromIndex`.
//! POSIX paths only (Android). Relative inputs resolve against "/" (the Android app never passes any).

use crate::jsutil::{js_trim, JS_S};
use regex::Regex;
use serde_json::{json, Map, Value};
use sha1::{Digest, Sha1};
use std::collections::HashSet;
use std::sync::OnceLock;

const MIN_DURATION_SEC: i64 = 30;

const NON_MUSIC_PATHS: [&str; 14] = [
    "recordings", "voice recorder", "sound_recorder", "voicenotes", "whatsapp voice notes", "telegram", "screen recorder",
    "call recordings", "call_rec", "alarms", "notifications", "ringtones", "podcasts", "audiobooks",
];
const NON_MUSIC_NAMES: [&str; 8] = ["voice", "recording", "record_", "call_", "memo", "note", "audio_", "clip"];

fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

/// `crypto.createHash("sha1").update(p.toLowerCase()).digest("hex").slice(0, 16)`
pub fn hash_path(p: &str) -> String {
    let d = Sha1::digest(p.to_lowercase().as_bytes());
    d.iter().take(8).map(|b| format!("{b:02x}")).collect()
}

pub fn is_non_music(rel_path: &str, file_name: &str) -> bool {
    let rp = rel_path.to_lowercase();
    if NON_MUSIC_PATHS.iter().any(|f| rp.contains(f)) {
        return true;
    }
    let name = file_name.to_lowercase();
    NON_MUSIC_NAMES.iter().any(|f| name.starts_with(f) || name.contains(&format!(" {f} ")))
}

fn dash_re() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| {
        let nl = r"\n\r\x{2028}\x{2029}";
        Regex::new(&format!("^([^{nl}]*?)[{JS_S}]*[-–][{JS_S}]*([^{nl}]+)$")).unwrap()
    })
}

/// `titleFromFile`: (title, artist?)
pub fn title_from_file(file_name: &str) -> (String, Option<String>) {
    let stem0 = match file_name.rfind('.') {
        Some(i) if i + 1 < file_name.len() => &file_name[..i],
        _ => file_name,
    };
    let stem_owned = stem0.replace('_', " ");
    let stem = js_trim(&stem_owned);
    if let Some(c) = dash_re().captures(stem) {
        let (a, t) = (c.get(1).map_or("", |m| m.as_str()), c.get(2).map_or("", |m| m.as_str()));
        if !a.is_empty() && !t.is_empty() {
            return (js_trim(t).to_string(), Some(js_trim(a).to_string()));
        }
    }
    (stem.to_string(), None)
}

// ---- node `path` (posix) ----

fn normalize_abs(p: &str) -> String {
    let mut out: Vec<&str> = Vec::new();
    for seg in p.split('/') {
        match seg {
            "" | "." => {}
            ".." => {
                out.pop();
            }
            s => out.push(s),
        }
    }
    format!("/{}", out.join("/"))
}

/// `path.resolve(p)`
pub fn resolve(p: &str) -> String {
    normalize_abs(p)
}

pub fn join(a: &str, b: &str) -> String {
    normalize_abs(&format!("{a}/{b}"))
}

pub fn basename(p: &str) -> &str {
    let t = p.trim_end_matches('/');
    t.rsplit('/').next().unwrap_or("")
}

/// `path.relative(from, to)`
pub fn relative(from: &str, to: &str) -> String {
    let (f, t) = (resolve(from), resolve(to));
    if f == t {
        return String::new();
    }
    let fs: Vec<&str> = f.split('/').filter(|s| !s.is_empty()).collect();
    let ts: Vec<&str> = t.split('/').filter(|s| !s.is_empty()).collect();
    let mut i = 0;
    while i < fs.len() && i < ts.len() && fs[i] == ts[i] {
        i += 1;
    }
    let mut parts: Vec<&str> = vec![".."; fs.len() - i];
    parts.extend_from_slice(&ts[i..]);
    parts.join("/")
}

/// `path.extname(file).toLowerCase()`
fn ext(file: &str) -> String {
    let base = basename(file);
    if base == ".." {
        return String::new();
    }
    match base.rfind('.') {
        Some(i) if i > 0 => base[i..].to_lowercase(),
        _ => String::new(),
    }
}

const PLAYABLE: [&str; 9] = [".mp3", ".m4a", ".aac", ".flac", ".ogg", ".oga", ".opus", ".wav", ".webm"];
const UNPLAYABLE_BY_EXT: [&str; 4] = [".wma", ".aiff", ".aif", ".aifc"];

fn is_known_audio(file: &str) -> bool {
    let e = ext(file);
    PLAYABLE.contains(&e.as_str()) || UNPLAYABLE_BY_EXT.contains(&e.as_str())
}
fn unplayable_by_ext(file: &str) -> bool {
    UNPLAYABLE_BY_EXT.contains(&ext(file).as_str())
}

/// `normalizeFolderPath`: None for blank/non-string input.
pub fn normalize_folder_path(p: &str) -> Option<String> {
    let t = js_trim(p);
    if t.is_empty() {
        return None;
    }
    let abs = resolve(t);
    if abs == "/" {
        return Some(abs);
    }
    Some(abs.trim_end_matches(['\\', '/']).to_string())
}

/// `indexText`: the media index writes "<unknown>" where a tag is missing.
fn index_text(v: Option<&Value>) -> String {
    let Some(Value::String(s)) = v else { return String::new() };
    let t = js_trim(s);
    let cut: String = if utf16_len(t) > 200 {
        let mut units = 0;
        let mut out = String::new();
        for c in t.chars() {
            units += c.len_utf16();
            if units > 200 {
                break; // a pair split by the cut is dropped whole (JS would leave a lone surrogate)
            }
            out.push(c);
        }
        out
    } else {
        t.to_string()
    };
    if cut == "<unknown>" { String::new() } else { cut }
}

fn finite(v: Option<&Value>) -> Option<f64> {
    v.and_then(|x| x.as_f64()).filter(|f| f.is_finite())
}

fn num(f: f64) -> Value {
    if f.fract() == 0.0 && f.abs() < 9.0e15 { json!(f as i64) } else { json!(f) }
}

/// `seedLibraryFromIndex` minus the store: input `{files, roots, have, filterNonMusic}` (roots already normalised,
/// existing directories, deduplicated); output `{fresh: LocalTrack[], subfolders: string[]}` (subfolders unsorted).
pub fn seed(input: &Value) -> Value {
    let files = input["files"].as_array().cloned().unwrap_or_default();
    let roots: Vec<String> = input["roots"].as_array().map(|a| a.iter().filter_map(|v| v.as_str().map(String::from)).collect()).unwrap_or_default();
    let mut have: HashSet<String> = input["have"].as_array().map(|a| a.iter().filter_map(|v| v.as_str().map(String::from)).collect()).unwrap_or_default();
    let filter = input["filterNonMusic"].as_bool().unwrap_or(false);
    // Longest first, so a file is credited to its own folder rather than a parent that was imported too.
    let mut by_depth = roots.clone();
    by_depth.sort_by(|a, b| utf16_len(b).cmp(&utf16_len(a)));
    let root_of = |p: &str| -> Option<String> {
        by_depth.iter().find(|r| p.starts_with(&if r.ends_with('/') { (*r).clone() } else { format!("{r}/") })).cloned()
    };
    let mut fresh: Vec<Value> = Vec::new();
    let mut subfolders: Vec<String> = Vec::new();
    for row in files.iter().take(30000) {
        let Some(row) = row.as_array() else { continue };
        let Some(p) = row.first().and_then(|v| v.as_str()) else { continue };
        if !p.starts_with('/') || have.contains(p) {
            continue;
        }
        let name = basename(p);
        if !is_known_audio(name) || unplayable_by_ext(p) {
            continue;
        }
        let Some(root) = root_of(p) else { continue };
        let duration = match finite(row.get(4)) {
            Some(ms) => (ms / 1000.0 + 0.5).floor() as i64,
            None => 0,
        };
        if duration < MIN_DURATION_SEC {
            continue;
        }
        let rel = relative(&root, p).replace('\\', "/");
        if filter && is_non_music(&rel, name) {
            continue;
        }
        have.insert(p.to_string());
        let (ptitle, partist) = title_from_file(name);
        let title = Some(index_text(row.get(1))).filter(|s| !s.is_empty()).or(Some(ptitle).filter(|s| !s.is_empty())).unwrap_or_else(|| name.to_string());
        let artist = Some(index_text(row.get(2))).filter(|s| !s.is_empty()).or(partist.filter(|s| !s.is_empty())).unwrap_or_else(|| "Unknown artist".into());
        let album = Some(index_text(row.get(3))).filter(|s| !s.is_empty()).unwrap_or_else(|| "Unknown album".into());
        let mut o = Map::new();
        o.insert("id".into(), json!(format!("local:{}", hash_path(p))));
        o.insert("path".into(), json!(p));
        o.insert("title".into(), json!(title));
        o.insert("artist".into(), json!(artist));
        o.insert("album".into(), json!(album));
        o.insert("duration".into(), json!(duration));
        o.insert("size".into(), num(finite(row.get(5)).unwrap_or(0.0)));
        o.insert("mtime".into(), num(finite(row.get(6)).map_or(0.0, |m| (m * 1000.0).floor())));
        fresh.push(Value::Object(o));
        if let Some(slash) = rel.find('/') {
            if slash > 0 {
                let dir = join(&root, &rel[..slash]);
                if !subfolders.contains(&dir) {
                    subfolders.push(dir);
                }
            }
        }
    }
    json!({ "fresh": fresh, "subfolders": subfolders })
}

/// ops: 0 seed (input = JSON), 1 normalize folder path (arg), 2 track base for a file path (arg) -> {id,title,artist},
/// 3 non-music (input = relative path, arg = file name) -> bool.
pub fn local_op(op: i32, input: &str, arg: &str) -> Value {
    match op {
        0 => serde_json::from_str::<Value>(input).map(|v| seed(&v)).unwrap_or(Value::Null),
        1 => normalize_folder_path(arg).map_or(Value::Null, Value::String),
        2 => {
            let name = basename(arg);
            let (t, a) = title_from_file(name);
            json!({
                "id": format!("local:{}", hash_path(arg)),
                "title": if t.is_empty() { name.to_string() } else { t },
                "artist": a.unwrap_or_else(|| "Unknown artist".into()),
            })
        }
        3 => json!(is_non_music(input, arg)),
        _ => Value::Null,
    }
}

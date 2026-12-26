//! The Home algorithm's pure parts (src/lib/recs/*): taste memory over the listening journal, taste sides and the
//! Bangla-taste signal. Everything takes `now` explicitly, so one input gives one answer. Objects travel as JSON values and
//! are only read where the original read them, so the app's own Track objects pass through unchanged.

use crate::jsutil::{js_trim, JS_S};
use regex::Regex;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

pub const DAY_MS: f64 = 86_400_000.0;
pub const LATELY_HALF_LIFE: f64 = 3.0 * DAY_MS;

pub(crate) fn s<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(|x| x.as_str()).unwrap_or("")
}
pub(crate) fn n(v: &Value, k: &str) -> f64 {
    v.get(k).and_then(|x| x.as_f64()).unwrap_or(0.0)
}

/// A JS number as JSON: whole values print as integers.
pub fn num(x: f64) -> Value {
    if x.is_finite() && x.fract() == 0.0 && x.abs() < 1e15 { json!(x as i64) } else { json!(x) }
}

/// 1 now, 0.5 one half-life ago, fading toward 0.
pub fn fade(age_ms: f64, half_life_ms: f64) -> f64 {
    if age_ms <= 0.0 { 1.0 } else { 0.5f64.powf(age_ms / half_life_ms) }
}

pub fn artist_key_of(name: &str) -> String {
    js_trim(name).to_lowercase()
}

pub fn is_early_exit(played: f64, duration: f64) -> bool {
    if played < 4.0 {
        return false;
    }
    if !(duration > 30.0) {
        return false;
    }
    let exit_window = (duration * 0.4).min(120.0);
    played < exit_window && played < duration * 0.9
}

/// How a listen ended: "done" | "part" | "skip"; None for a click-through too short to mean anything.
pub fn outcome_of(heard: f64, duration: f64) -> Option<&'static str> {
    if !(heard >= 4.0) {
        return None;
    }
    if is_early_exit(heard, duration) {
        return Some("skip");
    }
    let full = if duration > 30.0 { heard >= duration * 0.7 } else { heard >= 120.0 };
    Some(if full { "done" } else { "part" })
}

fn vote(out: &str) -> f64 {
    match out {
        "done" => 1.0,
        "part" => 0.5,
        _ => -1.0,
    }
}

/// An insertion-ordered string → number map (a JS `Map`'s iteration order).
#[derive(Default, Clone)]
pub struct OMap {
    keys: Vec<String>,
    idx: HashMap<String, usize>,
    vals: Vec<f64>,
}
impl OMap {
    pub fn get(&self, k: &str) -> Option<f64> {
        self.idx.get(k).map(|&i| self.vals[i])
    }
    pub fn add(&mut self, k: &str, d: f64) {
        match self.idx.get(k) {
            Some(&i) => self.vals[i] += d,
            None => {
                self.idx.insert(k.to_string(), self.keys.len());
                self.keys.push(k.to_string());
                self.vals.push(d);
            }
        }
    }
    pub fn set(&mut self, k: &str, v: f64) {
        match self.idx.get(k) {
            Some(&i) => self.vals[i] = v,
            None => {
                self.idx.insert(k.to_string(), self.keys.len());
                self.keys.push(k.to_string());
                self.vals.push(v);
            }
        }
    }
    pub fn len(&self) -> usize {
        self.keys.len()
    }
    pub fn entries(&self) -> impl Iterator<Item = (&str, f64)> {
        self.keys.iter().map(|k| k.as_str()).zip(self.vals.iter().copied())
    }
    pub fn from_value(v: &Value) -> OMap {
        let mut m = OMap::default();
        match v {
            Value::Object(o) => o.iter().for_each(|(k, x)| m.set(k, x.as_f64().unwrap_or(0.0))),
            Value::Array(a) => a.iter().for_each(|p| m.set(p[0].as_str().unwrap_or(""), p[1].as_f64().unwrap_or(0.0))),
            _ => {}
        }
        m
    }
    pub fn to_value(&self) -> Value {
        Value::Array(self.entries().map(|(k, v)| json!([k, num(v)])).collect())
    }
}

/// Each artist's net vote over the short horizon: finishes and replays add, early skips subtract.
pub fn lately_by_artist(entries: &[Value], now: f64, half_life_ms: f64) -> OMap {
    let mut out = OMap::default();
    for e in entries {
        let key = artist_key_of(s(&e["track"], "artist"));
        if key.is_empty() || key == "unknown artist" {
            continue;
        }
        out.add(&key, vote(s(e, "out")) * fade(now - n(e, "at"), half_life_ms));
    }
    out
}

/// Heavy rotation: songs you keep coming back to right now (two or more real listens in the window, positive faded vote).
pub fn heavy_rotation(entries: &[Value], now: f64, window_ms: f64, half_life_ms: f64, min_listens: f64, max: usize) -> Vec<Value> {
    struct R {
        track: Value,
        listens: f64,
        score: f64,
        latest: f64,
    }
    let mut order: Vec<String> = Vec::new();
    let mut by: HashMap<String, R> = HashMap::new();
    for e in entries {
        if now - n(e, "at") > window_ms {
            continue;
        }
        let id = s(&e["track"], "id").to_string();
        if !by.contains_key(&id) {
            order.push(id.clone());
            by.insert(id.clone(), R { track: e["track"].clone(), listens: 0.0, score: 0.0, latest: 0.0 });
        }
        let cur = by.get_mut(&id).unwrap();
        let out = s(e, "out");
        if out != "skip" {
            cur.listens += 1.0;
        }
        cur.score += vote(out) * fade(now - n(e, "at"), half_life_ms);
        // The newest copy carries the freshest metadata (art, title fixes).
        if n(e, "at") >= cur.latest {
            cur.latest = n(e, "at");
            cur.track = e["track"].clone();
        }
    }
    let mut v: Vec<&R> = order.iter().map(|i| &by[i]).filter(|r| r.listens >= min_listens && r.score > 0.0).collect();
    v.sort_by(|a, b| {
        let d = b.score - a.score;
        let d = if d != 0.0 { d } else { b.listens - a.listens };
        d.partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal)
    });
    v.into_iter().take(max).map(|r| json!({ "track": r.track, "listens": num(r.listens), "score": num(r.score) })).collect()
}

/// "a|b" with the two artist keys in a fixed order (JS string comparison is by UTF-16 code unit).
pub fn pair_key(a: &str, b: &str) -> String {
    if a.encode_utf16().lt(b.encode_utf16()) { format!("{a}|{b}") } else { format!("{b}|{a}") }
}

/// Artists heard back to back: consecutive listens (no skip on either side) within half an hour, counted per artist pair.
pub fn back_to_back(entries: &[Value], gap_ms: f64) -> OMap {
    let mut out = OMap::default();
    let mut sorted: Vec<&Value> = entries.iter().collect();
    sorted.sort_by(|x, y| (n(x, "at") - n(y, "at")).partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal));
    for i in 1..sorted.len() {
        let (a, b) = (sorted[i - 1], sorted[i]);
        if s(a, "out") == "skip" || s(b, "out") == "skip" || n(b, "at") - n(a, "at") > gap_ms {
            continue;
        }
        let ka = artist_key_of(s(&a["track"], "artist"));
        let kb = artist_key_of(s(&b["track"], "artist"));
        if ka.is_empty() || kb.is_empty() || ka == kb || ka == "unknown artist" || kb == "unknown artist" {
            continue;
        }
        out.add(&pair_key(&ka, &kb), 1.0);
    }
    out
}

/// Old favourites to dust off: songs with real history that you haven't played in three weeks, nor skipped lately.
pub fn dust_off(tracks: &[Value], played: &HashSet<String>, skipped: &HashSet<String>, now: f64, rest_ms: f64, min_plays: f64, max: usize) -> Vec<Value> {
    let mut v: Vec<&Value> = tracks
        .iter()
        .filter(|t| n(t, "plays") >= min_plays && now - n(t, "lastAt") >= rest_ms && !played.contains(s(t, "id")) && !skipped.contains(s(t, "id")))
        .collect();
    v.sort_by(|a, b| {
        let d = n(b, "plays") - n(a, "plays");
        let d = if d != 0.0 { d } else { n(b, "lastAt") - n(a, "lastAt") };
        d.partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal)
    });
    v.into_iter().take(max).cloned().collect()
}

fn re_more() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i)[{JS_S}]+(?:and|&)[{JS_S}]+more[{JS_S}]*$")).unwrap())
}
fn re_split() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i),|&|•|[{JS_S}]+x[{JS_S}]+|(?-u:\b)feat\.?[{JS_S}]|(?-u:\b)ft\.?[{JS_S}]")).unwrap())
}
fn re_count() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"^[0-9][0-9.,]*[{JS_S}]*[kmb]?[{JS_S}]*(views|plays|songs|tracks|subscribers|listeners)$")).unwrap())
}

/// "Arijit Singh, Pritam & Shreya Ghoshal and more" → its artist keys. Never splits on a bare "and"; "Name • 15M views" counts are dropped.
pub fn artists_in_line(line: &str) -> Vec<String> {
    let stripped = re_more().replace(line, "");
    re_split()
        .split(&stripped)
        .map(artist_key_of)
        .filter(|k| !k.is_empty() && k != "unknown artist" && !re_count().is_match(k))
        .collect()
}

/// Order items by how much of their artist line is your taste (a stable sort: the provider's order is the tie-break).
pub fn rank_by_taste(items: &[Value], affinity: &OMap) -> Vec<Value> {
    if affinity.len() == 0 {
        return items.to_vec();
    }
    let mut scored: Vec<(usize, f64)> = items
        .iter()
        .enumerate()
        .map(|(i, it)| {
            let mut m = 0.0;
            for key in artists_in_line(s(it, "subtitle")) {
                m += affinity.get(&key).unwrap_or(0.0);
            }
            (i, m)
        })
        .collect();
    scored.sort_by(|a, b| {
        let d = b.1 - a.1;
        let d = if d != 0.0 { d } else { a.0 as f64 - b.0 as f64 };
        d.partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal)
    });
    scored.into_iter().map(|(i, _)| items[i].clone()).collect()
}

/// Taste sides — your top artists grouped by catalogue relation and back-to-back listening (average linkage).
pub fn find_sides(artists: &[Value], related: &HashMap<String, Vec<String>>, pairs: &OMap, max_sides: usize) -> Vec<Vec<Value>> {
    const MERGE_AT: f64 = 0.3;
    let cnt = artists.len();
    let aid = |a: &Value| a.get("artistId").and_then(|x| x.as_str()).filter(|x| !x.is_empty()).map(String::from);
    let tie = |a: &Value, b: &Value| -> f64 {
        let (ia, ib) = (aid(a), aid(b));
        let (ra, rb) = if ia.is_some() && ib.is_some() { (related.get(ia.as_ref().unwrap()), related.get(ib.as_ref().unwrap())) } else { (None, None) };
        let hit = (ib.as_ref().map_or(false, |b_id| ra.map_or(false, |r| r.contains(b_id)))) || (ia.as_ref().map_or(false, |a_id| rb.map_or(false, |r| r.contains(a_id))));
        let catalogue = if hit { 1.0 } else { 0.0 };
        let heard = (pairs.get(&pair_key(s(a, "key"), s(b, "key"))).unwrap_or(0.0) / 3.0).min(1.0);
        (catalogue + heard).min(1.0)
    };
    let w: Vec<Vec<f64>> = (0..cnt).map(|i| (0..cnt).map(|j| if i == j { 0.0 } else { tie(&artists[i], &artists[j]) }).collect()).collect();
    let mut groups: Vec<Vec<usize>> = (0..cnt).map(|i| vec![i]).collect();
    loop {
        let (mut best, mut bi, mut bj) = (-1.0f64, usize::MAX, usize::MAX);
        for i in 0..groups.len() {
            for j in i + 1..groups.len() {
                let mut sum = 0.0;
                for &a in &groups[i] {
                    for &b in &groups[j] {
                        sum += w[a][b];
                    }
                }
                let avg = sum / (groups[i].len() * groups[j].len()) as f64;
                if avg > best {
                    best = avg;
                    bi = i;
                    bj = j;
                }
            }
        }
        if best < MERGE_AT {
            break;
        }
        let mut merged = groups[bi].clone();
        merged.extend(groups[bj].iter());
        let mut next: Vec<Vec<usize>> = groups.iter().enumerate().filter(|(k, _)| *k != bi && *k != bj).map(|(_, g)| g.clone()).collect();
        next.push(merged);
        groups = next;
    }
    let total = |g: &Vec<usize>| g.iter().fold(0.0, |s0, &i| s0 + n(&artists[i], "score"));
    let mut gs: Vec<&Vec<usize>> = groups.iter().filter(|g| g.len() >= 2).collect();
    gs.sort_by(|a, b| (total(b) - total(a)).partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal));
    gs.into_iter()
        .take(max_sides)
        .map(|g| {
            let mut v: Vec<&Value> = g.iter().map(|&i| &artists[i]).collect();
            v.sort_by(|a, b| (n(b, "score") - n(a, "score")).partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal));
            v.into_iter().cloned().collect()
        })
        .collect()
}

fn re_bengali(text: &str) -> bool {
    text.chars().any(|c| ('\u{0980}'..='\u{09FF}').contains(&c))
}
fn re_bangla_words() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(&format!(r"(?i)(?-u:\b)(bangla|bengali|bangladeshi|bangladesh|rabindra[{JS_S}]*sangeet|rabindrasangeet|nazrul[{JS_S}]*(?:geeti|sangeet)|baul)(?-u:\b)")).unwrap())
}

/// Whether what the listener keeps and searches for is Bangla: Bengali script anywhere, or a few unmistakable words in a search or playlist name.
pub fn bangla_taste(searches: &[String], playlists: &[Value], liked: &[Value], history: &[Value]) -> bool {
    for q in searches {
        if re_bengali(q) || re_bangla_words().is_match(q) {
            return true;
        }
    }
    for pl in playlists {
        let name = s(pl, "name");
        if re_bengali(name) || re_bangla_words().is_match(name) {
            return true;
        }
    }
    let mut read = 0i64;
    let mut scan = |tracks: &[Value]| -> bool {
        for t in tracks {
            let r = read;
            read += 1;
            if r > 600 {
                return false;
            }
            if re_bengali(s(t, "title")) || re_bengali(s(t, "artist")) || (!s(t, "album").is_empty() && re_bengali(s(t, "album"))) {
                return true;
            }
        }
        false
    };
    if scan(liked) || scan(history) {
        return true;
    }
    for pl in playlists {
        let tracks: Vec<Value> = pl.get("tracks").and_then(|x| x.as_array()).cloned().unwrap_or_default();
        if scan(&tracks) {
            return true;
        }
    }
    false
}

/// `recsOp(op, args)`: the pure recommendation helpers by name, JSON in and out (see `gen_recs1.mjs` for the shapes).
pub fn recs_op(op: &str, a: &Value) -> Value {
    let now = n(a, "now");
    let arr = |k: &str| -> Vec<Value> { a.get(k).and_then(|x| x.as_array()).cloned().unwrap_or_default() };
    let opt = |k: &str, d: f64| a.get("opts").and_then(|o| o.get(k)).and_then(|x| x.as_f64()).unwrap_or(d);
    match op {
        "latelyByArtist" => lately_by_artist(&arr("entries"), now, opt("halfLifeMs", LATELY_HALF_LIFE)).to_value(),
        "heavyRotation" => Value::Array(heavy_rotation(&arr("entries"), now, opt("windowMs", 21.0 * DAY_MS), opt("halfLifeMs", 5.0 * DAY_MS), opt("minListens", 2.0), opt("max", 20.0) as usize)),
        "backToBack" => back_to_back(&arr("entries"), opt("gapMs", 30.0 * 60_000.0)).to_value(),
        "dustOff" => {
            let set = |k: &str| -> HashSet<String> { a["recent"][k].as_array().map(|v| v.iter().map(|x| x.as_str().unwrap_or("").to_string()).collect()).unwrap_or_default() };
            Value::Array(dust_off(&arr("tracks"), &set("played"), &set("skipped"), now, opt("restMs", 21.0 * DAY_MS), opt("minPlays", 3.0), opt("max", 20.0) as usize))
        }
        "artistsInLine" => json!(artists_in_line(s(a, "line"))),
        "rankByTaste" => Value::Array(rank_by_taste(&arr("items"), &OMap::from_value(&a["affinity"]))),
        "findSides" => {
            let related: HashMap<String, Vec<String>> = a["related"].as_object().map(|o| o.iter().map(|(k, v)| (k.clone(), v.as_array().map(|x| x.iter().map(|y| y.as_str().unwrap_or("").to_string()).collect()).unwrap_or_default())).collect()).unwrap_or_default();
            let max = a.get("maxSides").and_then(|x| x.as_f64()).unwrap_or(4.0) as usize;
            Value::Array(find_sides(&arr("artists"), &related, &OMap::from_value(&a["pairs"]), max).into_iter().map(Value::Array).collect())
        }
        "banglaTaste" => {
            let searches: Vec<String> = arr("searches").iter().map(|x| x.as_str().unwrap_or("").to_string()).collect();
            json!(bangla_taste(&searches, &arr("playlists"), &arr("liked"), &arr("history")))
        }
        "pastelIndex" => serde_json::json!(crate::seeded::hash32(a.get("id").and_then(|v| v.as_str()).unwrap_or("")) % 8),
        "shuffleBySeedKey" => crate::sections::shuffle_by_seed_key(a),
        "buildHomeSections" => crate::sections::build_home_sections(a),
        "tasteProfile" => crate::profile::compute_taste_profile(a),
        "outcomeOf" => json!(outcome_of(n(a, "heard"), n(a, "duration"))),
        _ => crate::mayseeds::op(op, a).or_else(|| crate::stats::op(op, a)).or_else(|| crate::canvas::op(op, a)).or_else(|| crate::spotify::op(op, a)).or_else(|| crate::backup::op(op, a)).or_else(|| crate::rooms::op(op, a)).or_else(|| crate::cloud::op(op, a)).or_else(|| crate::share::op(op, a)).or_else(|| crate::replay::op(op, a)).unwrap_or(Value::Null),
    }
}

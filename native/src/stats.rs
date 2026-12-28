//! Listening statistics (electron/stats.ts): the pure parts. A "bucket" is one month of listening as a JSON object
//! `{month, tracks{id→…}, artists{key→…}, albums{key→…}, hours[24], days{date→ms}}`; the files, timers and the
//! one-play rule's running state stay with the caller (Kotlin `Stats.kt`). Local time comes in as `tz` (minutes east of UTC).
//!
//! Deliberate fix over the original: `lastMonth` and the 36-month cut-off used JS `setMonth`, which overflows on the 29th–31st
//! (on 31 Oct "last month" resolved to October). Here they step whole months, so the answer is the same on every day.

use crate::jsutil::{js_trim, JS_S};
use crate::recs::{n, num, s};
use fancy_regex::Regex;
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::sync::OnceLock;

pub const PLAY_FLOOR_MS: f64 = 30_000.0;
pub const PLAY_CEILING_MS: f64 = 4.0 * 60.0 * 1000.0;
pub const KEEP_MONTHS: i64 = 36;
const MAX_TRACKS: usize = 600;
const MAX_NAMES: usize = 400;

/* ------------------------------------------------------------------ time */

/// (year, month 1..12, day 1..31, hour 0..23) of the local time.
pub(crate) fn civil(at: f64, tz: f64) -> (i64, i64, i64, usize) {
    let ms = at + tz * 60_000.0;
    let days = (ms / 86_400_000.0).floor() as i64;
    let hour = (((ms - (days as f64) * 86_400_000.0) / 3_600_000.0).floor()) as usize;
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (if m <= 2 { y + 1 } else { y }, m, d, hour.min(23))
}

fn key_of(y: i64, m: i64) -> String {
    format!("{:04}-{:02}", y, m)
}
/// Month key `back` whole months before (y, m).
fn month_back(y: i64, m: i64, back: i64) -> String {
    let idx = y * 12 + (m - 1) - back;
    key_of(idx.div_euclid(12), idx.rem_euclid(12) + 1)
}
pub fn month_key(at: f64, tz: f64) -> String {
    let (y, m, _, _) = civil(at, tz);
    key_of(y, m)
}

/* ----------------------------------------------------------- credit names */

fn credit_re() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| {
        Regex::new(&format!(
            r"(?i)[{JS_S}]*(?:,|&|(?<![A-Za-z0-9_])feat\.?(?=[{JS_S}])|(?<![A-Za-z0-9_])ft\.?(?=[{JS_S}])|(?<![A-Za-z0-9_])featuring(?![A-Za-z0-9_]))[{JS_S}]*"
        ))
        .unwrap()
    })
}

/// `creditNames` (src/lib/replayFormat.ts): the artists a credit line names.
pub fn credit_names(line: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut last = 0;
    for m in credit_re().find_iter(line).flatten() {
        out.push(&line[last..m.start()]);
        last = m.end();
    }
    out.push(&line[last..]);
    let names: Vec<String> = out.into_iter().map(|p| js_trim(p).to_string()).filter(|p| !p.is_empty()).collect();
    if names.is_empty() { vec![js_trim(line).to_string()] } else { names }
}

/* ---------------------------------------------------------------- buckets */

fn is_num(v: &Value) -> bool {
    v.is_number()
}
fn clean_num(v: Option<&Value>) -> f64 {
    match v.and_then(|x| x.as_f64()) {
        Some(x) if x.is_finite() && x >= 0.0 => x,
        _ => 0.0,
    }
}
fn new_bucket(month: &str) -> Value {
    json!({ "month": month, "tracks": {}, "artists": {}, "albums": {}, "hours": vec![0; 24], "days": {} })
}

fn month_ok(m: &str) -> bool {
    let b = m.as_bytes();
    b.len() == 7 && b[4] == b'-' && b[..4].iter().all(u8::is_ascii_digit) && b[5..].iter().all(u8::is_ascii_digit)
}
fn day_ok(d: &str) -> bool {
    let b = d.as_bytes();
    b.len() == 10 && b[4] == b'-' && b[7] == b'-' && [0, 1, 2, 3, 5, 6, 8, 9].iter().all(|&i| b[i].is_ascii_digit())
}

fn coerce_rec(v: Option<&Value>) -> Value {
    let mut out = Map::new();
    if let Some(Value::Object(m)) = v {
        for (k, e) in m {
            let Some(e) = e.as_object() else { continue };
            let t = match (e.get("title"), e.get("name")) {
                (Some(t), _) if !t.is_null() => Some(t),
                (_, Some(nm)) => Some(nm).filter(|x| !x.is_null()),
                _ => None,
            };
            let (Some(Value::String(t)), true) = (t, e.get("ms").map_or(false, is_num)) else { continue };
            let mut o = Map::new();
            o.insert("title".into(), json!(t));
            let name = match e.get("name") { Some(x) if !x.is_null() => js_string(x), _ => t.clone() };
            o.insert("name".into(), json!(name));
            if let Some(a) = e.get("artist") {
                o.insert("artist".into(), a.clone());
            }
            if let Some(Value::String(th)) = e.get("thumb") {
                o.insert("thumb".into(), json!(th));
            }
            o.insert("ms".into(), num(clean_num(e.get("ms"))));
            o.insert("plays".into(), num(clean_num(e.get("plays"))));
            o.insert("lastAt".into(), num(clean_num(e.get("lastAt"))));
            out.insert(k.clone(), Value::Object(o));
        }
    }
    Value::Object(out)
}

/// JS `String(x)` for the JSON values a stored name can be.
pub(crate) fn js_string(x: &Value) -> String {
    match x {
        Value::String(t) => t.clone(),
        Value::Null => "null".into(),
        Value::Bool(b) => b.to_string(),
        Value::Number(_) => num(x.as_f64().unwrap_or(0.0)).to_string(),
        Value::Array(a) => a.iter().map(|y| if y.is_null() { String::new() } else { js_string(y) }).collect::<Vec<_>>().join(","),
        Value::Object(_) => "[object Object]".into(),
    }
}

/// `coerceBucket`: a clean bucket from whatever the file or cloud held, or null.
pub fn coerce_bucket(raw: &Value) -> Value {
    let Some(o) = raw.as_object() else { return Value::Null };
    let Some(Value::String(month)) = o.get("month") else { return Value::Null };
    if !month_ok(month) {
        return Value::Null;
    }
    let hours: Vec<Value> = match o.get("hours") {
        Some(Value::Array(h)) if h.len() == 24 => h.iter().map(|x| num(clean_num(Some(x)))).collect(),
        _ => vec![json!(0); 24],
    };
    let mut days = Map::new();
    if let Some(Value::Object(d)) = o.get("days") {
        for (k, v) in d {
            if day_ok(k) && is_num(v) {
                days.insert(k.clone(), num(clean_num(Some(v))));
            }
        }
    }
    json!({
        "month": month,
        "tracks": coerce_rec(o.get("tracks")),
        "artists": coerce_rec(o.get("artists")),
        "albums": coerce_rec(o.get("albums")),
        "hours": hours,
        "days": days,
    })
}

fn trim_rec(rec: &mut Value, max: usize) {
    let Some(m) = rec.as_object_mut() else { return };
    if m.len() <= max {
        return;
    }
    let mut keys: Vec<(String, f64)> = m.iter().map(|(k, v)| (k.clone(), n(v, "ms"))).collect();
    keys.sort_by(|a, b| a.1.partial_cmp(&b.1).unwrap_or(std::cmp::Ordering::Equal)); // stable
    let drop: std::collections::HashSet<String> = keys.into_iter().take(m.len() - max).map(|(k, _)| k).collect();
    let kept: Map<String, Value> = std::mem::take(m).into_iter().filter(|(k, _)| !drop.contains(k)).collect();
    *m = kept;
}

/// `pruneBucket`: the retention caps, lowest-listened entries first.
pub fn prune_bucket(b: &mut Value) {
    trim_rec(&mut b["tracks"], MAX_TRACKS);
    trim_rec(&mut b["artists"], MAX_NAMES);
    trim_rec(&mut b["albums"], MAX_NAMES);
}

fn truthy(v: Option<&Value>) -> Option<&str> {
    v.and_then(|x| x.as_str()).filter(|x| !x.is_empty())
}
fn set_or_drop(o: &mut Map<String, Value>, k: &str, v: Option<&Value>) {
    match v {
        Some(x) if !x.is_null() => { o.insert(k.into(), x.clone()); }
        _ => { o.remove(k); }
    }
}
fn add(o: &mut Map<String, Value>, k: &str, by: f64) {
    let cur = o.get(k).and_then(|x| x.as_f64()).unwrap_or(0.0);
    o.insert(k.into(), num(cur + by));
}

/// `recordListening` for one span. Args: `bucket` (or null), `track`, `listenedMs`, `atMs`, `tz`, `ruleMs`, `ruleCounted`.
/// Returns `{bucket, ruleMs, counted}`, or null when the span records nothing.
pub fn record(a: &Value) -> Value {
    let track = &a["track"];
    let listened = n(a, "listenedMs");
    if s(track, "id").is_empty() || !(listened > 0.0) {
        return Value::Null;
    }
    let at = n(a, "atMs");
    let tz = n(a, "tz");
    let (y, mo, d, hour) = civil(at, tz);
    let month = key_of(y, mo);
    let day = format!("{month}-{d:02}");
    let mut b = if a["bucket"].is_object() { a["bucket"].clone() } else { new_bucket(&month) };
    let id = s(track, "id");

    {
        let tracks = b["tracks"].as_object_mut().unwrap();
        let t = tracks.entry(id.to_string()).or_insert_with(|| {
            let mut o = json!({ "ms": 0, "plays": 0, "lastAt": 0 });
            // created with the track's thumb as given, even an empty one
            if let Some(th) = track.get("thumb").filter(|x| !x.is_null()) { o["thumb"] = th.clone(); }
            o
        });
        let t = t.as_object_mut().unwrap();
        set_or_drop(t, "title", track.get("title"));
        set_or_drop(t, "artist", track.get("artist"));
        if truthy(track.get("thumb")).is_some() {
            t.insert("thumb".into(), track["thumb"].clone());
        }
        add(t, "ms", listened);
        t.insert("lastAt".into(), num(at));
    }

    let artist = truthy(track.get("artist")).unwrap_or("Unknown artist").to_string();
    let key = artist.to_lowercase();
    {
        let artists = b["artists"].as_object_mut().unwrap();
        let ar = artists.entry(key.clone()).or_insert_with(|| json!({ "name": artist, "ms": 0, "plays": 0 }));
        let ar = ar.as_object_mut().unwrap();
        ar.insert("name".into(), json!(artist));
        add(ar, "ms", listened);
        if truthy(ar.get("thumb")).is_none() {
            if let Some(img) = truthy(track.get("artistImage")) {
                ar.insert("thumb".into(), json!(img));
            }
        }
    }

    let album = truthy(track.get("album")).map(str::to_string);
    let album_key = album.as_ref().map(|al| format!("{}|{}", al.to_lowercase(), key));
    if let (Some(al), Some(ak)) = (&album, &album_key) {
        let albums = b["albums"].as_object_mut().unwrap();
        let e = albums.entry(ak.clone()).or_insert_with(|| {
            let mut o = Map::new();
            o.insert("name".into(), json!(al));
            if let Some(x) = track.get("artist").filter(|x| !x.is_null()) { o.insert("artist".into(), x.clone()); }
            o.insert("ms".into(), json!(0));
            o.insert("plays".into(), json!(0));
            Value::Object(o)
        });
        let e = e.as_object_mut().unwrap();
        add(e, "ms", listened);
        if truthy(e.get("thumb")).is_none() {
            if let Some(th) = truthy(track.get("thumb")) {
                e.insert("thumb".into(), json!(th));
            }
        }
    }

    if let Some(h) = b["hours"].as_array_mut() {
        if hour < h.len() {
            let cur = h[hour].as_f64().unwrap_or(0.0);
            h[hour] = num(cur + listened);
        }
    }
    {
        let days = b["days"].as_object_mut().unwrap();
        let cur = days.get(&day).and_then(|x| x.as_f64()).unwrap_or(0.0);
        days.insert(day, num(cur + listened));
    }

    // Play credit: one play once this listen crosses min(max(duration/2, 30 s), 4 min).
    let mut rule_ms = n(a, "ruleMs");
    let mut counted = a["ruleCounted"].as_bool().unwrap_or(false);
    if !counted {
        rule_ms += listened;
        let dur = n(track, "duration");
        let dur_ms = if dur > 0.0 { dur * 1000.0 } else { PLAY_FLOOR_MS };
        let threshold = (dur_ms / 2.0).max(PLAY_FLOOR_MS).min(PLAY_CEILING_MS);
        if rule_ms >= threshold {
            counted = true;
            add(b["tracks"][id].as_object_mut().unwrap(), "plays", 1.0);
            add(b["artists"][&key].as_object_mut().unwrap(), "plays", 1.0);
            if let Some(ak) = &album_key {
                add(b["albums"][ak].as_object_mut().unwrap(), "plays", 1.0);
            }
        }
    }
    prune_bucket(&mut b);
    json!({ "bucket": b, "ruleMs": num(rule_ms), "counted": counted })
}

/// Months of `buckets` older than the retention horizon (`pruneOldBuckets`).
pub fn expired_months(months: &[&str], now: f64, tz: f64) -> Vec<String> {
    let (y, m, _, _) = civil(now, tz);
    let cutoff = month_back(y, m, KEEP_MONTHS);
    months.iter().filter(|x| **x < cutoff.as_str()).map(|x| x.to_string()).collect()
}

/* ---------------------------------------------------------------- summary */

fn months_for_period(period: &str, buckets: &[Value], now: f64, tz: f64) -> Vec<String> {
    let (y, m, _, _) = civil(now, tz);
    match period {
        "month" => vec![key_of(y, m)],
        "lastMonth" => vec![month_back(y, m, 1)],
        "year" => (1..=m).map(|i| key_of(y, i)).collect(),
        _ => {
            let mut all: Vec<String> = buckets.iter().map(|b| s(b, "month").to_string()).collect();
            all.sort();
            all
        }
    }
}

fn desc_by_ms(v: &mut Vec<Value>) {
    v.sort_by(|x, y| n(y, "ms").partial_cmp(&n(x, "ms")).unwrap_or(std::cmp::Ordering::Equal));
}

fn merge_into(order: &mut Vec<String>, by: &mut HashMap<String, Value>, k: &str, e: &Value, fresh: impl FnOnce() -> Value) {
    if !by.contains_key(k) {
        order.push(k.to_string());
        by.insert(k.to_string(), fresh());
    }
    let cur = by.get_mut(k).unwrap().as_object_mut().unwrap();
    add(cur, "ms", n(e, "ms"));
    add(cur, "plays", n(e, "plays"));
}

/// `summary(period)`: args `buckets` (array), `period`, `nowMs`, `tz`.
pub fn summary(a: &Value) -> Value {
    let period = s(a, "period");
    let buckets: Vec<Value> = a["buckets"].as_array().cloned().unwrap_or_default();
    let (now, tz) = (n(a, "nowMs"), n(a, "tz"));
    let months = months_for_period(period, &buckets, now, tz);
    let picked: Vec<&Value> = months.iter().filter_map(|m| buckets.iter().find(|b| s(b, "month") == m)).collect();

    let (mut t_ord, mut t_by) = (Vec::new(), HashMap::new());
    let (mut a_ord, mut a_by) = (Vec::new(), HashMap::new());
    let (mut l_ord, mut l_by) = (Vec::new(), HashMap::new());
    let mut hours = [0f64; 24];
    let mut days: Vec<(String, f64)> = Vec::new();
    let (mut total, mut plays) = (0f64, 0f64);

    for b in &picked {
        for (id, t) in b["tracks"].as_object().into_iter().flatten() {
            merge_into(&mut t_ord, &mut t_by, id, t, || {
                let mut c = t.clone();
                let o = c.as_object_mut().unwrap();
                o.insert("id".into(), json!(id));
                o.insert("ms".into(), json!(0));
                o.insert("plays".into(), json!(0));
                c
            });
            let cur = t_by.get_mut(id).unwrap().as_object_mut().unwrap();
            if n(t, "lastAt") > cur.get("lastAt").and_then(|x| x.as_f64()).unwrap_or(0.0) {
                cur.insert("title".into(), t["title"].clone());
                set_or_drop(cur, "artist", t.get("artist"));
                let th = if truthy(t.get("thumb")).is_some() { t.get("thumb").cloned() } else { cur.get("thumb").cloned() };
                set_or_drop(cur, "thumb", th.as_ref());
                cur.insert("lastAt".into(), t["lastAt"].clone());
            }
            plays += n(t, "plays");
            total += n(t, "ms");
        }
        for (k, e) in b["artists"].as_object().into_iter().flatten() {
            // Untagged local files are real listening but never a name worth listing.
            if k == "unknown artist" {
                continue;
            }
            merge_into(&mut a_ord, &mut a_by, k, e, || {
                let mut c = e.clone();
                c["ms"] = json!(0);
                c["plays"] = json!(0);
                c
            });
        }
        for (k, e) in b["albums"].as_object().into_iter().flatten() {
            merge_into(&mut l_ord, &mut l_by, k, e, || {
                let mut c = e.clone();
                c["ms"] = json!(0);
                c["plays"] = json!(0);
                c
            });
        }
        for (h, slot) in hours.iter_mut().enumerate() {
            *slot += b["hours"].get(h).and_then(|x| x.as_f64()).unwrap_or(0.0);
        }
        for (d, ms) in b["days"].as_object().into_iter().flatten() {
            let ms = ms.as_f64().unwrap_or(0.0);
            match days.iter_mut().find(|(k, _)| k == d) {
                Some(e) => e.1 += ms,
                None => days.push((d.clone(), ms)),
            }
        }
    }

    let top = |ord: &Vec<String>, by: &HashMap<String, Value>| -> Vec<Value> {
        let mut v: Vec<Value> = ord.iter().map(|k| by[k].clone()).collect();
        desc_by_ms(&mut v);
        v.truncate(50);
        v
    };
    days.sort_by(|x, y| x.0.cmp(&y.0));
    let artist_names: std::collections::HashSet<String> = a_ord.iter().flat_map(|k| credit_names(k)).collect();
    json!({
        "totalMs": num(total),
        "plays": num(plays),
        "tracks": top(&t_ord, &t_by),
        "artists": top(&a_ord, &a_by),
        "albums": top(&l_ord, &l_by),
        "hours": hours.iter().map(|x| num(*x)).collect::<Vec<_>>(),
        "days": days.into_iter().map(|(date, ms)| json!({ "date": date, "ms": num(ms) })).collect::<Vec<_>>(),
        "period": period,
        "months": months,
        "counts": { "tracks": t_ord.len(), "artists": artist_names.len(), "albums": l_ord.len() },
    })
}

/// `fitForSync`: oldest months dropped until the envelope fits `budget` bytes.
pub fn fit_for_sync(payload: &Value, budget: f64) -> Value {
    let Some(buckets) = payload.pointer("/state/buckets").and_then(|x| x.as_array()) else { return payload.clone() };
    let size = |b: &[Value]| serde_json::to_string(&json!({ "state": { "buckets": b }, "version": 1 })).map(|x| x.len() as f64).unwrap_or(0.0);
    let mut from = 0;
    while from < buckets.len() && size(&buckets[from..]) > budget {
        from += 1;
    }
    if from == 0 {
        return payload.clone();
    }
    let mut out = payload.clone();
    out["state"]["buckets"] = Value::Array(buckets[from..].to_vec());
    out
}

/// Dispatcher (`None` when the name is not a stats op).
pub fn op(name: &str, a: &Value) -> Option<Value> {
    Some(match name {
        "statsMonthKey" => json!(month_key(n(a, "atMs"), n(a, "tz"))),
        "statsCoerce" => coerce_bucket(&a["bucket"]),
        "statsRecord" => record(a),
        "statsPrune" => { let mut b = a["bucket"].clone(); if b.is_object() { prune_bucket(&mut b) } b }
        "statsExpired" => {
            let ms: Vec<&str> = a["months"].as_array().map(|v| v.iter().filter_map(|x| x.as_str()).collect()).unwrap_or_default();
            json!(expired_months(&ms, n(a, "nowMs"), n(a, "tz")))
        }
        "statsSummary" => summary(a),
        "statsFitForSync" => fit_for_sync(&a["payload"], n(a, "budget")),
        "creditNames" => json!(credit_names(s(a, "line"))),
        _ => return None,
    })
}

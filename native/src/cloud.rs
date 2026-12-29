//! The cloud-sync data rules, pure: membership versions (src/lib/deletion-sync.ts), the record-level merge of synced stores
//! (electron/sync-merge.ts) and the validation/sanitizing of what the cloud sends back (electron/cloud-payload.ts).
//! Golden-tested against the original TypeScript. Documented deviations from JS: a `state` that is an array is read as empty;
//! JS' integer-like-key ordering of objects is not reproduced; `Date.parse` is ISO-8601 only (what the server writes).

use crate::backup::{eq_gains_ok, eq_presets_ok, match_language_ok};
use crate::jsutil::js_trim;
use crate::recs::num;
use regex::Regex;
use serde_json::{json, Map, Value};
use std::cmp::Ordering;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::OnceLock;

type M = Map<String, Value>;
const MAX_SAFE: f64 = 9_007_199_254_740_991.0;
pub const TOMBSTONE_LIMIT: usize = 512;
const GROUPS: [&str; 7] = ["liked", "playlists", "tracks", "folders", "followedArtists", "history", "searches"];
const DEVICE_SETTINGS_FIELDS: [&str; 8] = ["downloadDir", "localMusicFolder", "audioSinkId", "lyricsOffset", "closeToTray", "discordEnabled", "discordAppId", "discordShowPaused"];
pub const SYNCED_STORES: [&str; 6] = ["library", "settings", "recent-searches", "listening-signals", "listening-history", "artist-meta-cache"];
const MAX_CLOUD_PAYLOAD_BYTES: usize = 8 * 1024 * 1024;
const MAX_NODES: usize = 200_000;
const FORBIDDEN: [&str; 3] = ["__proto__", "constructor", "prototype"];

/* ------------------------------ JS helpers ------------------------------ */

fn cmp16(a: &str, b: &str) -> Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}
fn len16(s: &str) -> usize {
    s.encode_utf16().count()
}
#[derive(Clone, PartialEq, Eq, Debug)]
struct K(String);
impl Ord for K {
    fn cmp(&self, o: &Self) -> Ordering {
        cmp16(&self.0, &o.0)
    }
}
impl PartialOrd for K {
    fn partial_cmp(&self, o: &Self) -> Option<Ordering> {
        Some(self.cmp(o))
    }
}

fn truthy(v: &Value) -> bool {
    match v {
        Value::Null => false,
        Value::Bool(b) => *b,
        Value::Number(n) => n.as_f64().map_or(false, |f| f != 0.0 && !f.is_nan()),
        Value::String(s) => !s.is_empty(),
        _ => true,
    }
}
fn truthy_opt(v: Option<&Value>) -> bool {
    v.map_or(false, truthy)
}
/// `x ?? …`: undefined and null both fall through.
fn nn(v: Option<&Value>) -> Option<&Value> {
    v.filter(|x| !x.is_null())
}
fn string_to_number(s: &str) -> f64 {
    let t = js_trim(s);
    if t.is_empty() {
        return 0.0;
    }
    match t {
        "Infinity" | "+Infinity" => return f64::INFINITY,
        "-Infinity" => return f64::NEG_INFINITY,
        _ => {}
    }
    let radix = |p: &str, r: u32| -> Option<f64> {
        let rest = t.strip_prefix(p)?;
        if rest.is_empty() { return Some(f64::NAN); }
        let mut acc = 0f64;
        for c in rest.chars() {
            acc = acc * r as f64 + c.to_digit(r)? as f64;
        }
        Some(acc)
    };
    for (p, r) in [("0x", 16), ("0X", 16), ("0o", 8), ("0O", 8), ("0b", 2), ("0B", 2)] {
        if t.starts_with(p) {
            return radix(p, r).unwrap_or(f64::NAN);
        }
    }
    if t.chars().all(|c| "0123456789+-.eE".contains(c)) { t.parse::<f64>().unwrap_or(f64::NAN) } else { f64::NAN }
}
/// JS `Number(v)`.
fn to_number(v: &Value) -> f64 {
    match v {
        Value::Number(n) => n.as_f64().unwrap_or(f64::NAN),
        Value::String(s) => string_to_number(s),
        Value::Null => 0.0,
        Value::Bool(b) => *b as i32 as f64,
        Value::Array(a) if a.is_empty() => 0.0,
        _ => f64::NAN,
    }
}
/// `Number(v) || 0`.
fn n0(v: Option<&Value>) -> f64 {
    let f = v.map_or(f64::NAN, to_number);
    if f.is_nan() { 0.0 } else { f + 0.0 }
}
/// JS `a > b` for the values a store holds.
fn js_gt(a: &Value, b: &Value) -> bool {
    if let (Some(x), Some(y)) = (a.as_str(), b.as_str()) {
        return cmp16(x, y) == Ordering::Greater;
    }
    to_number(a) > to_number(b)
}
fn num_json(f: f64) -> Value {
    if f.is_finite() { num(f) } else { Value::Null }
}
fn get<'a>(v: &'a Value, k: &str) -> Option<&'a Value> {
    v.as_object()?.get(k)
}
fn without(m: &M, key: &str) -> M {
    m.iter().filter(|(k, _)| k.as_str() != key).map(|(k, v)| (k.clone(), v.clone())).collect()
}
/// `{...into, ...from}` in place.
fn spread(into: &mut M, from: &M) {
    for (k, v) in from {
        into.insert(k.clone(), v.clone());
    }
}
fn obj_of(v: Option<&Value>) -> M {
    v.and_then(|x| x.as_object()).cloned().unwrap_or_default()
}
/// Same as `JSON.stringify(a) === JSON.stringify(b)`: key order counts, numbers by value.
fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => x.as_f64() == y.as_f64(),
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().zip(y.iter()).all(|((k1, v1), (k2, v2))| k1 == k2 && same(v1, v2)),
        _ => a == b,
    }
}
fn same_opt(a: Option<&Value>, b: Option<&Value>) -> bool {
    match (a, b) {
        (None, None) => true,
        (Some(x), Some(y)) => same(x, y),
        _ => false,
    }
}

/// JS `String(number)` (Number::toString), shortest round-trip digits.
fn js_num_str(f: f64) -> String {
    if f == 0.0 { return "0".into() }
    if f.is_nan() { return "NaN".into() }
    if f.is_infinite() { return if f > 0.0 { "Infinity".into() } else { "-Infinity".into() } }
    let sign = if f < 0.0 { "-" } else { "" };
    let e = format!("{:e}", f.abs());
    let (mant, exp) = e.split_once('e').unwrap();
    let digits: String = mant.chars().filter(|c| *c != '.').collect();
    let n = exp.parse::<i32>().unwrap() + 1;
    let k = digits.len() as i32;
    let body = if k <= n && n <= 21 {
        format!("{digits}{}", "0".repeat((n - k) as usize))
    } else if 0 < n && n <= 21 {
        format!("{}.{}", &digits[..n as usize], &digits[n as usize..])
    } else if -6 < n && n <= 0 {
        format!("0.{}{digits}", "0".repeat((-n) as usize))
    } else {
        let ex = n - 1;
        let es = if ex < 0 { format!("-{}", -ex) } else { format!("+{ex}") };
        if k == 1 { format!("{digits}e{es}") } else { format!("{}.{}e{es}", &digits[..1], &digits[1..]) }
    };
    format!("{sign}{body}")
}
fn json_str(s: &str) -> String {
    serde_json::to_string(s).unwrap()
}
/// deletion-sync `canonical`: a stable JSON text, key order by UTF-16.
fn canonical(v: &Value) -> String {
    match v {
        Value::Array(a) => format!("[{}]", a.iter().map(canonical).collect::<Vec<_>>().join(",")),
        Value::Object(o) => {
            let mut keys: Vec<&String> = o.keys().collect();
            keys.sort_by(|a, b| cmp16(a, b));
            format!("{{{}}}", keys.iter().map(|k| format!("{}:{}", json_str(k), canonical(&o[*k]))).collect::<Vec<_>>().join(","))
        }
        Value::Null => "null".into(),
        Value::Bool(b) => b.to_string(),
        Value::Number(n) => js_num_str(n.as_f64().unwrap_or(0.0)),
        Value::String(s) => json_str(s),
    }
}

/* ---------------------------- deletion-sync.ts ---------------------------- */

#[derive(Clone, Debug, Default)]
pub struct Del {
    clock: f64,
    floor: f64,
    adds: BTreeMap<K, f64>,
    deletes: BTreeMap<K, f64>,
    edits: BTreeMap<K, f64>,
    clears: BTreeMap<K, f64>,
    /// clear marks first set by `record_changes`: JS appends them after the existing ones.
    clears_new: Vec<K>,
}

fn time(v: &Value) -> f64 {
    match v {
        Value::Number(n) => {
            let f = n.as_f64().unwrap_or(f64::NAN);
            if f.fract() == 0.0 && f >= 0.0 && f < MAX_SAFE - 1.0 { f + 0.0 } else { 0.0 }
        }
        _ => 0.0,
    }
}
fn search_key(q: &str) -> String {
    js_trim(q).to_lowercase()
}
fn deletion_key(group: &str, id: &str, parent: Option<&str>) -> String {
    if group == "tracks" {
        serde_json::to_string(&json!([group, parent.unwrap_or(""), id])).unwrap()
    } else {
        serde_json::to_string(&json!([group, if group == "searches" { search_key(id) } else { id.to_string() }])).unwrap()
    }
}
fn valid_key(key: &str) -> bool {
    let Ok(Value::Array(parts)) = serde_json::from_str::<Value>(key) else { return false };
    let Some(g) = parts.first().and_then(|g| g.as_str()) else { return false };
    GROUPS.contains(&g) && parts.len() == if g == "tracks" { 3 } else { 2 } && parts[1..].iter().all(|p| p.as_str().map_or(false, |s| !s.is_empty()))
}
fn times(v: Option<&Value>, clears: bool) -> BTreeMap<K, f64> {
    let mut out = BTreeMap::new();
    if let Some(Value::Object(o)) = v {
        for (k, x) in o {
            let ok = if clears { k == "history" || k == "searches" } else { valid_key(k) };
            if ok && time(x) > 0.0 {
                out.insert(K(k.clone()), time(x));
            }
        }
    }
    out
}
pub fn read_del(v: Option<&Value>) -> Del {
    let Some(Value::Object(raw)) = v else { return Del::default() };
    if raw.get("schema").and_then(|s| s.as_f64()) != Some(1.0) || !raw.get("schema").map_or(false, |s| s.is_number()) {
        return Del::default();
    }
    let adds = times(raw.get("adds"), false);
    let deletes = times(raw.get("deletes"), false);
    let edits = times(raw.get("edits"), false);
    let clears = times(raw.get("clears"), true);
    let floor = raw.get("floor").map_or(0.0, time);
    let mut clock = raw.get("clock").map_or(0.0, time).max(floor);
    for m in [&adds, &deletes, &edits, &clears] {
        for t in m.values() {
            clock = clock.max(*t);
        }
    }
    Del { clock, floor, adds, deletes, edits, clears, clears_new: vec![] }
}
impl Del {
    fn to_json(&self) -> Value {
        let m = |x: &BTreeMap<K, f64>| Value::Object(x.iter().map(|(k, v)| (k.0.clone(), num(*v))).collect());
        let clears: M = self.clears.iter().filter(|(k, _)| !self.clears_new.contains(k)).chain(self.clears_new.iter().filter_map(|k| self.clears.get_key_value(k))).map(|(k, v)| (k.0.clone(), num(*v))).collect();
        json!({ "schema": 1, "clock": num(self.clock), "floor": num(self.floor), "adds": m(&self.adds), "deletes": m(&self.deletes), "edits": m(&self.edits), "clears": Value::Object(clears) })
    }
}
fn max_times(a: &BTreeMap<K, f64>, b: &BTreeMap<K, f64>) -> BTreeMap<K, f64> {
    let mut out = a.clone();
    for (k, v) in b {
        let e = out.entry(k.clone()).or_insert(0.0);
        *e = e.max(*v);
    }
    out
}
pub fn join_del(a: &Del, b: &Del) -> Del {
    Del {
        clock: a.clock.max(b.clock),
        floor: a.floor.max(b.floor),
        adds: max_times(&a.adds, &b.adds),
        deletes: max_times(&a.deletes, &b.deletes),
        edits: max_times(&a.edits, &b.edits),
        clears: max_times(&a.clears, &b.clears),
        clears_new: vec![],
    }
}
fn live_keys(state: &M) -> HashSet<String> {
    let mut keys = HashSet::new();
    for group in GROUPS {
        if group == "tracks" {
            continue;
        }
        let Some(Value::Array(items)) = state.get(group) else { continue };
        for item in items {
            let id: Option<String> = if group == "searches" {
                Some(item.as_str().map(search_key).unwrap_or_default())
            } else {
                get(item, "id").and_then(|x| x.as_str()).map(|s| s.to_string())
            };
            let Some(id) = id.filter(|s| !s.is_empty()) else { continue };
            keys.insert(deletion_key(group, &id, None));
            if group == "playlists" {
                if let Some(Value::Array(tracks)) = get(item, "tracks") {
                    for t in tracks {
                        if let Some(tid) = get(t, "id").and_then(|x| x.as_str()).filter(|s| !s.is_empty()) {
                            keys.insert(deletion_key("tracks", tid, Some(&id)));
                        }
                    }
                }
            }
        }
    }
    keys
}
pub fn compact_del(meta: &Del, state: &M) -> Del {
    let live = live_keys(state);
    let mut tombs: Vec<(&K, f64)> = meta.deletes.iter().map(|(k, v)| (k, *v)).collect();
    tombs.sort_by(|(ak, at), (bk, bt)| bt.partial_cmp(at).unwrap_or(Ordering::Equal).then_with(|| ak.cmp(bk)));
    let mut floor = meta.floor;
    for (_, t) in tombs.iter().skip(TOMBSTONE_LIMIT) {
        floor = floor.max(*t);
    }
    let keep = |m: &BTreeMap<K, f64>| m.iter().filter(|(k, _)| live.contains(&k.0)).map(|(k, v)| (k.clone(), *v)).collect::<BTreeMap<_, _>>();
    Del {
        clock: meta.clock,
        floor,
        adds: keep(&meta.adds),
        edits: keep(&meta.edits),
        clears: meta.clears.clone(),
        clears_new: meta.clears_new.clone(),
        deletes: tombs.iter().filter(|(_, t)| *t > floor).map(|(k, t)| ((*k).clone(), *t)).collect(),
    }
}
/// `recordDeletionChanges` (user mutations only). `now` stands in for Date.now().
pub fn record_changes(state: &Value, next: &Value, changes: &Value, now: f64) -> Del {
    let s = obj_of(Some(state));
    let mut meta = read_del(s.get("deletionSync"));
    let at = now.max(meta.clock + 1.0);
    meta.clock = at;
    for c in changes.as_array().map(|a| a.as_slice()).unwrap_or(&[]) {
        let kind = get(c, "kind").and_then(|x| x.as_str()).unwrap_or("");
        let group = get(c, "group").and_then(|x| x.as_str()).unwrap_or("");
        if kind == "clear" {
            if group == "history" || group == "searches" {
                let k = K(group.to_string());
                if !meta.clears.contains_key(&k) {
                    meta.clears_new.push(k.clone());
                }
                meta.clears.insert(k, at);
            }
            continue;
        }
        let Some(id) = get(c, "id").filter(|x| truthy(x)).and_then(|x| x.as_str()) else { continue };
        let parent = get(c, "parent").and_then(|x| x.as_str());
        let key = K(deletion_key(group, id, parent));
        match kind {
            "add" => meta.adds.insert(key, at),
            "delete" => meta.deletes.insert(key, at),
            _ => meta.edits.insert(key, at),
        };
    }
    let mut merged = s;
    spread(&mut merged, &obj_of(Some(next)));
    compact_del(&meta, &merged)
}
fn survives(meta: &Del, joined: &Del, group: &str, id: &str, parent: Option<&str>) -> bool {
    let key = K(deletion_key(group, id, parent));
    let added = meta.adds.get(&key).copied().unwrap_or(0.0);
    (meta.floor >= joined.floor || added > joined.floor)
        && added > joined.deletes.get(&key).copied().unwrap_or(-1.0)
        && added > joined.clears.get(&K(group.to_string())).copied().unwrap_or(-1.0)
}

#[derive(Clone, Copy)]
enum IdOf {
    Track,
    Search,
}
fn track_id(v: &Value) -> String {
    get(v, "id").and_then(|x| x.as_str()).unwrap_or("").to_string()
}
impl IdOf {
    fn of(self, v: &Value) -> String {
        match self {
            IdOf::Track => track_id(v),
            IdOf::Search => v.as_str().map(search_key).unwrap_or_default(),
        }
    }
}
struct Ctx<'a> {
    am: &'a Del,
    bm: &'a Del,
    joined: &'a Del,
}
/// `mergeDeletionRecords`: timestamp order, stable id ties; latest metadata edit wins, then stable JSON.
fn merge_records(a: Option<&Value>, b: Option<&Value>, c: &Ctx, group: &str, id_of: IdOf, parent: Option<&str>, cap: Option<usize>) -> Vec<Value> {
    let mut records: HashMap<String, (Value, f64, f64)> = HashMap::new();
    for (input, meta) in [(a, c.am), (b, c.bm)] {
        let Some(Value::Array(items)) = input else { continue };
        for item in items {
            let id = id_of.of(item);
            if id.is_empty() || !survives(meta, c.joined, group, &id, parent) {
                continue;
            }
            let key = K(deletion_key(group, &id, parent));
            let added = meta.adds.get(&key).copied().unwrap_or(0.0);
            let edited = added.max(meta.edits.get(&key).copied().unwrap_or(0.0));
            match records.get(&id) {
                None => {
                    records.insert(id, (item.clone(), added, edited));
                }
                Some((old_item, old_added, old_edited)) => {
                    let winner = edited > *old_edited || (edited == *old_edited && cmp16(&canonical(item), &canonical(old_item)) == Ordering::Less);
                    let rec = (if winner { item.clone() } else { old_item.clone() }, added.max(*old_added), if winner { edited } else { *old_edited });
                    records.insert(id, rec);
                }
            }
        }
    }
    let mut v: Vec<(String, (Value, f64, f64))> = records.into_iter().collect();
    v.sort_by(|(ak, a), (bk, b)| b.1.partial_cmp(&a.1).unwrap_or(Ordering::Equal).then_with(|| cmp16(ak, bk)));
    let n = cap.unwrap_or(usize::MAX);
    v.into_iter().take(n).map(|(_, r)| r.0).collect()
}

/* ------------------------------ sync-merge.ts ------------------------------ */

fn state_of(p: &Value) -> M {
    obj_of(get(p, "state"))
}
fn env(state: M, version: f64) -> Value {
    json!({ "state": Value::Object(state), "version": num(version) })
}
fn valid_version(v: Option<&Value>) -> f64 {
    match v {
        Some(Value::Number(n)) => {
            let f = n.as_f64().unwrap_or(f64::NAN);
            if f.fract() == 0.0 && f >= 0.0 && f <= MAX_SAFE { f + 0.0 } else { 0.0 }
        }
        _ => 0.0,
    }
}
fn merged_version(a: &Value, b: &Value, minimum: f64) -> f64 {
    minimum.max(valid_version(get(a, "version"))).max(valid_version(get(b, "version")))
}
fn arr_or_empty(v: Option<&Value>) -> Vec<Value> {
    v.and_then(|x| x.as_array()).cloned().unwrap_or_default()
}

fn in_playlist_order(survivors: Vec<Value>, am: &Del, bm: &Del, pid: &str, local: Option<&Value>, remote: Option<&Value>) -> Vec<Value> {
    let added_at = |id: &str| -> f64 {
        let k = K(deletion_key("tracks", id, Some(pid)));
        am.adds.get(&k).copied().unwrap_or(0.0).max(bm.adds.get(&k).copied().unwrap_or(0.0))
    };
    let by_added = |x: &Value, y: &Value| -> Ordering {
        let (xi, yi) = (track_id(x), track_id(y));
        (added_at(&xi) - added_at(&yi)).partial_cmp(&0.0).unwrap_or(Ordering::Equal).then_with(|| cmp16(&xi, &yi))
    };
    let order = |p: Option<&Value>| -> Vec<String> { p.and_then(|p| get(p, "tracks")).and_then(|t| t.as_array()).map(|a| a.iter().map(track_id).collect()).unwrap_or_default() };
    let la = n0(local.and_then(|p| get(p, "orderedAt")));
    let ra = n0(remote.and_then(|p| get(p, "orderedAt")));
    if la == 0.0 && ra == 0.0 {
        let mut s = survivors;
        s.sort_by(|x, y| by_added(x, y));
        return s;
    }
    let (lo, ro) = (order(local), order(remote));
    let (ljoin, rjoin) = (lo.join("\u{0}"), ro.join("\u{0}"));
    let base = if la > ra || (la == ra && cmp16(&ljoin, &rjoin) != Ordering::Greater) { lo } else { ro };
    let mut rank: HashMap<String, usize> = HashMap::new();
    for (i, id) in base.into_iter().enumerate() {
        rank.insert(id, i);
    }
    let mut known: Vec<Value> = survivors.iter().filter(|t| rank.contains_key(&track_id(t))).cloned().collect();
    known.sort_by_key(|t| rank[&track_id(t)]);
    let mut fresh: Vec<Value> = survivors.iter().filter(|t| !rank.contains_key(&track_id(t))).cloned().collect();
    fresh.sort_by(|x, y| by_added(x, y));
    known.extend(fresh);
    known
}

pub fn merge_library(lp: &Value, rp: &Value, local_device: &Value) -> Value {
    let local = state_of(lp);
    let remote = state_of(rp);
    let am = read_del(local.get("deletionSync"));
    let bm = read_del(remote.get("deletionSync"));
    let joined = join_del(&am, &bm);
    let c = Ctx { am: &am, bm: &bm, joined: &joined };
    let arr = |v: Vec<Value>| Value::Array(v);
    let liked = merge_records(local.get("liked"), remote.get("liked"), &c, "liked", IdOf::Track, None, None);
    let history = merge_records(local.get("history"), remote.get("history"), &c, "history", IdOf::Track, None, Some(200));
    let folders = merge_records(local.get("folders"), remote.get("folders"), &c, "folders", IdOf::Track, None, None);
    let followed = merge_records(local.get("followedArtists"), remote.get("followedArtists"), &c, "followedArtists", IdOf::Track, None, None);
    let lpl = arr_or_empty(local.get("playlists"));
    let rpl = arr_or_empty(remote.get("playlists"));
    let metadata = |items: &[Value]| -> Value {
        Value::Array(items.iter().filter(|i| !track_id(i).is_empty()).map(|i| Value::Object(without(i.as_object().unwrap(), "tracks"))).collect())
    };
    let (lmeta, rmeta) = (metadata(&lpl), metadata(&rpl));
    let metas = merge_records(Some(&lmeta), Some(&rmeta), &c, "playlists", IdOf::Track, None, None);
    let playlists: Vec<Value> = metas
        .into_iter()
        .map(|p| {
            let pid = track_id(&p);
            let tracks_of = |items: &[Value], meta: &Del| -> Value {
                if survives(meta, &joined, "playlists", &pid, None) {
                    Value::Array(items.iter().filter(|i| track_id(i) == pid).flat_map(|i| arr_or_empty(get(i, "tracks"))).collect())
                } else {
                    Value::Array(vec![])
                }
            };
            let (lt, rt) = (tracks_of(&lpl, &am), tracks_of(&rpl, &bm));
            let survivors = merge_records(Some(&lt), Some(&rt), &c, "tracks", IdOf::Track, Some(&pid), None);
            let lp_side = lpl.iter().find(|i| track_id(i) == pid);
            let rp_side = rpl.iter().find(|i| track_id(i) == pid);
            let mut next = p.as_object().cloned().unwrap_or_default();
            next.insert("tracks".into(), arr(in_playlist_order(survivors, &am, &bm, &pid, lp_side, rp_side)));
            let ordered_at = n0(lp_side.and_then(|x| get(x, "orderedAt"))).max(n0(rp_side.and_then(|x| get(x, "orderedAt"))));
            if ordered_at != 0.0 {
                next.insert("orderedAt".into(), num_json(ordered_at));
            } else {
                next = without(&next, "orderedAt");
            }
            if let Some(f) = next.get("folderId").filter(|f| truthy(f)) {
                if !folders.iter().any(|x| get(x, "id") == Some(f)) {
                    next = without(&next, "folderId");
                }
            }
            Value::Object(next)
        })
        .collect();

    let local_pins = obj_of(local.get("pinnedSingles"));
    let remote_pins = obj_of(remote.get("pinnedSingles"));
    let mut pins;
    if truthy_opt(remote_pins.get("v2")) && !truthy_opt(local_pins.get("v2")) {
        pins = local_pins.clone();
        spread(&mut pins, &remote_pins);
    } else {
        pins = remote_pins.clone();
        spread(&mut pins, &local_pins);
    }

    let mut st = remote.clone();
    spread(&mut st, &local);
    st.insert("liked".into(), arr(liked));
    st.insert("history".into(), arr(history));
    st.insert("playlists".into(), arr(playlists));
    st.insert("folders".into(), arr(folders));
    st.insert("followedArtists".into(), arr(followed));
    st.insert("pinnedSingles".into(), Value::Object(pins));
    let downloads = nn(local_device.as_object().and_then(|d| d.get("downloads"))).or(nn(local.get("downloads"))).cloned().unwrap_or_else(|| json!({}));
    st.insert("downloads".into(), downloads);
    let ds = compact_del(&joined, &st).to_json();
    st.insert("deletionSync".into(), ds);
    env(st, merged_version(lp, rp, 1.0))
}

pub fn merge_listening(lp: &Value, rp: &Value) -> Value {
    let local = state_of(lp);
    let remote = state_of(rp);
    let (a, b) = (obj_of(local.get("skips")), obj_of(remote.get("skips")));
    let mut names: Vec<&String> = a.keys().collect();
    for k in b.keys() {
        if !a.contains_key(k) {
            names.push(k);
        }
    }
    let field = |m: &M, artist: &str, f: &str| -> Value { nn(m.get(artist).and_then(|e| get(e, f))).cloned().unwrap_or(json!(0)) };
    let mut skips = M::new();
    for artist in names {
        let count = to_number(&field(&a, artist, "count")).max(to_number(&field(&b, artist, "count")));
        let count = if to_number(&field(&a, artist, "count")).is_nan() || to_number(&field(&b, artist, "count")).is_nan() { f64::NAN } else { count };
        if count <= 0.0 {
            continue;
        }
        let ua = to_number(&field(&a, artist, "updatedAt"));
        let ub = to_number(&field(&b, artist, "updatedAt"));
        let upd = if ua.is_nan() || ub.is_nan() { f64::NAN } else { ua.max(ub) };
        skips.insert(artist.clone(), json!({ "count": num_json(count), "updatedAt": num_json(upd) }));
    }
    let mut st = remote.clone();
    spread(&mut st, &local);
    st.insert("skips".into(), Value::Object(skips));
    let ver = n0(local.get("version")).max(n0(remote.get("version")));
    st.insert("version".into(), num(ver));
    env(st, merged_version(lp, rp, 0.0))
}

pub fn merge_recent_searches(lp: &Value, rp: &Value) -> Value {
    let local = state_of(lp);
    let remote = state_of(rp);
    let am = read_del(local.get("deletionSync"));
    let bm = read_del(remote.get("deletionSync"));
    let joined = join_del(&am, &bm);
    let c = Ctx { am: &am, bm: &bm, joined: &joined };
    let searches = merge_records(local.get("searches"), remote.get("searches"), &c, "searches", IdOf::Search, None, Some(8));
    let mut st = remote.clone();
    spread(&mut st, &local);
    st.insert("searches".into(), Value::Array(searches));
    let ds = compact_del(&joined, &st).to_json();
    st.insert("deletionSync".into(), ds);
    env(st, merged_version(lp, rp, 0.0))
}

pub fn strip_device_settings(p: &Value) -> Value {
    let mut clean = state_of(p);
    for f in DEVICE_SETTINGS_FIELDS {
        clean = without(&clean, f);
    }
    env(clean, n0(get(p, "version")))
}
pub fn merge_settings(lp: &Value, rp: &Value, local_device: &Value) -> Value {
    let remote = strip_device_settings(rp);
    let local = state_of(lp);
    let mut st = obj_of(get(&remote, "state"));
    spread(&mut st, &local);
    spread(&mut st, &obj_of(Some(local_device)));
    env(st, merged_version(lp, rp, 0.0))
}

fn merge_named(x: Option<&Value>, y: Option<&Value>) -> Option<Value> {
    if !truthy_opt(x) {
        return y.cloned();
    }
    if !truthy_opt(y) {
        return x.cloned();
    }
    let ms = |v: &Value| nn(get(v, "ms")).cloned().unwrap_or(json!(0));
    if js_gt(&ms(y.unwrap()), &ms(x.unwrap())) { y.cloned() } else { x.cloned() }
}
fn merge_named_records(x: Option<&Value>, y: Option<&Value>) -> Value {
    let (xs, ys) = (obj_of(x), obj_of(y));
    let mut keys: Vec<&String> = xs.keys().collect();
    for k in ys.keys() {
        if !xs.contains_key(k) {
            keys.push(k);
        }
    }
    let mut out = M::new();
    for k in keys {
        if FORBIDDEN.contains(&k.as_str()) {
            continue;
        }
        if let Some(v) = merge_named(xs.get(k), ys.get(k)) {
            out.insert(k.clone(), v);
        }
    }
    Value::Object(out)
}
/// `Object.entries({...v})`: an object's own entries, a string's characters, an array's items by index.
fn spread_entries(v: Option<&Value>) -> Vec<(String, Value)> {
    match v {
        Some(Value::Object(o)) => o.iter().map(|(k, x)| (k.clone(), x.clone())).collect(),
        Some(Value::String(s)) => String::from_utf16_lossy(&s.encode_utf16().collect::<Vec<_>>()).chars().enumerate().map(|(i, c)| (i.to_string(), Value::String(c.to_string()))).collect(),
        Some(Value::Array(a)) => a.iter().enumerate().map(|(i, x)| (i.to_string(), x.clone())).collect(),
        _ => vec![],
    }
}
fn entry_at<'a>(m: &'a [(String, Value)], k: &str) -> Option<&'a Value> {
    m.iter().find(|(x, _)| x == k).map(|(_, v)| v)
}
/// An insertion-ordered `Map<month, bucket>`; a later duplicate replaces the value, not the place.
fn month_map(v: Option<&Value>) -> Vec<(String, Value)> {
    let mut out: Vec<(String, Value)> = vec![];
    for b in v.and_then(|x| x.as_array()).map(|a| a.as_slice()).unwrap_or(&[]) {
        if !b.is_object() { continue }
        if let Some(m) = get(b, "month").and_then(|m| m.as_str()) {
            match out.iter_mut().find(|(k, _)| k == m) {
                Some(slot) => slot.1 = b.clone(),
                None => out.push((m.to_string(), b.clone())),
            }
        }
    }
    out
}
pub fn merge_listening_history(lp: &Value, rp: &Value) -> Value {
    let local = state_of(lp);
    let remote = state_of(rp);
    let a = month_map(local.get("buckets"));
    let b = month_map(remote.get("buckets"));
    let mut buckets: Vec<Value> = vec![];
    for (month, lb) in &a {
        let Some((_, rb)) = b.iter().find(|(k, _)| k == month) else {
            buckets.push(lb.clone());
            continue;
        };
        let hour = |bk: &Value, i: usize| -> f64 {
            match get(bk, "hours") {
                Some(Value::Array(h)) => n0(h.get(i)),
                Some(Value::String(s)) => s.encode_utf16().nth(i).map_or(0.0, |u| n0(Some(&Value::String(String::from_utf16_lossy(&[u]))))),
                _ => 0.0,
            }
        };
        let hours: Vec<Value> = (0..24).map(|i| num_json(hour(lb, i).max(hour(rb, i)))).collect();
        let (ld, rd) = (spread_entries(get(lb, "days")), spread_entries(get(rb, "days")));
        let mut days = M::new();
        for (d, _) in rd.iter().chain(ld.iter()) {
            days.insert(d.clone(), num_json(n0(entry_at(&rd, d)).max(n0(entry_at(&ld, d)))));
        }
        buckets.push(json!({
            "month": month,
            "tracks": merge_named_records(get(lb, "tracks"), get(rb, "tracks")),
            "artists": merge_named_records(get(lb, "artists"), get(rb, "artists")),
            "albums": merge_named_records(get(lb, "albums"), get(rb, "albums")),
            "hours": hours,
            "days": Value::Object(days),
        }));
    }
    for (month, rb) in &b {
        if !a.iter().any(|(k, _)| k == month) {
            buckets.push(rb.clone());
        }
    }
    buckets.sort_by(|x, y| cmp16(get(x, "month").and_then(|m| m.as_str()).unwrap_or(""), get(y, "month").and_then(|m| m.as_str()).unwrap_or("")));
    let mut st = remote.clone();
    spread(&mut st, &local);
    st.insert("buckets".into(), Value::Array(buckets));
    env(st, merged_version(lp, rp, 0.0))
}

pub fn merge_artist_meta(lp: &Value, rp: &Value) -> Value {
    let local = state_of(lp);
    let remote = state_of(rp);
    let (a, b) = (obj_of(local.get("byName")), obj_of(remote.get("byName")));
    let mut by_name = M::new();
    for (name, meta) in a.iter().chain(b.iter()) {
        let resolved = |v: &Value| nn(get(v, "resolvedAt")).cloned().unwrap_or(json!(0));
        let take = match by_name.get(name) {
            Some(cur) if truthy(cur) => js_gt(&resolved(meta), &resolved(cur)),
            _ => true,
        };
        if take {
            by_name.insert(name.clone(), meta.clone());
        }
    }
    let mut st = remote.clone();
    spread(&mut st, &local);
    st.insert("byName".into(), Value::Object(by_name));
    env(st, merged_version(lp, rp, 0.0))
}

pub fn merge_sync_meta(disk: &Value, memory: &Value) -> Value {
    let (ds, ms) = (obj_of(get(disk, "stores")), obj_of(get(memory, "stores")));
    let mut names: Vec<&String> = ds.keys().collect();
    for k in ms.keys() {
        if !ds.contains_key(k) {
            names.push(k);
        }
    }
    let f = |m: &M, n: &str, k: &str| m.get(n).and_then(|e| get(e, k)).and_then(|x| x.as_f64()).unwrap_or(0.0);
    let mut stores = M::new();
    for n in names {
        stores.insert(n.clone(), json!({ "syncedAt": num(f(&ds, n, "syncedAt").max(f(&ms, n, "syncedAt"))), "changedAt": num(f(&ds, n, "changedAt").max(f(&ms, n, "changedAt"))) }));
    }
    let mut out = M::new();
    out.insert("stores".into(), Value::Object(stores));
    if let Some(u) = nn(get(memory, "lastUserId")).or(nn(get(disk, "lastUserId"))) {
        out.insert("lastUserId".into(), u.clone());
    }
    Value::Object(out)
}

/* -------------------- sync.ts: what leaves and what comes back -------------------- */

fn id_of(v: &Value) -> Option<&Value> {
    get(v, "id")
}
fn is_local_track(t: &Value) -> bool {
    id_of(t).and_then(|i| i.as_str()).map_or(false, |s| s.starts_with("local:"))
}
fn tracks_of(p: &Value) -> Vec<Value> {
    arr_or_empty(get(p, "tracks"))
}
/// Every song is from this computer: the playlist stays on this device altogether.
fn stays_on_device(p: &Value) -> bool {
    let t = tracks_of(p);
    !t.is_empty() && t.iter().all(is_local_track)
}
fn without_path(t: &Value) -> Value {
    match t {
        Value::Object(m) if m.contains_key("localPath") => Value::Object(without(m, "localPath")),
        _ => t.clone(),
    }
}
/// `stripForUpload` for the `library` store (settings use `strip_device_settings`, history `stats.fitForSync`).
pub fn strip_library_for_upload(data: &Value) -> Value {
    let Some(state) = get(data, "state").and_then(|s| s.as_object()).filter(|_| data.is_object()) else { return data.clone() };
    let mut keep = without(state, "downloads");
    let map_tracks = |v: &Value| -> Value {
        match v {
            Value::Array(a) => Value::Array(a.iter().map(without_path).collect()),
            _ => v.clone(),
        }
    };
    for k in ["liked", "history"] {
        if let Some(v) = keep.get(k).cloned() {
            keep.insert(k.into(), map_tracks(&v));
        }
    }
    if let Some(Value::Array(pl)) = keep.get("playlists").cloned() {
        let out: Vec<Value> = pl
            .iter()
            .filter(|p| !stays_on_device(p))
            .map(|p| match p {
                Value::Object(m) => {
                    let mut rest = without(m, "device");
                    let tracks: Vec<Value> = tracks_of(p).iter().filter(|t| !is_local_track(t)).map(without_path).collect();
                    rest.insert("tracks".into(), Value::Array(tracks));
                    Value::Object(rest)
                }
                _ => p.clone(),
            })
            .collect();
        keep.insert("playlists".into(), Value::Array(out));
    }
    let mut out = data.as_object().cloned().unwrap_or_default();
    out.insert("state".into(), Value::Object(keep));
    Value::Object(out)
}

/// The cloud copy's songs with this device's own songs put back after the streamed song they followed (or first).
pub fn with_local_songs(remote: &[Value], here: &[Value]) -> Vec<Value> {
    let mut out: Vec<Value> = remote.iter().filter(|t| !is_local_track(t)).cloned().collect();
    let mut anchor: Option<Option<Value>> = None; // None = null; Some(None) = undefined
    let mut run = 0usize;
    for t in here {
        if !is_local_track(t) {
            anchor = Some(id_of(t).cloned());
            run = 0;
            continue;
        }
        let at: isize = match &anchor {
            None => -1,
            Some(a) => out.iter().position(|o| id_of(o).cloned() == *a).map_or(-1, |i| i as isize),
        };
        let idx = ((at + 1) as usize + run).min(out.len());
        out.insert(idx, t.clone());
        run += 1;
    }
    out
}

/// This device's own fields of a store (`local` is the store's envelope, or null).
pub fn local_device_state(name: &str, local: &Value) -> Value {
    let state = state_of(local);
    match name {
        "library" => {
            let pls: Vec<Value> = arr_or_empty(state.get("playlists")).into_iter().filter(|p| tracks_of(p).iter().any(is_local_track)).collect();
            json!({ "downloads": nn(state.get("downloads")).cloned().unwrap_or_else(|| json!({})), "localPlaylists": pls })
        }
        "settings" => {
            let mut out = M::new();
            for f in DEVICE_SETTINGS_FIELDS {
                if let Some(v) = state.get(f) {
                    out.insert(f.into(), v.clone());
                }
            }
            Value::Object(out)
        }
        _ => json!({}),
    }
}

fn id_key(p: &Value) -> String {
    match id_of(p) {
        Some(v) => canonical(v),
        None => "undefined".into(),
    }
}
/// A cloud copy that replaces a local store, with this device's own fields put back.
pub fn with_device_state(name: &str, payload: &Value, device: &Value) -> Value {
    let Some(state) = get(payload, "state").filter(|s| truthy(s)).and_then(|s| s.as_object()) else { return payload.clone() };
    let dev = obj_of(Some(device));
    if dev.is_empty() {
        return payload.clone();
    }
    let mut outer = payload.as_object().cloned().unwrap_or_default();
    if name != "library" {
        let mut st = state.clone();
        spread(&mut st, &dev);
        outer.insert("state".into(), Value::Object(st));
        return Value::Object(outer);
    }
    let mine = arr_or_empty(dev.get("localPlaylists"));
    let fields = without(&dev, "localPlaylists");
    let mut here: HashMap<String, &Value> = HashMap::new();
    for p in &mine {
        here.insert(id_key(p), p);
    }
    let remote = arr_or_empty(state.get("playlists"));
    let remote_ids: HashSet<String> = remote.iter().map(id_key).collect();
    let mut playlists: Vec<Value> = mine.iter().filter(|p| stays_on_device(p) && !remote_ids.contains(&id_key(p))).cloned().collect();
    for p in &remote {
        match (here.get(&id_key(p)), p) {
            (Some(h), Value::Object(m)) => {
                let mut c = m.clone();
                c.insert("tracks".into(), Value::Array(with_local_songs(&tracks_of(p), &tracks_of(h))));
                playlists.push(Value::Object(c));
            }
            _ => playlists.push(p.clone()),
        }
    }
    let mut st = state.clone();
    spread(&mut st, &fields);
    st.insert("playlists".into(), Value::Array(playlists));
    outer.insert("state".into(), Value::Object(st));
    Value::Object(outer)
}

/* ---------------------------- cloud-payload.ts ---------------------------- */

fn text(v: &Value) -> bool {
    v.as_str().map_or(false, |s| len16(s) <= 16_384)
}
fn id_ok(v: &Value) -> bool {
    text(v) && v.as_str().map_or(false, |s| {
        let n = len16(s);
        n > 0 && n <= 1024 && !FORBIDDEN.contains(&s)
    })
}
fn timestamp(v: &Value) -> bool {
    match v {
        Value::Number(n) => n.as_f64().map_or(false, |f| f.fract() == 0.0 && f >= 0.0 && f <= MAX_SAFE),
        _ => false,
    }
}
fn finite_ge0(v: Option<&Value>) -> bool {
    v.and_then(|x| x.as_f64()).map_or(false, |f| f.is_finite() && f >= 0.0)
}
fn artwork_url_ok(url: &str) -> bool {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(r"(?i-u)^(https?://|data:image/|blob:|localart:)").unwrap()).is_match(url)
}
struct Invalid;

fn bounded_json(root: &Value) -> Result<(), Invalid> {
    struct S { nodes: usize, bytes: usize }
    fn visit(v: &Value, depth: usize, s: &mut S) -> Result<(), Invalid> {
        s.nodes += 1;
        if s.nodes > MAX_NODES || depth > 24 {
            return Err(Invalid);
        }
        match v {
            Value::Null | Value::Bool(_) => s.bytes += 5,
            Value::Number(n) => {
                if !n.as_f64().map_or(false, |f| f.is_finite()) { return Err(Invalid) }
                s.bytes += 24
            }
            Value::String(t) => {
                if len16(t) > MAX_CLOUD_PAYLOAD_BYTES { return Err(Invalid) }
                s.bytes += json_str(t).len()
            }
            Value::Array(a) => {
                if a.len() > 50_000 { return Err(Invalid) }
                s.bytes += a.len() + 2;
                for i in a { visit(i, depth + 1, s)? }
            }
            Value::Object(o) => {
                s.bytes += 2;
                for (k, i) in o {
                    if FORBIDDEN.contains(&k.as_str()) || len16(k) > 1024 { return Err(Invalid) }
                    s.bytes += json_str(k).len() + 2;
                    visit(i, depth + 1, s)?
                }
            }
        }
        if s.bytes > MAX_CLOUD_PAYLOAD_BYTES { return Err(Invalid) }
        Ok(())
    }
    visit(root, 0, &mut S { nodes: 0, bytes: 0 })
}

fn clean_records(value: Option<Value>, mut check: impl FnMut(&mut M) -> bool) -> Option<Vec<Value>> {
    let Some(Value::Array(arr)) = value else { return None };
    let mut seen: HashSet<String> = HashSet::new();
    let mut out = vec![];
    for entry in arr {
        let Value::Object(mut m) = entry else { continue };
        let Some(idv) = m.get("id") else { continue };
        if !id_ok(idv) { continue }
        let id = idv.as_str().unwrap().to_string();
        if seen.contains(&id) || !check(&mut m) { continue }
        seen.insert(id);
        out.push(Value::Object(m));
    }
    Some(out)
}
fn track_ok(t: &mut M) -> bool {
    t.get("title").map_or(false, text) && t.get("artist").map_or(false, text) && t.get("thumb").map_or(false, text) && finite_ge0(t.get("duration"))
}
fn strip_unsafe_thumbs(records: Option<&mut Value>) {
    if let Some(Value::Array(a)) = records {
        for r in a {
            if let Value::Object(m) = r {
                if let Some(Value::String(t)) = m.get("thumb") {
                    if !t.is_empty() && !artwork_url_ok(t) {
                        m.insert("thumb".into(), json!(""));
                    }
                }
            }
        }
    }
}
fn playlist_ok(p: &mut M) -> bool {
    if !(p.get("name").map_or(false, text) && p.get("createdAt").map_or(false, timestamp) && p.get("tracks").map_or(false, |t| t.is_array())) {
        return false;
    }
    strip_unsafe_thumbs(p.get_mut("tracks"));
    if p.get("orderedAt").map_or(false, |o| !timestamp(o)) {
        *p = without(p, "orderedAt");
    }
    let tracks = clean_records(p.get("tracks").cloned(), track_ok).unwrap_or_default();
    p.insert("tracks".into(), Value::Array(tracks));
    p.get("folderId").map_or(true, id_ok) && p.get("pinned").map_or(true, |v| v.is_boolean())
}
fn or_null(m: &M, k: &str) -> Value {
    m.get(k).cloned().unwrap_or(Value::Null)
}

fn sanitize_library(state: &mut M) -> bool {
    let mut sanitized = false;
    *state = without(state, "downloads");
    for key in ["liked", "history"] {
        let before = or_null(state, key);
        strip_unsafe_thumbs(state.get_mut(key));
        let clean = clean_records(state.get(key).cloned(), track_ok);
        if state.contains_key(key) {
            state.insert(key.into(), Value::Array(clean.unwrap_or_default()));
        }
        if !same_opt(state.get(key), Some(&before)) {
            sanitized = true;
        }
    }
    if state.contains_key("playlists") {
        let before = or_null(state, "playlists");
        if !state["playlists"].is_array() {
            state.insert("playlists".into(), json!([]));
        }
        strip_unsafe_thumbs(state.get_mut("playlists"));
        if let Some(clean) = clean_records(state.get("playlists").cloned(), playlist_ok) {
            state.insert("playlists".into(), Value::Array(clean));
        }
        if !same(&state["playlists"], &before) {
            sanitized = true;
        }
    }
    let before_folders = or_null(state, "folders");
    let folders = clean_records(state.get("folders").cloned(), |f| f.get("name").map_or(false, text) && f.get("createdAt").map_or(false, timestamp));
    if state.contains_key("folders") {
        state.insert("folders".into(), Value::Array(folders.unwrap_or_default()));
    }
    let before_follows = or_null(state, "followedArtists");
    let follows = clean_records(state.get("followedArtists").cloned(), |a| a.get("name").map_or(false, text) && a.get("followedAt").map_or(false, timestamp));
    if state.contains_key("followedArtists") {
        state.insert("followedArtists".into(), Value::Array(follows.unwrap_or_default()));
    }
    if !same(&or_null(state, "folders"), &before_folders) || !same(&or_null(state, "followedArtists"), &before_follows) {
        sanitized = true;
    }
    if let Some(v) = state.get("pinnedSingles").cloned() {
        if let Value::Object(m) = &v {
            let kept: M = m.iter().filter(|(_, x)| x.is_boolean()).map(|(k, x)| (k.clone(), x.clone())).collect();
            state.insert("pinnedSingles".into(), Value::Object(kept));
        } else {
            *state = without(state, "pinnedSingles");
        }
        if !same(&or_null(state, "pinnedSingles"), &v) {
            sanitized = true;
        }
    }
    if let Some(v) = state.get("libraryOrder").cloned() {
        let next: Vec<Value> = match &v {
            Value::Array(a) => a.iter().filter(|k| k.as_str().map_or(false, |s| len16(s) > 0 && len16(s) <= 200)).take(5000).cloned().collect(),
            _ => vec![],
        };
        state.insert("libraryOrder".into(), Value::Array(next));
        if !same(&state["libraryOrder"], &v) {
            sanitized = true;
        }
    }
    sanitized
}

fn sanitize_history(state: &mut M) -> bool {
    let counters = |v: &M| finite_ge0(v.get("ms")) && finite_ge0(v.get("plays"));
    let track_entry = |v: &Value| v.as_object().map_or(false, |o| o.get("title").map_or(false, text) && o.get("artist").map_or(false, text) && o.get("thumb").map_or(false, text) && counters(o));
    let name_entry = |v: &Value| v.as_object().map_or(false, |o| o.get("name").map_or(false, text) && counters(o));
    let safe_thumb = |v: &mut Value| {
        if let Value::Object(m) = v {
            if let Some(Value::String(t)) = m.get("thumb") {
                if !t.is_empty() && !artwork_url_ok(t) {
                    m.insert("thumb".into(), json!(""));
                }
            }
        }
    };
    let trim = |rec: Option<&Value>, max: usize| -> M {
        let Some(Value::Object(o)) = rec else { return M::new() };
        if o.len() <= max {
            return o.clone();
        }
        let mut keys: Vec<&String> = o.keys().collect();
        let ms = |k: &String| n0(o.get(k).and_then(|v| get(v, "ms")));
        keys.sort_by(|a, b| (ms(b) - ms(a)).partial_cmp(&0.0).unwrap_or(Ordering::Equal));
        keys.into_iter().take(max).map(|k| (k.clone(), o[k].clone())).collect()
    };
    let Some(before) = state.get("buckets").cloned() else { return false };
    static MONTH: OnceLock<Regex> = OnceLock::new();
    static DAY: OnceLock<Regex> = OnceLock::new();
    let month_re = MONTH.get_or_init(|| Regex::new(r"^[0-9]{4}-[0-9]{2}$").unwrap());
    let day_re = DAY.get_or_init(|| Regex::new(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$").unwrap());
    let mut seen: HashSet<String> = HashSet::new();
    let mut clean: Vec<M> = vec![];
    for b in before.as_array().cloned().unwrap_or_default() {
        let Value::Object(mut b) = b else { continue };
        let Some(month) = b.get("month").filter(|m| text(m)).and_then(|m| m.as_str()).map(|s| s.to_string()) else { continue };
        if !month_re.is_match(&month) || seen.contains(&month) {
            continue;
        }
        seen.insert(month);
        let mut tracks = trim(b.get("tracks"), 600);
        let mut artists = trim(b.get("artists"), 400);
        let mut albums = trim(b.get("albums"), 400);
        let mut kept = M::new();
        for (k, mut v) in std::mem::take(&mut tracks) {
            if track_entry(&v) {
                safe_thumb(&mut v);
                kept.insert(k, v);
            }
        }
        tracks = kept;
        for rec in [&mut artists, &mut albums] {
            let mut kept = M::new();
            for (k, mut v) in std::mem::take(rec) {
                if name_entry(&v) {
                    safe_thumb(&mut v);
                    kept.insert(k, v);
                }
            }
            *rec = kept;
        }
        b.insert("tracks".into(), Value::Object(tracks));
        b.insert("artists".into(), Value::Object(artists));
        b.insert("albums".into(), Value::Object(albums));
        let hours = match b.get("hours") {
            Some(Value::Array(h)) if h.len() == 24 => Value::Array(h.iter().map(|x| if finite_ge0(Some(x)) { x.clone() } else { json!(0) }).collect()),
            _ => Value::Array(vec![json!(0); 24]),
        };
        b.insert("hours".into(), hours);
        let mut days = M::new();
        if let Some(Value::Object(d)) = b.get("days") {
            for (k, ms) in d {
                if day_re.is_match(k) && finite_ge0(Some(ms)) {
                    days.insert(k.clone(), ms.clone());
                }
            }
        }
        b.insert("days".into(), Value::Object(days));
        clean.push(b);
    }
    clean.sort_by(|a, c| cmp16(a["month"].as_str().unwrap_or(""), c["month"].as_str().unwrap_or("")));
    let keep_from = clean.len().saturating_sub(36);
    let out = Value::Array(clean.into_iter().skip(keep_from).map(Value::Object).collect());
    let changed = !same(&out, &before);
    state.insert("buckets".into(), out);
    changed
}

fn sanitize_settings(state: &mut M) -> bool {
    let mut sanitized = false;
    let mut kept = M::new();
    for (key, v) in std::mem::take(state) {
        let drop = if DEVICE_SETTINGS_FIELDS.contains(&key.as_str()) {
            true
        } else {
            match key.as_str() {
                "loudnessLevel" => !v.as_str().map_or(false, |s| ["off", "quiet", "normal", "loud"].contains(&s)),
                "matchLanguage" => !match_language_ok(&v),
                "downloadQuality" => !v.as_str().map_or(false, |s| ["standard", "high", "lossless"].contains(&s)),
                "streamingQuality" => !v.as_str().map_or(false, |s| ["low", "medium", "high", "lossless"].contains(&s)),
                "crossfadeSeconds" | "playbackSpeed" => {
                    let max = if key == "playbackSpeed" { 2.0 } else { 30.0 };
                    !v.as_f64().map_or(false, |f| f.is_finite() && f >= 0.0 && f <= max)
                }
                "eqGains" => !eq_gains_ok(&v),
                "eqPresets" => !eq_presets_ok(&v),
                _ => !v.is_boolean(),
            }
        };
        if drop { sanitized = true } else { kept.insert(key, v); }
    }
    *state = kept;
    sanitized
}

/// Validates and normalizes one store's cloud payload in place; Ok(true) when something was dropped or changed.
pub fn validate_payload(name: &str, payload: &mut Value) -> Result<bool, ()> {
    bounded_json(payload).map_err(|_| ())?;
    let ok = payload.as_object().map_or(false, |o| o.get("state").map_or(false, |s| s.is_object()) && o.get("version").map_or(true, timestamp));
    if !ok {
        return Err(());
    }
    let Some(Value::Object(state)) = payload.as_object_mut().and_then(|o| o.get_mut("state")) else { return Err(()) };
    let mut sanitized = false;
    match name {
        "library" => sanitized = sanitize_library(state),
        "recent-searches" => {
            if let Some(v) = state.get("searches").cloned() {
                let next: Vec<Value> = match &v {
                    Value::Array(a) => a.iter().filter(|q| text(q) && q.as_str().map_or(false, |s| !s.is_empty())).cloned().collect(),
                    _ => vec![],
                };
                state.insert("searches".into(), Value::Array(next));
                sanitized = !same(&state["searches"], &v);
            }
        }
        "listening-signals" => {
            if let Some(v) = state.get("skips").cloned() {
                if let Value::Object(m) = &v {
                    let kept: M = m.iter().filter(|(_, e)| e.is_object() && get(e, "count").map_or(false, timestamp) && get(e, "updatedAt").map_or(false, timestamp)).map(|(k, e)| (k.clone(), e.clone())).collect();
                    state.insert("skips".into(), Value::Object(kept));
                } else {
                    state.insert("skips".into(), json!({}));
                }
                if !same(&state["skips"], &v) {
                    sanitized = true;
                }
            }
            if state.get("version").map_or(false, |v| !timestamp(v)) {
                state.insert("version".into(), json!(0));
                sanitized = true;
            }
        }
        "listening-history" => sanitized = sanitize_history(state) || sanitized,
        "artist-meta-cache" => {
            if let Some(v) = state.get("byName").cloned() {
                let mut clean = M::new();
                if let Value::Object(entries) = &v {
                    for (n, meta) in entries.iter().take(400) {
                        let Value::Object(meta) = meta else { continue };
                        if !id_ok(&Value::String(n.clone())) || !meta.get("id").map_or(false, id_ok) {
                            continue;
                        }
                        let Some(resolved) = meta.get("resolvedAt").and_then(|r| r.as_f64()).filter(|f| f.is_finite()) else { continue };
                        let thumb = match meta.get("thumb") {
                            None | Some(Value::Null) => Value::Null,
                            Some(Value::String(t)) => json!(if !t.is_empty() && !artwork_url_ok(t) { "" } else { t.as_str() }),
                            Some(_) => continue,
                        };
                        clean.insert(n.clone(), json!({ "id": meta["id"], "thumb": thumb, "resolvedAt": meta["resolvedAt"], }));
                        let _ = resolved;
                    }
                }
                let out = Value::Object(clean);
                sanitized = !same(&out, &v);
                state.insert("byName".into(), out);
            }
        }
        "settings" => sanitized = sanitize_settings(state),
        _ => return Err(()),
    }
    Ok(sanitized)
}

#[allow(dead_code)]
fn days_in_month(y: u32, m: u32) -> u32 {
    match m {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        _ => if (y % 4 == 0 && y % 100 != 0) || y % 400 == 0 { 29 } else { 28 },
    }
}
/// `Number.isFinite(Date.parse(s))` for the ISO-8601 stamps the server writes.
fn date_parse_ok(s: &str) -> bool {
    static R: OnceLock<Regex> = OnceLock::new();
    let r = R.get_or_init(|| Regex::new(r"^([0-9]{4})-([0-9]{2})-([0-9]{2})(?:[T ]([0-9]{2}):([0-9]{2})(?::([0-9]{2})(?:\.[0-9]+)?)?(?:Z|[+-][0-9]{2}(?::?[0-9]{2})?)?)?$").unwrap());
    let Some(c) = r.captures(s) else { return false };
    let g = |i: usize| c.get(i).map_or(0, |m| m.as_str().parse::<u32>().unwrap_or(0));
    let (mo, d) = (g(2), g(3));
    if !(1..=12).contains(&mo) || d < 1 || d > 31 {
        return false;
    }
    if c.get(4).is_some() {
        let (h, mi, se) = (g(4), g(5), g(6));
        if h > 24 || mi > 59 || se > 59 || (h == 24 && (mi != 0 || se != 0)) {
            return false;
        }
    }
    true
}

/// `validateCloudRows`: unusable rows are skipped. `Err` only when the response isn't an array.
pub fn validate_rows(value: &Value, dated: bool) -> Result<Value, ()> {
    let Value::Array(rows) = value else { return Err(()) };
    let mut seen: HashSet<String> = HashSet::new();
    let mut out = vec![];
    for row in rows {
        let Value::Object(row) = row else { continue };
        let Some(name) = row.get("store_name").and_then(|n| n.as_str()) else { continue };
        if !SYNCED_STORES.contains(&name) || seen.contains(name) {
            continue;
        }
        let updated = row.get("updated_at").and_then(|u| u.as_str());
        if dated && !updated.map_or(false, date_parse_ok) {
            continue;
        }
        let mut payload = row.get("payload").cloned().unwrap_or(Value::Null);
        let Ok(sanitized) = validate_payload(name, &mut payload) else { continue };
        seen.insert(name.to_string());
        let mut o = M::new();
        o.insert("store_name".into(), json!(name));
        o.insert("payload".into(), payload);
        if let Some(u) = updated {
            o.insert("updated_at".into(), json!(u));
        }
        o.insert("sanitized".into(), json!(sanitized));
        out.push(Value::Object(o));
    }
    Ok(Value::Array(out))
}

pub fn op(name: &str, a: &Value) -> Option<Value> {
    let g = |k: &str| a.get(k).unwrap_or(&Value::Null);
    Some(match name {
        "cloudMergeLibrary" => merge_library(g("local"), g("remote"), g("device")),
        "cloudMergeListening" => merge_listening(g("local"), g("remote")),
        "cloudMergeSearches" => merge_recent_searches(g("local"), g("remote")),
        "cloudMergeSettings" => merge_settings(g("local"), g("remote"), g("device")),
        "cloudStripDevice" => strip_device_settings(g("payload")),
        "cloudMergeHistory" => merge_listening_history(g("local"), g("remote")),
        "cloudMergeArtistMeta" => merge_artist_meta(g("local"), g("remote")),
        "cloudMergeSyncMeta" => merge_sync_meta(g("disk"), g("memory")),
        "cloudDelRecord" => record_changes(g("state"), g("next"), g("changes"), a.get("now").and_then(|x| x.as_f64()).unwrap_or(0.0)).to_json(),
        "cloudDelCompact" => compact_del(&read_del(Some(g("meta"))), &obj_of(Some(g("state")))).to_json(),
        "cloudStripLibrary" => strip_library_for_upload(g("data")),
        "cloudDeviceState" => local_device_state(g("name").as_str().unwrap_or(""), g("local")),
        "cloudWithDeviceState" => with_device_state(g("name").as_str().unwrap_or(""), g("payload"), g("device")),
        "cloudWithLocalSongs" => Value::Array(with_local_songs(&arr_or_empty(a.get("remote")), &arr_or_empty(a.get("here")))),
        "cloudDelRead" => read_del(Some(g("value"))).to_json(),
        "cloudValidatePayload" => {
            let mut p = g("payload").clone();
            match validate_payload(g("name").as_str().unwrap_or(""), &mut p) {
                Ok(s) => json!({ "sanitized": s, "payload": p }),
                Err(()) => json!({ "error": "Invalid cloud backup data." }),
            }
        }
        "cloudValidateRows" => validate_rows(g("rows"), a.get("dated").and_then(|d| d.as_bool()).unwrap_or(false)).unwrap_or_else(|_| json!({ "error": "Invalid cloud backup data." })),
        _ => return None,
    })
}

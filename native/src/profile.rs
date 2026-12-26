//! The taste profile (src/lib/recs/profile.ts `computeTasteProfile`): per-artist affinity from listening stats, the
//! library, searches, skips, the listening journal and "Not interested" marks. Deterministic: `now` and the local `hour`
//! come in as arguments and the artist-meta cache is passed as a lookup object, so one input gives one answer.
//! Tracks and stats rows travel as JSON values and are only read where the original read them.

use crate::jsutil::js_trim;
use crate::recs::{artist_key_of, back_to_back, dust_off, fade, heavy_rotation, lately_by_artist, n, num, s, DAY_MS, LATELY_HALF_LIFE};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};

const ASSUMED_PLAY_MS: f64 = 210_000.0;
const NEGATIVE_HALF_LIFE: f64 = 30.0 * DAY_MS;
const RECENT_MS: f64 = 21.0 * DAY_MS;

pub fn maturity_of(total_plays: f64) -> &'static str {
    if total_plays < 1.0 {
        "cold"
    } else if total_plays < 25.0 {
        "light"
    } else if total_plays < 100.0 {
        "warmed"
    } else {
        "strong"
    }
}

fn arr<'a>(v: &'a Value, k: &str) -> &'a [Value] {
    v.get(k).and_then(|x| x.as_array()).map(|x| x.as_slice()).unwrap_or(&[])
}

/// JS `String(number)` for the whole numbers the signature carries.
fn js_num(x: f64) -> String {
    if x.fract() == 0.0 && x.abs() < 1e21 { format!("{}", x as i64) } else { format!("{x}") }
}

struct Agg {
    name: String,
    ms_month: f64,
    plays_month: f64,
    ms_all: f64,
    plays_all: f64,
    last_at: Option<f64>,
}

/// An insertion-ordered `Map<string, Agg>`.
#[derive(Default)]
struct Aggs {
    keys: Vec<String>,
    by: HashMap<String, Agg>,
}
impl Aggs {
    fn has(&self, k: &str) -> bool {
        self.by.contains_key(k)
    }
    fn for_name(&mut self, name: &str) -> &mut Agg {
        let low = artist_key_of(name);
        let key = if low.is_empty() { "unknown artist".to_string() } else { low };
        if !self.by.contains_key(&key) {
            let t = js_trim(name);
            self.keys.push(key.clone());
            self.by.insert(key.clone(), Agg { name: if t.is_empty() { "Unknown artist".into() } else { t.to_string() }, ms_month: 0.0, plays_month: 0.0, ms_all: 0.0, plays_all: 0.0, last_at: None });
        }
        self.by.get_mut(&key).unwrap()
    }
}

fn truthy(x: Option<f64>) -> bool {
    matches!(x, Some(v) if v != 0.0 && !v.is_nan())
}

#[derive(Default, Clone)]
struct Ident {
    artist_id: Option<String>,
    thumb: Option<String>,
}

fn opt_str(v: &Value, k: &str) -> Option<String> {
    v.get(k).and_then(|x| x.as_str()).map(|x| x.to_string())
}
fn nonempty(v: &Value, k: &str) -> Option<String> {
    opt_str(v, k).filter(|x| !x.is_empty())
}

/// Returns `{signature, generatedAt, daySeed, totalPlays, maturity, artists, lately, heavyRotation, dustOff, pairs,
/// playedTrackIds, hours, hourEnergy}`; the pass-through fields (topTracks, recentlyPlayed, liked, searches) stay with the caller.
pub fn compute_taste_profile(input: &Value) -> Value {
    let now = n(input, "now");
    let hour = n(input, "hour") as usize;
    let all = &input["all"];
    let month = &input["month"];
    let history = arr(input, "history");
    let liked = arr(input, "liked");
    let playlists = arr(input, "playlists");
    let searches: Vec<&str> = arr(input, "searches").iter().map(|x| x.as_str().unwrap_or("")).collect();
    let skips = input.get("skips").and_then(|x| x.as_object()).cloned().unwrap_or_default();
    let followed = arr(input, "followed");
    let journal = arr(input, "journal");
    let hidden = input.get("hiddenArtists").and_then(|x| x.as_object()).cloned().unwrap_or_default();
    let meta = input.get("artistMeta").and_then(|x| x.as_object()).cloned().unwrap_or_default();

    let lower = |t: &str| artist_key_of(t);

    let mut aggs = Aggs::default();
    for a in arr(month, "artists") {
        let g = aggs.for_name(s(a, "name"));
        g.ms_month = n(a, "ms");
        g.plays_month = n(a, "plays");
    }
    for a in arr(all, "artists") {
        let g = aggs.for_name(s(a, "name"));
        g.ms_all = n(a, "ms");
        g.plays_all = n(a, "plays");
    }

    // Library fallback for every artist the stats are silent about.
    let stats_known: HashSet<String> = aggs.keys.iter().cloned().collect();
    let mut from_library: Vec<(String, String, f64, f64)> = Vec::new(); // key, name, plays, ms
    let mut library_plays = 0.0;
    let mut library_likes = 0.0;
    let mut credit = |aggs: &mut Aggs, track: &Value, from_history: bool| {
        let low = lower(s(track, "artist"));
        let key = if low.is_empty() { "unknown artist".to_string() } else { low };
        if key == "unknown artist" || stats_known.contains(&key) {
            return;
        }
        if !from_history {
            library_likes += 1.0;
            if !from_library.iter().any(|f| f.0 == key) && !aggs.has(&key) {
                aggs.for_name(s(track, "artist"));
            }
            return;
        }
        library_plays += 1.0;
        let ms = if n(track, "duration") > 0.0 { n(track, "duration") * 1000.0 } else { ASSUMED_PLAY_MS };
        match from_library.iter_mut().find(|f| f.0 == key) {
            Some(f) => {
                f.2 += 1.0;
                f.3 += ms;
            }
            None => from_library.push((key, s(track, "artist").to_string(), 1.0, ms)),
        }
    };
    for t in history {
        credit(&mut aggs, t, true);
    }
    for t in liked {
        credit(&mut aggs, t, false);
    }
    for a in followed {
        if !js_trim(s(a, "name")).is_empty() {
            aggs.for_name(s(a, "name"));
        }
    }
    for (_, name, plays, ms) in &from_library {
        let g = aggs.for_name(name);
        g.plays_all += plays;
        g.ms_all += ms;
    }
    for t in arr(month, "tracks").iter().chain(arr(all, "tracks").iter()) {
        let g = aggs.for_name(s(t, "artist"));
        let tl = t.get("lastAt").and_then(|x| x.as_f64());
        if !truthy(g.last_at) || tl.map_or(false, |v| v > g.last_at.unwrap_or(0.0)) {
            g.last_at = tl;
        }
    }

    // Identity: followed artists, then real tracks, then the artist-meta cache.
    let mut id_by_key: HashMap<String, Ident> = HashMap::new();
    for a in followed {
        let key = lower(s(a, "name"));
        if !key.is_empty() {
            id_by_key.insert(key, Ident { artist_id: opt_str(a, "id"), thumb: opt_str(a, "thumb") });
        }
    }
    for t in history.iter().chain(liked.iter()).chain(playlists.iter().flat_map(|p| arr(p, "tracks").iter())) {
        let key = lower(s(t, "artist"));
        if key.is_empty() || key == "unknown artist" {
            continue;
        }
        let cur = id_by_key.entry(key).or_default();
        if cur.artist_id.as_deref().map_or(true, |x| x.is_empty()) {
            if let Some(id) = nonempty(t, "artistId") {
                cur.artist_id = Some(id);
            }
        }
        if cur.thumb.as_deref().map_or(true, |x| x.is_empty()) {
            if let Some(th) = nonempty(t, "artistImage") {
                cur.thumb = Some(th);
            }
        }
    }
    let names: Vec<String> = aggs.keys.iter().map(|k| aggs.by[k].name.clone()).collect();
    for name in names {
        let key = lower(&name);
        if id_by_key.contains_key(&key) {
            continue;
        }
        if let Some(m) = meta.get(&key).filter(|m| !m.is_null()) {
            id_by_key.insert(key, Ident { artist_id: opt_str(m, "id"), thumb: opt_str(m, "thumb") });
        }
    }

    // Side signals.
    let mut liked_by: HashMap<String, f64> = HashMap::new();
    for t in liked {
        *liked_by.entry(lower(s(t, "artist"))).or_default() += 1.0;
    }
    for a in followed {
        let key = lower(s(a, "name"));
        if !key.is_empty() {
            *liked_by.entry(key).or_default() += 2.0;
        }
    }
    let mut search_by: HashMap<String, f64> = HashMap::new();
    for q in &searches {
        let key = lower(q);
        for k2 in &aggs.keys {
            if k2.contains(key.as_str()) || key.contains(k2.as_str()) {
                *search_by.entry(k2.clone()).or_default() += 1.0;
            }
        }
    }

    let mut max_month = 1.0f64;
    for a in arr(month, "artists") {
        max_month = max_month.max(n(a, "ms"));
    }
    let mut max_all = 1.0f64;
    for a in arr(all, "artists") {
        max_all = max_all.max(n(a, "ms"));
    }
    for g in aggs.by.values() {
        max_month = max_month.max(g.ms_month);
        max_all = max_all.max(g.ms_all);
    }

    let lately = lately_by_artist(journal, now, LATELY_HALF_LIFE);
    let max_lately = lately.entries().fold(0.0f64, |m, (_, v)| m.max(v));

    struct Sig {
        v: Value,
        score: f64,
        lately: f64,
    }
    let mut artists: Vec<Sig> = Vec::new();
    for key in &aggs.keys {
        if key == "unknown artist" {
            continue;
        }
        let agg = &aggs.by[key];
        let liked_n = liked_by.get(key).copied().unwrap_or(0.0);
        let engagement = agg.plays_month + agg.plays_all + liked_n;
        if engagement == 0.0 {
            continue;
        }
        let recency = if truthy(agg.last_at) {
            let age_days = (now - agg.last_at.unwrap()) / DAY_MS;
            ((-age_days / 5.0) * std::f64::consts::LN_2).exp()
        } else {
            0.4
        };
        let vote = lately.get(key).unwrap_or(0.0);
        let month_trend = (agg.ms_month / max_month) * (0.35 + 0.65 * recency);
        let trend = if max_lately > 0.0 { 0.5 * month_trend + 0.5 * (vote.max(0.0) / max_lately) } else { month_trend };
        let longterm = agg.ms_all / max_all;
        let liked_boost = 12.0f64.min(liked_n * 6.0);
        let search_hits = search_by.get(key).copied().unwrap_or(0.0);
        let search_boost = 8.0f64.min(search_hits * 4.0);
        let skip_entry = skips.get(key).filter(|v| !v.is_null());
        let skips_now = skip_entry.map_or(0.0, |e| n(e, "count") * fade(now - n(e, "updatedAt"), NEGATIVE_HALF_LIFE));
        let skip_penalty = 35.0f64.min(skips_now * 9.0) + if vote < 0.0 { 15.0f64.min(-vote * 5.0) } else { 0.0 };
        let hide_n = hidden.get(key).map_or(0.0, |e| n(e, "n") * fade(now - n(e, "at"), NEGATIVE_HALF_LIFE));
        let hide_penalty = 30.0f64.min(hide_n * 12.0);
        let score = 60.0 * trend + 30.0 * longterm + liked_boost + search_boost - skip_penalty - hide_penalty;
        let ident = id_by_key.get(key);
        let v = json!({
            "key": key, "name": agg.name,
            "artistId": ident.and_then(|i| i.artist_id.clone()),
            "thumb": ident.and_then(|i| i.thumb.clone()),
            "msMonth": num(agg.ms_month), "playsMonth": num(agg.plays_month),
            "msAll": num(agg.ms_all), "playsAll": num(agg.plays_all),
            "lastPlayedAt": agg.last_at.map(num),
            "likedTracks": num(liked_n),
            "skips": num(skip_entry.map_or(0.0, |e| n(e, "count"))),
            "searchHits": num(search_hits),
            "lately": num(vote), "score": num(score),
        });
        artists.push(Sig { v, score, lately: vote });
    }
    artists.sort_by(|a, b| (b.score - a.score).partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal));
    let mut lately_artists: Vec<&Sig> = artists.iter().filter(|a| a.lately > 0.0).collect();
    lately_artists.sort_by(|a, b| (b.lately - a.lately).partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal));

    let mut played: Vec<String> = Vec::new();
    let mut played_set: HashSet<String> = HashSet::new();
    let mut add_played = |id: &str| {
        if played_set.insert(id.to_string()) {
            played.push(id.to_string());
        }
    };
    for t in arr(month, "tracks") {
        add_played(s(t, "id"));
    }
    for t in history {
        add_played(s(t, "id"));
    }
    for t in liked {
        add_played(s(t, "id"));
    }
    for e in journal {
        if s(e, "out") != "skip" {
            add_played(s(&e["track"], "id"));
        }
    }

    let mut known: HashMap<&str, &Value> = HashMap::new();
    for t in playlists.iter().flat_map(|p| arr(p, "tracks").iter()).chain(liked.iter()).chain(history.iter()) {
        known.insert(s(t, "id"), t);
    }
    for e in journal {
        known.insert(s(&e["track"], "id"), &e["track"]);
    }
    let song_of = |t: &Value| -> Value {
        match known.get(s(t, "id")) {
            Some(k) => (*k).clone(),
            None => json!({ "id": s(t, "id"), "title": s(t, "title"), "artist": s(t, "artist"), "thumb": s(t, "thumb"), "duration": 0 }),
        }
    };

    let mut heavy = heavy_rotation(journal, now, 21.0 * DAY_MS, 5.0 * DAY_MS, 2.0, 20);
    if heavy.len() < 4 {
        let in_journal: HashSet<String> = heavy.iter().map(|r| s(&r["track"], "id").to_string()).collect();
        let mut extra: Vec<&Value> = arr(month, "tracks").iter().filter(|t| n(t, "plays") >= 3.0 && !in_journal.contains(s(t, "id"))).collect();
        extra.sort_by(|a, b| (n(b, "plays") - n(a, "plays")).partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal));
        heavy.extend(extra.into_iter().map(|t| json!({ "track": song_of(t), "listens": num(n(t, "plays")), "score": 0 })));
        heavy.truncate(20);
    }

    let mut recent_played: HashSet<String> = HashSet::new();
    let mut recent_skipped: HashSet<String> = HashSet::new();
    for e in journal {
        if now - n(e, "at") > RECENT_MS {
            continue;
        }
        let id = s(&e["track"], "id").to_string();
        if s(e, "out") == "skip" {
            recent_skipped.insert(id);
        } else {
            recent_played.insert(id);
        }
    }
    let dust: Vec<Value> = dust_off(arr(all, "tracks"), &recent_played, &recent_skipped, now, 21.0 * DAY_MS, 3.0, 20)
        .iter()
        .map(|t| json!({ "track": song_of(t), "plays": num(n(t, "plays")), "lastAt": num(n(t, "lastAt")) }))
        .collect();

    let hours_v = arr(month, "hours");
    let hours: Vec<f64> = if hours_v.len() == 24 { hours_v.iter().map(|x| x.as_f64().unwrap_or(0.0)).collect() } else { vec![0.0; 24] };
    let peak = hours.iter().fold(1.0f64, |m, v| m.max(*v));
    let hour_energy = hours[hour.min(23)] / peak;

    let total_plays = n(all, "plays") + library_plays + library_likes;
    let first_id = |v: &[Value]| v.first().map(|t| s(t, "id").to_string()).unwrap_or_default();
    let top_key = artists.first().map(|a| s(&a.v, "key").to_string()).unwrap_or_default();
    let top_skip = skips.get(&top_key).filter(|v| !v.is_null()).map_or(0.0, |e| n(e, "count"));
    let day = (now / DAY_MS).floor();
    let signature = [
        js_num(total_plays),
        js_num(n(month, "plays")),
        first_id(arr(all, "tracks")),
        js_num(history.len() as f64),
        first_id(history),
        js_num(liked.len() as f64),
        first_id(liked),
        js_num(playlists.len() as f64),
        searches.first().map(|x| x.to_string()).unwrap_or_default(),
        js_num(skips.len() as f64),
        js_num(top_skip),
        js_num(journal.len() as f64),
        js_num(journal.last().map_or(0.0, |e| n(e, "at"))),
        js_num(hidden.len() as f64),
        js_num(day),
    ]
    .join("|");

    let mut out = Map::new();
    out.insert("signature".into(), json!(signature));
    out.insert("generatedAt".into(), num(now));
    out.insert("daySeed".into(), num(day * 2654435761.0));
    out.insert("totalPlays".into(), num(total_plays));
    out.insert("maturity".into(), json!(maturity_of(total_plays)));
    out.insert("artists".into(), Value::Array(artists.iter().map(|a| a.v.clone()).collect()));
    out.insert("lately".into(), Value::Array(lately_artists.iter().map(|a| a.v.clone()).collect()));
    out.insert("heavyRotation".into(), Value::Array(heavy));
    out.insert("dustOff".into(), Value::Array(dust));
    out.insert("pairs".into(), back_to_back(journal, 30.0 * 60_000.0).to_value());
    out.insert("playedTrackIds".into(), json!(played));
    out.insert("hours".into(), Value::Array(hours.iter().map(|h| num(*h)).collect()));
    out.insert("hourEnergy".into(), num(hour_energy));
    Value::Object(out)
}

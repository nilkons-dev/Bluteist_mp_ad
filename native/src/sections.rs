//! Home's section builder (src/lib/recs/sections.ts `buildHomeSections`): turns the taste profile and the artists' bundles
//! into the ordered Home feed. Pure and deterministic: the clock (`now`, with `tzOffsetMin` for the local hour/year/month)
//! and the day seed come in as arguments. Pages, tracks and shelves travel as JSON and are copied through untouched.

use crate::jsutil::js_trim;
use crate::recs::{artist_key_of, artists_in_line, find_sides, n, num, rank_by_taste, s, OMap};
use crate::seeded::{hash32, seeded_shuffle};
use regex::Regex;
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet, VecDeque};
use std::sync::OnceLock;

const CRATE_MIN: usize = 6;
const MIX_LENGTH: usize = 30;
const SIDE_LETTERS: [&str; 4] = ["A", "B", "C", "D"];
const MAX_SECTIONS: usize = 22;
const SONGS: usize = 28;

fn arr<'a>(v: &'a Value, k: &str) -> &'a [Value] {
    v.get(k).and_then(|x| x.as_array()).map(|x| x.as_slice()).unwrap_or(&[])
}
fn truthy_id(v: &Value, k: &str) -> bool {
    v.get(k).and_then(|x| x.as_str()).map_or(false, |x| !x.is_empty())
}
fn opt_s(v: &Value, k: &str) -> Value {
    v.get(k).cloned().filter(|x| !x.is_null()).unwrap_or(Value::Null)
}
/// JS `Math.min` / `Math.max` (NaN spreads).
fn jmin(a: f64, b: f64) -> f64 {
    if a.is_nan() || b.is_nan() { f64::NAN } else { a.min(b) }
}
fn jmax(a: f64, b: f64) -> f64 {
    if a.is_nan() || b.is_nan() { f64::NAN } else { a.max(b) }
}
fn jround(x: f64) -> f64 {
    (x + 0.5).floor()
}
pub(crate) fn to_int32(x: f64) -> i32 {
    if !x.is_finite() {
        return 0;
    }
    (x.trunc().rem_euclid(4294967296.0) as u64 as u32) as i32
}
fn ord(d: f64) -> std::cmp::Ordering {
    d.partial_cmp(&0.0).unwrap_or(std::cmp::Ordering::Equal)
}
fn lt16(a: &str, b: &str) -> std::cmp::Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}
fn js_number(v: Option<&Value>) -> f64 {
    match v {
        Some(Value::Number(x)) => x.as_f64().unwrap_or(f64::NAN),
        Some(Value::String(t)) => {
            let t = js_trim(t);
            if t.is_empty() { 0.0 } else { t.parse::<f64>().unwrap_or(f64::NAN) }
        }
        Some(Value::Null) => 0.0,
        Some(Value::Bool(b)) => if *b { 1.0 } else { 0.0 },
        _ => f64::NAN,
    }
}

/* ------------------------------------------------------------ local time */

fn local_ms(now: f64, tz_min: f64) -> f64 {
    now + tz_min * 60_000.0
}
fn civil(now: f64, tz_min: f64) -> (i64, u32, u32) {
    // (year, month 1..12, hour) of the local time
    let ms = local_ms(now, tz_min);
    let days = (ms / 86_400_000.0).floor() as i64;
    let hour = (((ms - (days as f64) * 86_400_000.0) / 3_600_000.0).floor()) as u32;
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (if m <= 2 { y + 1 } else { y }, m as u32, hour)
}
fn month_year(at: f64, tz_min: f64) -> String {
    const M: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let (y, m, _) = civil(at, tz_min);
    format!("{} {}", M[(m - 1) as usize], y)
}
fn hour_aware_today_title(now: f64, tz: f64) -> &'static str {
    let h = civil(now, tz).2;
    if h < 5 { "Late night picks" } else if h < 12 { "Picks for your morning" } else if h < 17 { "Recommended for today" } else if h < 22 { "Recommended for tonight" } else { "Late night picks" }
}

/* --------------------------------------------------------------- context */

struct Ctx<'a> {
    profile: &'a Value,
    day_seed: f64,
    played: HashSet<&'a str>,
    bundles: Vec<(&'a str, &'a Value)>,
    by_id: HashMap<&'a str, &'a Value>,
    used_tracks: HashSet<String>,
    used_albums: HashSet<String>,
    hidden: HashSet<&'a str>,
    queries: &'a [Value],
    now: f64,
    tz: f64,
}

impl<'a> Ctx<'a> {
    fn bundle_for(&self, a: &Value) -> Option<&'a Value> {
        if truthy_id(a, "artistId") { self.by_id.get(s(a, "artistId")).copied() } else { None }
    }
    fn is_played(&self, t: &Value) -> bool {
        self.played.contains(s(t, "id"))
    }
}

fn take_tracks(ctx: &mut Ctx, pool: &[Value], count: usize, max_per_artist: f64, unplayed_only: bool, exclude: Option<&HashSet<String>>) -> Vec<Value> {
    let mut per: HashMap<String, f64> = HashMap::new();
    let mut out: Vec<Value> = Vec::new();
    for t in pool {
        if out.len() >= count {
            break;
        }
        let id = s(t, "id");
        if ctx.used_tracks.contains(id) || ctx.hidden.contains(id) {
            continue;
        }
        if unplayed_only && ctx.played.contains(id) {
            continue;
        }
        if exclude.map_or(false, |e| e.contains(id)) {
            continue;
        }
        let key = artist_key_of(s(t, "artist"));
        let c = per.get(&key).copied().unwrap_or(0.0);
        if c >= max_per_artist {
            continue;
        }
        per.insert(key, c + 1.0);
        ctx.used_tracks.insert(id.to_string());
        out.push(t.clone());
    }
    out
}

fn interleave(lists: &[Vec<Value>], weights: Option<&[f64]>) -> Vec<Value> {
    let mut out = Vec::new();
    let mut at = vec![0usize; lists.len()];
    let mut more = true;
    while more {
        more = false;
        for i in 0..lists.len() {
            let w = weights.and_then(|w| w.get(i)).copied().unwrap_or(1.0);
            let mut k = 0.0;
            while k < w && at[i] < lists[i].len() {
                out.push(lists[i][at[i]].clone());
                at[i] += 1;
                more = true;
                k += 1.0;
            }
        }
    }
    out
}

fn unplayed_first(ctx: &Ctx, songs: &[Value]) -> Vec<Value> {
    let mut v: Vec<Value> = songs.iter().filter(|t| !ctx.is_played(t)).cloned().collect();
    v.extend(songs.iter().filter(|t| ctx.is_played(t)).cloned());
    v
}

fn weight_of(score: f64, top: f64) -> f64 {
    jmax(1.0, jmin(3.0, jround((3.0 * jmax(0.0, score)) / jmax(1e-9, top))))
}

fn daily_rotation(items: &[Value], seed_key: &str, day_seed: f64) -> Vec<Value> {
    let seed = (hash32(seed_key) as i32) ^ to_int32(day_seed);
    seeded_shuffle(items, seed as u32)
}

fn songs_of_bundle(b: Option<&Value>) -> Vec<Value> {
    b.map(|b| arr(b, "topSongs").to_vec()).unwrap_or_default()
}

fn related_song_pool(ctx: &Ctx, bundle: &Value) -> Vec<Value> {
    let mut pool = Vec::new();
    for rel in arr(bundle, "related") {
        if let Some(rb) = ctx.by_id.get(s(rel, "id")) {
            pool.extend(arr(rb, "topSongs").iter().cloned());
        }
    }
    pool
}

fn caption_with(names: &[String]) -> String {
    match names.len() {
        0 => String::new(),
        1 => format!("With {}", names[0]),
        2 => format!("With {} and {}", names[0], names[1]),
        _ => format!("With {}, {} and {}", names[0], names[1], names[2]),
    }
}
fn names_line(names: &[String]) -> String {
    if names.len() <= 1 {
        return names.first().cloned().unwrap_or_default();
    }
    format!("{} & {}", names[..names.len() - 1].join(", "), names[names.len() - 1])
}
fn rel_names(b: Option<&Value>) -> Vec<String> {
    b.map(|b| arr(b, "related").iter().take(3).map(|r| s(r, "name").to_string()).collect()).unwrap_or_default()
}

fn re_year() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(r"^[0-9]{4}$").unwrap())
}
fn re_kind() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(r"(?i-u)^(album|single|ep)$").unwrap())
}

fn as_release(album: &Value, artist_name: &str) -> Value {
    let parts: Vec<&str> = s(album, "artist").split('•').map(js_trim).filter(|p| !p.is_empty()).collect();
    let mut out: Map<String, Value> = album.as_object().cloned().unwrap_or_default();
    let year_have = album.get("year").filter(|v| !v.is_null()).cloned();
    let year: Option<Value> = year_have.or_else(|| parts.iter().find(|p| re_year().is_match(p)).map(|p| json!(p)));
    let kind_have = album.get("releaseType").filter(|v| !v.is_null()).cloned();
    let kind: Option<Value> = kind_have.or_else(|| parts.iter().find(|p| re_kind().is_match(p)).map(|p| json!(p)));
    let credit = parts.iter().filter(|p| !re_year().is_match(p) && !re_kind().is_match(p)).cloned().collect::<Vec<_>>().join(", ");
    out.insert("artist".into(), json!(if credit.is_empty() { artist_name.to_string() } else { credit }));
    let truthy = |v: &Value| match v {
        Value::Null => false,
        Value::Bool(b) => *b,
        Value::Number(x) => x.as_f64().map_or(false, |f| f != 0.0),
        Value::String(t) => !t.is_empty(),
        _ => true,
    };
    if let Some(y) = year.filter(truthy) {
        out.insert("year".into(), y);
    }
    if let Some(k) = kind.filter(truthy) {
        out.insert("releaseType".into(), k);
    }
    Value::Object(out)
}

fn crate_playlists(market: &[Value], extra: &[Value]) -> Vec<Value> {
    let mut seen: HashSet<String> = HashSet::new();
    let mut all: Vec<Value> = Vec::new();
    for sh in market {
        for i in arr(sh, "items") {
            if let Some(p) = i.get("playlist").filter(|p| !p.is_null()) {
                if seen.insert(s(p, "id").to_string()) {
                    all.push(p.clone());
                }
            }
        }
    }
    let own = |p: &Value| s(p, "id").contains("RDCLAK5uy_");
    let more: Vec<Value> = extra.iter().filter(|p| seen.insert(s(p, "id").to_string())).cloned().collect();
    let mut out: Vec<Value> = all.iter().filter(|p| own(p)).cloned().collect();
    out.extend(all.iter().filter(|p| !own(p)).cloned());
    out.extend(more);
    out
}

fn taste_affinity(artists: &[Value]) -> OMap {
    let top = artists.iter().fold(1e-9f64, |m, a| jmax(m, n(a, "score")));
    let mut out = OMap::default();
    for a in artists {
        if n(a, "score") <= 0.0 {
            continue;
        }
        for key in artists_in_line(s(a, "name")) {
            let cur = out.get(&key).unwrap_or(0.0);
            out.set(&key, jmax(cur, n(a, "score") / top));
        }
    }
    out
}

fn track_items(tracks: &[Value]) -> Vec<Value> {
    tracks.iter().map(|t| json!({ "style": "track", "track": t })).collect()
}

fn section(id: &str, title: &str, layout: &str, items: Vec<Value>) -> Map<String, Value> {
    let mut m = Map::new();
    m.insert("id".into(), json!(id));
    m.insert("title".into(), json!(title));
    m.insert("layout".into(), json!(layout));
    m.insert("priority".into(), json!(0));
    m.insert("items".into(), Value::Array(items));
    m
}
fn with(mut m: Map<String, Value>, k: &str, v: Value) -> Map<String, Value> {
    m.insert(k.into(), v);
    m
}

fn side_mix(ctx: &Ctx, members: &[Value], letter: &str) -> Option<Value> {
    let keys: HashSet<&str> = members.iter().map(|m| s(m, "key")).collect();
    let member_ids: HashSet<&str> = members.iter().filter(|m| truthy_id(m, "artistId")).map(|m| s(m, "artistId")).collect();
    let mut sorted: Vec<&str> = keys.iter().copied().collect();
    sorted.sort_by(|a, b| lt16(a, b));
    let seed = format!("side-{}", sorted.join("+"));
    let of_side = |t: &Value| artists_in_line(s(t, "artist")).iter().any(|k| keys.contains(k.as_str())) || keys.contains(artist_key_of(s(t, "artist")).as_str());
    let p = ctx.profile;
    let mut pool: Vec<Value> = arr(p, "heavyRotation").iter().map(|r| r["track"].clone()).collect();
    pool.extend(arr(p, "recentlyPlayed").iter().cloned());
    pool.extend(arr(p, "liked").iter().cloned());
    let pool: Vec<Value> = pool.into_iter().filter(|t| of_side(t)).collect();
    let yours = daily_rotation(&pool, &format!("{seed}-yours"), ctx.day_seed);
    let theirs_src: Vec<Value> = members.iter().flat_map(|m| songs_of_bundle(ctx.bundle_for(m))).collect();
    let theirs = daily_rotation(&theirs_src, &format!("{seed}-theirs"), ctx.day_seed);
    let neighbours: Vec<Value> = members
        .iter()
        .flat_map(|m| ctx.bundle_for(m).map(|b| arr(b, "related").to_vec()).unwrap_or_default())
        .filter(|r| !member_ids.contains(s(r, "id")))
        .flat_map(|r| ctx.by_id.get(s(&r, "id")).map(|b| arr(b, "topSongs").to_vec()).unwrap_or_default())
        .filter(|t| !ctx.is_played(t))
        .collect();
    let fresh = daily_rotation(&neighbours, &format!("{seed}-new"), ctx.day_seed);

    let mut familiar: VecDeque<Value> = yours.into_iter().chain(theirs).collect();
    let mut fresh: VecDeque<Value> = fresh.into();
    let mut seen: HashSet<String> = HashSet::new();
    let mut per: HashMap<String, f64> = HashMap::new();
    let mut take = |pool: &mut VecDeque<Value>| -> Option<Value> {
        while let Some(t) = pool.pop_front() {
            let who = artist_key_of(s(&t, "artist"));
            if seen.contains(s(&t, "id")) || ctx.hidden.contains(s(&t, "id")) || per.get(&who).copied().unwrap_or(0.0) >= 4.0 {
                continue;
            }
            seen.insert(s(&t, "id").to_string());
            *per.entry(who).or_default() += 1.0;
            return Some(t);
        }
        None
    };
    let mut mix: Vec<Value> = Vec::new();
    let mut new_ones = 0;
    while mix.len() < MIX_LENGTH {
        let want_new = mix.len() % 4 == 3;
        let mut t = if want_new { take(&mut fresh) } else { take(&mut familiar) };
        if t.is_some() && want_new {
            new_ones += 1;
        }
        if t.is_none() {
            t = if want_new { take(&mut familiar) } else { take(&mut fresh) };
            if t.is_some() && !want_new {
                new_ones += 1;
            }
        }
        match t {
            Some(t) => mix.push(t),
            None => break,
        }
    }
    if mix.len() < 10 {
        return None;
    }
    let mut thumbs: Vec<Value> = Vec::new();
    let mut seen_t: HashSet<String> = HashSet::new();
    for t in &mix {
        let th = s(t, "thumb");
        if !th.is_empty() && seen_t.insert(th.to_string()) {
            thumbs.push(json!(th));
        }
    }
    thumbs.truncate(4);
    let names: Vec<String> = members.iter().take(3).map(|m| s(m, "name").to_string()).collect();
    Some(json!({
        "style": "side", "id": format!("{seed}-{letter}"), "letter": letter, "caption": names_line(&names),
        "thumbs": thumbs, "count": mix.len(), "fresh": new_ones,
        "source": { "type": "tracks", "tracks": mix, "label": format!("Side {letter}") },
    }))
}

/* ------------------------------------------------------------ descriptors */

#[derive(Clone)]
enum Kind {
    Crate,
    YourMixes,
    SongsLove,
    SongsForYou,
    SongsDiscover,
    SongsLately,
    HeavyRotation,
    FavoriteArtists,
    MoreLike(usize),
    RecommendedToday,
    NewFromYourArtists,
    DustOff,
    Stations,
    AlbumsForYou,
    Market(usize),
}

struct Desc {
    id: String,
    kind: &'static str,
    priority: f64,
    min_items: usize,
    build: Kind,
}

fn lane_of(kind: &str, id: &str) -> i32 {
    match kind {
        "playlists-for-you" | "songs-love" => 0,
        "songs-for-you" | "songs-discover" | "songs-lately" | "heavy-rotation" | "recommended-today" => 1,
        "your-mixes" | "dust-off" => 2,
        "more-like" | "new-from-your-artists" | "stations" | "albums-for-you" => 3,
        "favorite-artists" => 5,
        _ => if id.starts_with("yt-artists-") { 5 } else { 2 },
    }
}

fn learned_boost(taps: f64) -> f64 {
    10.0 * (1.0 - (-taps / 2.0).exp())
}

fn with_ids(artists: &[Value]) -> Vec<Value> {
    artists.iter().filter(|a| truthy_id(a, "artistId")).cloned().collect()
}

struct Plan {
    top: Vec<Value>,
    ranked: Vec<Value>,
    ranked_top: f64,
    anchors: Vec<Value>,
    crate_list: Vec<Value>,
    market_songs: Vec<Vec<Value>>,
    searched: Vec<Value>,
    lately_top: Vec<Value>,
    rotation: HashSet<String>,
    yt: Option<Vec<Value>>,
    crated: bool,
}

fn describe_feed(profile: &Value, yt: Option<&[Value]>, market: &[Value], artist_playlists: &[Value]) -> (Vec<Desc>, Plan) {
    let mut list: Vec<Desc> = Vec::new();
    let artists = arr(profile, "artists");
    let top: Vec<Value> = with_ids(artists).into_iter().take(6).collect();
    let max_score = top.first().map_or(1.0, |a| n(a, "score"));
    let lately = with_ids(arr(profile, "lately"));
    let mut anchors: Vec<Value> = lately.clone();
    anchors.extend(top.iter().filter(|a| !lately.iter().any(|l| s(l, "key") == s(a, "key"))).cloned());

    let crate_list = rank_by_taste(&crate_playlists(market, artist_playlists), &taste_affinity(artists));
    let crated = crate_list.len() >= CRATE_MIN;
    let maturity = s(profile, "maturity");
    if crated {
        list.push(Desc { id: "playlists-for-you".into(), kind: "playlists-for-you", priority: 94.0, min_items: 0, build: Kind::Crate });
    }
    if top.len() >= 2 {
        list.push(Desc { id: "your-mixes".into(), kind: "your-mixes", priority: 88.0, min_items: 2, build: Kind::YourMixes });
    }
    let ranked: Vec<Value> = with_ids(artists).into_iter().take(10).collect();
    let ranked_top = ranked.first().map_or(1.0, |a| n(a, "score"));
    let rotation: HashSet<String> = arr(profile, "heavyRotation").iter().map(|r| s(&r["track"], "id").to_string()).collect();
    let market_songs: Vec<Vec<Value>> = market
        .iter()
        .map(|sh| arr(sh, "items").iter().filter(|it| s(it, "kind") == "track" && it.get("track").map_or(false, |t| !t.is_null())).map(|it| it["track"].clone()).collect::<Vec<_>>())
        .filter(|t| t.len() >= 6)
        .collect();
    let searched: Vec<Value> = ranked.iter().filter(|a| n(a, "searchHits") > 0.0).cloned().collect();
    let lately_top: Vec<Value> = with_ids(arr(profile, "lately")).into_iter().take(6).collect();
    list.push(Desc { id: "songs-love".into(), kind: "songs-love", priority: 93.0, min_items: 8, build: Kind::SongsLove });
    if !ranked.is_empty() {
        list.push(Desc { id: "songs-for-you".into(), kind: "songs-for-you", priority: 87.0, min_items: 6, build: Kind::SongsForYou });
        list.push(Desc { id: "songs-discover".into(), kind: "songs-discover", priority: 86.0, min_items: 6, build: Kind::SongsDiscover });
        list.push(Desc { id: "songs-lately".into(), kind: "songs-lately", priority: 84.0, min_items: 6, build: Kind::SongsLately });
    }
    if arr(profile, "heavyRotation").len() >= 4 {
        list.push(Desc { id: "heavy-rotation".into(), kind: "heavy-rotation", priority: 84.0, min_items: 4, build: Kind::HeavyRotation });
    }
    if top.len() >= 3 {
        list.push(Desc { id: "favorite-artists".into(), kind: "favorite-artists", priority: 36.0 + if maturity == "strong" { 6.0 } else { 0.0 }, min_items: 3, build: Kind::FavoriteArtists });
    }
    for (i, a) in anchors.iter().take(2).enumerate() {
        let p = 28.0 + 24.0 * jmin(1.0, jmax(0.0, n(a, "score")) / max_score) - (i as f64) * 4.0;
        list.push(Desc { id: format!("more-like-{}", s(a, "key")), kind: "more-like", priority: p, min_items: 3, build: Kind::MoreLike(i) });
    }
    if !anchors.is_empty() {
        list.push(Desc { id: "recommended-today".into(), kind: "recommended-today", priority: 62.0 + jround(8.0 * n(profile, "hourEnergy")), min_items: 3, build: Kind::RecommendedToday });
        list.push(Desc { id: "new-from-your-artists".into(), kind: "new-from-your-artists", priority: 38.0, min_items: 3, build: Kind::NewFromYourArtists });
    }
    if arr(profile, "dustOff").len() >= 4 {
        list.push(Desc { id: "dust-off".into(), kind: "dust-off", priority: 58.0, min_items: 4, build: Kind::DustOff });
    }
    if top.len() >= 2 && maturity != "light" {
        list.push(Desc { id: "stations".into(), kind: "stations", priority: 22.0, min_items: 2, build: Kind::Stations });
    }
    if top.len() >= 2 {
        list.push(Desc { id: "albums-for-you".into(), kind: "albums-for-you", priority: 18.0, min_items: 3, build: Kind::AlbumsForYou });
    }
    let mut yt_rows: Option<Vec<Value>> = None;
    if let Some(shelves) = yt {
        let slots = if maturity == "cold" || maturity == "light" { 6 } else { 5 };
        let rows: Vec<Value> = if crated { shelves.iter().filter(|sh| !arr(sh, "items").iter().all(|i| s(i, "kind") == "playlist")).cloned().collect() } else { shelves.to_vec() };
        let rows: Vec<Value> = rows.into_iter().take(slots).collect();
        for (i, shelf) in rows.iter().enumerate() {
            let items = arr(shelf, "items");
            let artist_shelf = !items.is_empty() && items.iter().all(|it| s(it, "kind") == "artist");
            let id = format!("yt-{}{}-{}", if artist_shelf { "artists-" } else { "" }, i, s(shelf, "title"));
            let p = if maturity == "cold" { 60.0 - i as f64 } else { 24.0 - i as f64 };
            list.push(Desc { id, kind: "market", priority: p, min_items: 0, build: Kind::Market(i) });
        }
        yt_rows = Some(rows);
    }
    (list, Plan { top, ranked, ranked_top, anchors, crate_list, market_songs, searched, lately_top, rotation, yt: yt_rows, crated })
}

fn track_section(id: &str, title: &str, subtitle: &str, layout: &str, items: Vec<Value>) -> Map<String, Value> {
    with(section(id, title, layout, items), "subtitle", json!(subtitle))
}

fn build_one(d: &Desc, ctx: &mut Ctx, plan: &Plan) -> Option<Map<String, Value>> {
    let profile = ctx.profile;
    let day = ctx.day_seed;
    match &d.build {
        Kind::Crate => Some(with(section("playlists-for-you", "Playlists for you", "crate", vec![]), "playlists", Value::Array(plan.crate_list.clone()))),
        Kind::YourMixes => {
            let first8: Vec<Value> = arr(profile, "artists").iter().take(8).cloned().collect();
            let related: HashMap<String, Vec<String>> = ctx.bundles.iter().map(|(id, b)| (id.to_string(), arr(b, "related").iter().map(|r| s(r, "id").to_string()).collect())).collect();
            let pairs = OMap::from_value(&profile["pairs"]);
            let sides = find_sides(&first8, &related, &pairs, 4);
            let mut items: Vec<Value> = Vec::new();
            for members in &sides {
                if let Some(it) = side_mix(ctx, members, SIDE_LETTERS.get(items.len()).copied().unwrap_or("")) {
                    items.push(it);
                }
            }
            let in_side: HashSet<&str> = sides.iter().flatten().map(|a| s(a, "key")).collect();
            for a in &plan.top {
                if items.len() >= 4 {
                    break;
                }
                if in_side.contains(s(a, "key")) {
                    continue;
                }
                let b = ctx.bundle_for(a);
                let names = rel_names(b);
                let thumb = match b.and_then(|b| b.get("thumb")).filter(|t| !t.is_null()) {
                    Some(t) => t.clone(),
                    None => opt_s(a, "thumb"),
                };
                items.push(json!({
                    "style": "mix", "id": format!("{}-mix", s(a, "artistId")), "name": format!("{} Mix", s(a, "name")), "thumb": thumb,
                    "caption": if names.is_empty() { s(a, "name").to_string() } else { caption_with(&names) },
                    "source": { "type": "artist-mix", "artistId": s(a, "artistId"), "name": format!("{} Mix", s(a, "name")) },
                }));
            }
            let sided = items.iter().any(|i| s(i, "style") == "side");
            if items.len() >= 2 {
                let mut m = section("your-mixes", "Your mixes", "mixes", items);
                if sided {
                    m.insert("subtitle".into(), json!("One for each side of your taste, with a few new songs in each"));
                }
                Some(m)
            } else {
                None
            }
        }
        Kind::SongsLove => {
            const ROW_COUNT: usize = 4;
            const ROW_SONGS: usize = 36;
            const ROW_MIN: usize = 8;
            let songs_of = |ctx: &Ctx, a: &Value| unplayed_first(ctx, &songs_of_bundle(ctx.bundle_for(a)));
            let near_of = |ctx: &Ctx, a: &Value, salt: &str| -> Vec<Value> {
                match ctx.bundle_for(a) {
                    Some(b) => {
                        let pool: Vec<Value> = related_song_pool(ctx, b).into_iter().filter(|t| !ctx.is_played(t)).collect();
                        daily_rotation(&pool, &format!("love-{salt}-{}", s(a, "key")), day)
                    }
                    None => vec![],
                }
            };
            let from_queries: Vec<Vec<Value>> = ctx.queries.iter().map(|e| unplayed_first(ctx, arr(e, "songs"))).collect();
            let from_searched: Vec<Vec<Value>> = plan.searched.iter().map(|a| songs_of(ctx, a)).collect();
            let own: Vec<Vec<Value>> = plan.lately_top.iter().map(|a| daily_rotation(&songs_of(ctx, a), &format!("love-lately-{}", s(a, "key")), day)).collect();
            let near: Vec<Vec<Value>> = plan.lately_top.iter().map(|a| near_of(ctx, a, "lately")).collect();
            let mut pools: Vec<Vec<Value>> = Vec::new();
            let l1: Vec<Vec<Value>> = from_queries.iter().cloned().chain(from_searched.iter().cloned()).collect();
            let w1: Vec<f64> = from_queries.iter().enumerate().map(|(i, _)| if i == 0 { 3.0 } else { 2.0 }).chain(from_searched.iter().map(|_| 1.0)).collect();
            pools.push(interleave(&l1, Some(&w1)));
            let l2: Vec<Vec<Value>> = plan.ranked.iter().map(|a| daily_rotation(&songs_of(ctx, a), &format!("love-top-{}", s(a, "key")), day)).collect();
            let w2: Vec<f64> = plan.ranked.iter().map(|a| weight_of(n(a, "score"), plan.ranked_top)).collect();
            pools.push(interleave(&l2, Some(&w2)));
            let l3: Vec<Vec<Value>> = own.iter().cloned().chain(near.iter().cloned()).collect();
            let w3: Vec<f64> = own.iter().map(|_| 2.0).chain(near.iter().map(|_| 1.0)).collect();
            pools.push(interleave(&l3, Some(&w3)));
            let l4: Vec<Vec<Value>> = plan.ranked.iter().take(6).map(|a| near_of(ctx, a, "new")).collect();
            pools.push(interleave(&l4, None));
            for (i, songs) in plan.market_songs.iter().enumerate() {
                pools.push(daily_rotation(songs, &format!("love-market-{i}"), day));
            }
            let mut rl: Vec<Vec<Value>> = ctx.queries.iter().map(|e| arr(e, "songs").to_vec()).collect();
            for (_, b) in &ctx.bundles {
                rl.push(daily_rotation(arr(b, "topSongs"), &format!("love-reserve-{}", b.get("artistId").and_then(|x| x.as_str()).unwrap_or("")), day));
            }
            for (i, songs) in plan.market_songs.iter().enumerate() {
                rl.push(daily_rotation(songs, &format!("love-reserve-m{i}"), day));
            }
            let reserve = interleave(&rl, None);

            let mut rows: Vec<Vec<Value>> = Vec::new();
            for pool in &pools {
                if rows.len() >= ROW_COUNT {
                    break;
                }
                let row = take_tracks(ctx, pool, ROW_SONGS, 3.0, false, None);
                if !row.is_empty() {
                    rows.push(row);
                }
            }
            for row in rows.iter_mut() {
                if row.len() < ROW_SONGS {
                    let more = take_tracks(ctx, &reserve, ROW_SONGS - row.len(), 3.0, false, None);
                    row.extend(more);
                }
            }
            let mut kept: Vec<Vec<Value>> = rows.into_iter().filter(|r| r.len() >= ROW_MIN).collect();
            while kept.len() < ROW_COUNT {
                let extra = take_tracks(ctx, &reserve, ROW_SONGS, 3.0, false, None);
                if extra.len() < ROW_MIN {
                    break;
                }
                kept.push(extra);
            }
            if kept.is_empty() {
                return None;
            }
            let flat: Vec<Value> = kept.iter().flatten().cloned().collect();
            let sub = if !ctx.queries.is_empty() || !plan.ranked.is_empty() { "In the vein of what you play and look for" } else { "Popular right now, to start you off" };
            let m = track_section("songs-love", "Songs you'll love", sub, "songrows", track_items(&flat));
            Some(with(m, "rows", Value::Array(kept.into_iter().map(Value::Array).collect())))
        }
        Kind::SongsForYou => {
            let lists: Vec<Vec<Value>> = plan
                .ranked
                .iter()
                .map(|a| {
                    let src: Vec<Value> = ctx.bundle_for(a).map(|b| arr(b, "topSongs").iter().take(24).cloned().collect()).unwrap_or_default();
                    daily_rotation(&unplayed_first(ctx, &src), &format!("for-you-{}", s(a, "key")), day).into_iter().take(16).collect()
                })
                .collect();
            let asked: Vec<Vec<Value>> = ctx.queries.iter().take(3).map(|e| unplayed_first(ctx, arr(e, "songs")).into_iter().take(12).collect()).collect();
            let all: Vec<Vec<Value>> = lists.iter().cloned().chain(asked.iter().cloned()).collect();
            let w: Vec<f64> = plan.ranked.iter().map(|a| weight_of(n(a, "score"), plan.ranked_top)).chain(asked.iter().map(|_| 1.0)).collect();
            let pool = interleave(&all, Some(&w));
            let picked = take_tracks(ctx, &pool, SONGS, 4.0, false, Some(&plan.rotation));
            Some(track_section("songs-for-you", "Songs for you", "From the artists you play most", "row", track_items(&picked)))
        }
        Kind::SongsDiscover => {
            let mut lists: Vec<Vec<Value>> = Vec::new();
            let bs: Vec<&Value> = plan.ranked.iter().take(8).filter_map(|a| ctx.bundle_for(a)).collect();
            for (i, b) in bs.iter().enumerate() {
                let pool: Vec<Value> = related_song_pool(ctx, b).into_iter().filter(|t| !ctx.is_played(t)).collect();
                lists.push(daily_rotation(&pool, &format!("discover-{}", s(b, "artistId")), day + i as f64).into_iter().take(14).collect());
            }
            let pool = interleave(&lists, None);
            let picked = take_tracks(ctx, &pool, SONGS, 2.0, true, None);
            Some(track_section("songs-discover", "New to you", "Songs you haven't played, close to what you do", "row", track_items(&picked)))
        }
        Kind::SongsLately => {
            let recent: Vec<Value> = with_ids(arr(profile, "lately")).into_iter().take(4).collect();
            let lead: Vec<Value> = if !recent.is_empty() { recent } else { plan.ranked.iter().take(3).cloned().collect() };
            let own: Vec<Vec<Value>> = lead.iter().map(|a| daily_rotation(&unplayed_first(ctx, &songs_of_bundle(ctx.bundle_for(a))), &format!("lately-{}", s(a, "key")), day).into_iter().take(14).collect()).collect();
            let near: Vec<Vec<Value>> = lead
                .iter()
                .map(|a| match ctx.bundle_for(a) {
                    Some(b) => daily_rotation(&related_song_pool(ctx, b), &format!("lately-near-{}", s(a, "key")), day).into_iter().take(8).collect(),
                    None => vec![],
                })
                .collect();
            let all: Vec<Vec<Value>> = own.iter().cloned().chain(near.iter().cloned()).collect();
            let w: Vec<f64> = own.iter().map(|_| 2.0).chain(near.iter().map(|_| 1.0)).collect();
            let pool = interleave(&all, Some(&w));
            let picked = take_tracks(ctx, &pool, SONGS, 4.0, false, Some(&plan.rotation));
            Some(track_section("songs-lately", "Keep it going", "More of what you've been playing lately", "row", track_items(&picked)))
        }
        Kind::HeavyRotation => {
            let items: Vec<Value> = arr(profile, "heavyRotation")
                .iter()
                .filter(|r| !ctx.hidden.contains(s(&r["track"], "id")))
                .take(24)
                .map(|r| {
                    let l = n(r, "listens");
                    json!({ "style": "track", "track": r["track"], "note": format!("{} {} lately", crate::recs::num(l), if l == 1.0 { "play" } else { "plays" }).replace("\"", "") })
                })
                .collect();
            Some(track_section("heavy-rotation", "Heavy rotation", "What you keep coming back to", "list", items))
        }
        Kind::FavoriteArtists => {
            let items: Vec<Value> = plan
                .top
                .iter()
                .take(12)
                .map(|a| {
                    let bt = ctx.bundle_for(a).and_then(|b| b.get("thumb")).filter(|t| !t.is_null()).cloned();
                    let thumb = bt.or_else(|| a.get("thumb").filter(|t| !t.is_null()).cloned()).unwrap_or(json!(""));
                    json!({ "style": "artist", "artist": { "id": s(a, "artistId"), "name": s(a, "name"), "thumb": thumb } })
                })
                .collect();
            Some(section("favorite-artists", "Your favorite artists", "circles", items))
        }
        Kind::MoreLike(i) => {
            let anchor = &plan.anchors[*i];
            let b = ctx.bundle_for(anchor)?;
            let mut items: Vec<Value> = Vec::new();
            let names: Vec<String> = arr(b, "related").iter().take(3).map(|r| s(r, "name").to_string()).collect();
            let thumb = match b.get("thumb").filter(|t| !t.is_null()) {
                Some(t) => t.clone(),
                None => opt_s(anchor, "thumb"),
            };
            items.push(json!({
                "style": "radio", "id": format!("{}-radio", s(b, "artistId")), "name": s(anchor, "name"), "thumb": thumb,
                "caption": if names.is_empty() { "Radio".to_string() } else { caption_with(&names) },
                "source": { "type": "artist-radio", "artistId": s(b, "artistId"), "name": format!("{} Radio", s(anchor, "name")) },
            }));
            for rel in arr(b, "related").iter().take(3) {
                items.push(json!({ "style": "artist", "artist": rel }));
            }
            let album = arr(b, "albums").iter().find(|al| !ctx.used_albums.contains(s(al, "id"))).cloned();
            if let Some(al) = album {
                ctx.used_albums.insert(s(&al, "id").to_string());
                items.push(json!({ "style": "album", "album": as_release(&al, s(b, "name")) }));
            }
            if items.len() < 3 {
                return None;
            }
            let mut m = section(&format!("more-like-{}", s(anchor, "key")), s(anchor, "name"), "row", items);
            m.insert("eyebrow".into(), json!({ "label": "More like", "name": s(anchor, "name"), "thumb": thumb, "artistId": s(b, "artistId") }));
            m.insert("anchorKey".into(), json!(s(anchor, "key")));
            Some(m)
        }
        Kind::RecommendedToday => {
            let bs: Vec<&Value> = plan.anchors.iter().take(6).filter_map(|a| ctx.bundle_for(a)).collect();
            let mut flat: Vec<Value> = Vec::new();
            for (i, b) in bs.iter().enumerate() {
                flat.extend(daily_rotation(&related_song_pool(ctx, b), &format!("today-{}", s(b, "artistId")), day + i as f64));
            }
            let picked = take_tracks(ctx, &flat, 20, 2.0, true, None);
            if picked.len() < 4 {
                return None;
            }
            Some(track_section("recommended-today", hour_aware_today_title(ctx.now, ctx.tz), "New to you, close to what you're playing lately", "row", track_items(&picked)))
        }
        Kind::NewFromYourArtists => {
            let since = civil(ctx.now, ctx.tz).0 as f64 - 1.0;
            let mut found: Vec<Value> = Vec::new();
            for a in plan.anchors.iter().take(8) {
                let b = match ctx.bundle_for(a) {
                    Some(b) => b,
                    None => continue,
                };
                for raw in arr(b, "albums") {
                    let album = as_release(raw, s(b, "name"));
                    let ok = js_number(album.get("year")) >= since;
                    if !ok || ctx.used_albums.contains(s(&album, "id")) || found.iter().any(|f| s(f, "id") == s(&album, "id")) {
                        continue;
                    }
                    found.push(album);
                }
            }
            found.sort_by(|x, y| ord(js_number(y.get("year")) - js_number(x.get("year"))));
            let items: Vec<Value> = found.into_iter().take(10).collect();
            for al in &items {
                ctx.used_albums.insert(s(al, "id").to_string());
            }
            if items.len() >= 3 {
                let mut m = section("new-from-your-artists", "New from your artists", "row", items.iter().map(|a| json!({ "style": "album", "album": a })).collect());
                m.insert("subtitle".into(), json!("Fresh releases from the artists you play"));
                Some(m)
            } else {
                None
            }
        }
        Kind::DustOff => {
            let items: Vec<Value> = arr(profile, "dustOff")
                .iter()
                .filter(|d| !ctx.hidden.contains(s(&d["track"], "id")))
                .take(24)
                .map(|d| json!({ "style": "track", "track": d["track"], "note": format!("Last played {}", month_year(n(d, "lastAt"), ctx.tz)) }))
                .collect();
            Some(track_section("dust-off", "Dust these off", "Songs you loved and haven't played in a while", "list", items))
        }
        Kind::Stations => {
            let items: Vec<Value> = plan
                .top
                .iter()
                .take(4)
                .map(|a| {
                    let b = ctx.bundle_for(a);
                    let names = rel_names(b);
                    let thumb = match b.and_then(|b| b.get("thumb")).filter(|t| !t.is_null()) {
                        Some(t) => t.clone(),
                        None => opt_s(a, "thumb"),
                    };
                    json!({
                        "style": "radio", "id": format!("{}-station", s(a, "artistId")), "name": s(a, "name"), "thumb": thumb,
                        "caption": if names.is_empty() { "Radio".to_string() } else { caption_with(&names) },
                        "source": { "type": "artist-radio", "artistId": s(a, "artistId"), "name": format!("{} Radio", s(a, "name")) },
                    })
                })
                .collect();
            Some(track_section("stations", "Recommended stations", "Non-stop music based on your favorite songs and artists.", "radios", items))
        }
        Kind::AlbumsForYou => {
            let mut items: Vec<Value> = Vec::new();
            let mut seen: HashSet<String> = HashSet::new();
            for a in &plan.top {
                let b = match ctx.bundle_for(a) {
                    Some(b) => b,
                    None => continue,
                };
                for album in arr(b, "albums") {
                    let id = s(album, "id");
                    if seen.contains(id) || ctx.used_albums.contains(id) || items.len() >= 14 {
                        continue;
                    }
                    seen.insert(id.to_string());
                    ctx.used_albums.insert(id.to_string());
                    items.push(json!({ "style": "album", "album": as_release(album, s(b, "name")) }));
                }
                if items.len() >= 14 {
                    break;
                }
            }
            if items.len() >= 4 {
                Some(section("albums-for-you", "Albums featuring songs you like", "row", items))
            } else {
                None
            }
        }
        Kind::Market(i) => {
            let shelf = &plan.yt.as_ref()?[*i];
            Some(with(section(&d.id, s(shelf, "title"), "yt-shelf", vec![]), "shelf", shelf.clone()))
        }
    }
}

/// `buildHomeSections(args)`: see the module docs. `args`: `{profile, bundles: [[id, bundle]…], ytShelves, market, taps, hidden,
/// queries, variant, now, tzOffsetMin}`; `profile` is the taste profile with `recentlyPlayed`/`liked` added, `playedTrackIds` an
/// array and `pairs` `[[key, n]…]`.
pub fn build_home_sections(args: &Value) -> Value {
    let now = n(args, "now");
    let tz = n(args, "tzOffsetMin");
    let variant = n(args, "variant");
    let mut day_seed = n(&args["profile"], "daySeed");
    if variant != 0.0 {
        let imul = (variant as i32 as i64).wrapping_mul(0x9e3779b1u32 as i32 as i64) as i32;
        day_seed = ((to_int32(day_seed) ^ imul) as u32) as f64;
    }
    let profile = &args["profile"];
    let bundles: Vec<(&str, &Value)> = arr(args, "bundles").iter().filter_map(|p| p.as_array().and_then(|p| Some((p.first()?.as_str()?, p.get(1)?)))).collect();
    // Map insertion semantics: a repeated id keeps its first position with the last value.
    let mut order: Vec<&str> = Vec::new();
    let mut by_id: HashMap<&str, &Value> = HashMap::new();
    for (id, b) in &bundles {
        if !by_id.contains_key(id) {
            order.push(id);
        }
        by_id.insert(id, b);
    }
    let bundles: Vec<(&str, &Value)> = order.iter().map(|id| (*id, by_id[id])).collect();
    let artist_playlists: Vec<Value> = bundles.iter().flat_map(|(_, b)| arr(b, "playlists").to_vec()).collect();
    let yt = args.get("ytShelves").and_then(|x| x.as_array()).map(|x| x.as_slice());
    let market = args.get("market").and_then(|x| x.as_array()).map(|x| x.as_slice()).unwrap_or(&[]);
    let taps = args.get("taps").and_then(|x| x.as_object());
    let (descs, plan) = describe_feed(profile, yt, market, &artist_playlists);
    let mut ctx = Ctx {
        profile,
        day_seed,
        played: arr(profile, "playedTrackIds").iter().filter_map(|x| x.as_str()).collect(),
        bundles,
        by_id,
        used_tracks: HashSet::new(),
        used_albums: HashSet::new(),
        hidden: arr(args, "hidden").iter().filter_map(|x| x.as_str()).collect(),
        queries: arr(args, "queries"),
        now,
        tz,
    };
    // The profile's own daySeed is what `describeFeed` and the builders read: the variant version.
    let mut ordered: Vec<(f64, &Desc)> = descs
        .iter()
        .map(|d| {
            let pinned = matches!(d.kind, "playlists-for-you" | "songs-love" | "browse");
            let p = if pinned { d.priority } else { jmin(93.0, d.priority + learned_boost(taps.and_then(|t| t.get(d.kind)).and_then(|v| v.as_f64()).unwrap_or(0.0))) };
            (p, d)
        })
        .collect();
    ordered.sort_by(|a, b| {
        let l = lane_of(a.1.kind, &a.1.id) - lane_of(b.1.kind, &b.1.id);
        if l != 0 { l.cmp(&0) } else { ord(b.0 - a.0) }
    });
    let mut sections: Vec<Map<String, Value>> = Vec::new();
    for (_, d) in ordered {
        if sections.len() >= MAX_SECTIONS {
            break;
        }
        if let Some(mut built) = build_one(d, &mut ctx, &plan) {
            let len = built.get("items").and_then(|i| i.as_array()).map_or(0, |i| i.len());
            if len >= d.min_items {
                built.insert("kind".into(), json!(d.kind));
                sections.push(built);
            }
        }
    }
    // Diversity pass: never two sections leaning on the same artist back to back.
    let anchor = |m: &Map<String, Value>| m.get("anchorKey").and_then(|x| x.as_str()).map(String::from);
    let mut i = 1;
    while i < sections.len() {
        let a = anchor(&sections[i]);
        if a.is_some() && a == anchor(&sections[i - 1]) {
            for j in i + 1..sections.len() {
                if anchor(&sections[j]) != a {
                    let moved = sections.remove(i);
                    sections.insert(j, moved);
                    break;
                }
            }
        }
        i += 1;
    }
    let _ = (plan.crated, num(0.0));
    Value::Array(sections.into_iter().map(Value::Object).collect())
}

/// `seededShuffle(items, hash32(key) ^ salt)`: `{items, key, salt}` (the playback queue's click-time shuffle).
pub fn shuffle_by_seed_key(a: &Value) -> Value {
    let seed = (hash32(s(a, "key")) as i32) ^ to_int32(n(a, "salt"));
    Value::Array(seeded_shuffle(arr(a, "items"), seed as u32))
}

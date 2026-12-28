//! `src/lib/replayFormat.ts` without its wording: Replay's days, streaks, credited artists, the week built from the
//! listening journal and the card's colours. Golden-tested against the original (tests/golden_replay.rs).
//! Days are "YYYY-MM-DD" strings; "today" and time-zone offsets come from Kotlin (java.time holds the zone rules).

use crate::jsutil::js_trim;
use crate::stats::{civil, credit_names};
use serde_json::{json, Map, Value};
use std::collections::{BTreeSet, HashMap, HashSet};

const DAY_MS: f64 = 86_400_000.0;

/// Whole numbers print without ".0", as JSON.stringify does.
fn num(x: f64) -> Value {
    if x.fract() == 0.0 && x.abs() < 9e15 { json!(x as i64) } else { json!(x) }
}

/// Days since 1970-01-01 of a civil date (month 1..12).
fn serial(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// First day of the month `back` months before (y, m); negative `back` goes forward.
fn month_start(y: i64, m: i64, back: i64) -> i64 {
    let n = y * 12 + (m - 1) - back;
    serial(n.div_euclid(12), n.rem_euclid(12) + 1, 1)
}

fn iso(day: i64) -> String {
    let (y, m, d, _) = civil(day as f64 * DAY_MS, 0.0);
    format!("{y}-{m:02}-{d:02}")
}

fn parse_day(s: &str) -> Option<i64> {
    let mut it = s.split('-').map(|p| p.parse::<i64>().ok());
    let (y, m, d) = (it.next()??, it.next()??, it.next()??);
    ((1..=12).contains(&m) && (1..=31).contains(&d)).then(|| serial(y, m, d))
}

fn ms_of(d: &Value) -> f64 {
    d.get("ms").and_then(Value::as_f64).unwrap_or(0.0)
}

fn date_of(d: &Value) -> &str {
    d.get("date").and_then(Value::as_str).unwrap_or("")
}

fn by_date(days: &[Value]) -> HashMap<&str, f64> {
    days.iter().map(|d| (date_of(d), ms_of(d))).collect()
}

fn activity_days(period: &str, days: &[Value], today: i64) -> Vec<Value> {
    let (y, m, _, _) = civil(today as f64 * DAY_MS, 0.0);
    let (start, end) = match period {
        "week" => (today - 6, today),
        "month" => (month_start(y, m, 0), today),
        "lastMonth" => (month_start(y, m, 1), month_start(y, m, 0) - 1),
        _ => (today - 27, today),
    };
    let map = by_date(days);
    (start..=end).map(|d| { let date = iso(d); let ms = map.get(date.as_str()).copied().unwrap_or(0.0); json!({"date": date, "ms": num(ms)}) }).collect()
}

fn vivid_rgb(triplet: &str, min_s: f64, l: f64) -> String {
    let mut parts = js_trim(triplet).split(crate::jsutil::is_js_space).filter(|p| !p.is_empty());
    let mut channel = || parts.next().and_then(crate::share::js_number).filter(|n| !n.is_nan()).unwrap_or(0.0).clamp(0.0, 255.0) / 255.0;
    let (r, g, b) = (channel(), channel(), channel());
    let round = |v: f64| (v + 0.5).floor() as i64;
    let max = r.max(g).max(b);
    let min = r.min(g).min(b);
    let d = max - min;
    if d < 0.02 {
        let v = round(l * 255.0);
        return format!("{v} {v} {v}");
    }
    let mut h = if max == r { ((g - b) / d) % 6.0 } else if max == g { (b - r) / d + 2.0 } else { (r - g) / d + 4.0 };
    h = (h * 60.0 + 360.0) % 360.0;
    let s = min_s.max((d / (1.0 - (max + min - 1.0).abs())).min(1.0));
    let c = (1.0 - (2.0 * l - 1.0).abs()) * s;
    let x = c * (1.0 - (((h / 60.0) % 2.0) - 1.0).abs());
    let m = l - c / 2.0;
    let (r1, g1, b1) = match h {
        h if h < 60.0 => (c, x, 0.0),
        h if h < 120.0 => (x, c, 0.0),
        h if h < 180.0 => (0.0, c, x),
        h if h < 240.0 => (0.0, x, c),
        h if h < 300.0 => (x, 0.0, c),
        _ => (c, 0.0, x),
    };
    format!("{} {} {}", round((r1 + m) * 255.0), round((g1 + m) * 255.0), round((b1 + m) * 255.0))
}

fn text<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(Value::as_str).unwrap_or("")
}

struct Row {
    fields: Map<String, Value>,
    ms: f64,
    plays: f64,
}

impl Row {
    fn value(&self) -> Value {
        let mut o = self.fields.clone();
        o.insert("ms".into(), num(self.ms));
        o.insert("plays".into(), num(self.plays));
        Value::Object(o)
    }
}

/// An insertion-ordered map of rows (a JS `Map`).
#[derive(Default)]
struct Rows {
    index: HashMap<String, usize>,
    keys: Vec<String>,
    rows: Vec<Row>,
}

impl Rows {
    fn entry(&mut self, key: &str, fresh: impl FnOnce() -> Value) -> &mut Row {
        let i = match self.index.get(key) {
            Some(i) => *i,
            None => {
                let fields = fresh().as_object().cloned().unwrap_or_default();
                self.rows.push(Row { fields, ms: 0.0, plays: 0.0 });
                self.keys.push(key.to_string());
                self.index.insert(key.to_string(), self.rows.len() - 1);
                self.rows.len() - 1
            }
        };
        &mut self.rows[i]
    }

    /// The 50 with the most time, ties in insertion order.
    fn top(&self) -> Vec<Value> {
        let mut v: Vec<&Row> = self.rows.iter().collect();
        v.sort_by(|x, y| y.ms.partial_cmp(&x.ms).unwrap_or(std::cmp::Ordering::Equal));
        v.into_iter().take(50).map(Row::value).collect()
    }
}

fn credit_artists(lines: &[Value], whole: &HashSet<String>) -> Vec<Value> {
    let mut out = Rows::default();
    for line in lines {
        let name = text(line, "name");
        let trimmed = js_trim(name);
        let names = if whole.contains(&trimmed.to_lowercase()) { vec![trimmed.to_string()] } else { credit_names(name) };
        let single = names.len() == 1;
        for name in names {
            let row = out.entry(&name.to_lowercase(), || json!({"name": name}));
            row.ms += ms_of(line);
            row.plays += line.get("plays").and_then(Value::as_f64).unwrap_or(0.0);
            if single && !row.fields.contains_key("thumb") && !text(line, "thumb").is_empty() {
                row.fields.insert("thumb".into(), json!(text(line, "thumb")));
            }
        }
    }
    let mut v: Vec<&Row> = out.rows.iter().collect();
    v.sort_by(|x, y| y.ms.partial_cmp(&x.ms).unwrap_or(std::cmp::Ordering::Equal).then(y.plays.partial_cmp(&x.plays).unwrap_or(std::cmp::Ordering::Equal)));
    v.into_iter().map(Row::value).collect()
}

fn peak_hour(hours: &[Value]) -> Value {
    let mut best = -1.0;
    let mut at = Value::Null;
    for (h, v) in hours.iter().enumerate() {
        let ms = v.as_f64().unwrap_or(0.0);
        if ms > best && ms > 0.0 {
            best = ms;
            at = json!(h);
        }
    }
    at
}

fn biggest_day(days: &[Value]) -> Value {
    let mut best: Option<&Value> = None;
    for d in days {
        if ms_of(d) > 0.0 && best.map_or(true, |b| ms_of(d) > ms_of(b)) {
            best = Some(d);
        }
    }
    best.cloned().unwrap_or(Value::Null)
}

fn listened(days: &[Value]) -> BTreeSet<i64> {
    days.iter().filter(|d| ms_of(d) > 0.0).filter_map(|d| parse_day(date_of(d))).collect()
}

/// (longest run, its first day, its last day); the latest on a tie.
fn longest_run(set: &BTreeSet<i64>) -> (i64, Option<i64>, Option<i64>) {
    let mut best = (0, None, None);
    for &start in set {
        if set.contains(&(start - 1)) {
            continue;
        }
        let mut end = start;
        while set.contains(&(end + 1)) {
            end += 1;
        }
        let len = end - start + 1;
        if len >= best.0 {
            best = (len, Some(start), Some(end));
        }
    }
    best
}

fn streak_now(days: &[Value], today: i64) -> Value {
    let set = listened(days);
    let (best, from, to) = longest_run(&set);
    let heard = set.contains(&today);
    let mut current = 0;
    let mut d = if heard { today } else { today - 1 };
    while set.contains(&d) {
        current += 1;
        d -= 1;
    }
    json!({"current": current, "today": heard, "best": best, "bestFrom": from.map(iso), "bestTo": to.map(iso)})
}

fn period_range(period: &str, today: i64) -> Value {
    let (y, m, _, _) = civil(today as f64 * DAY_MS, 0.0);
    let (from, to) = match period {
        "week" => (today - 6, today),
        "month" => (month_start(y, m, 0), month_start(y, m, -1) - 1),
        "lastMonth" => (month_start(y, m, 1), month_start(y, m, 0) - 1),
        "year" => (serial(y, 1, 1), serial(y, 12, 31)),
        _ => (today - 364, today),
    };
    json!({"from": iso(from), "to": iso(to)})
}

/// `first_day`: 0 Sunday … 6 Saturday.
fn calendar_weeks(from: i64, to: i64, days: &[Value], today: &str, first_day: i64) -> Vec<Value> {
    let map = by_date(days);
    let weekday = |d: i64| (d + 4).rem_euclid(7);
    let mut d = from - (weekday(from) - first_day.rem_euclid(7)).rem_euclid(7);
    let mut weeks = Vec::new();
    while d <= to {
        let mut week = Vec::new();
        for _ in 0..7 {
            week.push(if d < from || d > to {
                Value::Null
            } else {
                let date = iso(d);
                let ms = map.get(date.as_str()).copied().unwrap_or(0.0);
                let ahead = date.as_str() > today;
                json!({"date": date, "ms": num(ms), "ahead": ahead})
            });
            d += 1;
        }
        weeks.push(Value::Array(week));
    }
    weeks
}

/// The last seven days from the journal. `since` is local midnight six days ago; `offs[i]` is the zone offset (minutes)
/// at the moment entry i's listen started.
fn journal_replay(entries: &[Value], now: f64, since: f64, offs: &[Value]) -> Value {
    let (mut tracks, mut artists, mut albums) = (Rows::default(), Rows::default(), Rows::default());
    let mut last_at: HashMap<String, f64> = HashMap::new();
    let mut hours = [0.0f64; 24];
    let mut days: std::collections::BTreeMap<String, f64> = Default::default();
    let (mut total, mut plays) = (0.0, 0.0);
    for (i, e) in entries.iter().enumerate() {
        let at = e.get("at").and_then(Value::as_f64).unwrap_or(0.0);
        if at < since || at > now {
            continue;
        }
        let ms = e.get("heard").and_then(Value::as_f64).unwrap_or(0.0).max(0.0) * 1000.0;
        let played = if text(e, "out") == "skip" { 0.0 } else { 1.0 };
        let t = &e["track"];
        total += ms;
        plays += played;

        let id = text(t, "id");
        let cur = tracks.entry(id, || json!({"id": id, "title": text(t, "title"), "artist": text(t, "artist"), "thumb": text(t, "thumb")}));
        cur.ms += ms;
        cur.plays += played;
        let last = last_at.entry(id.to_string()).or_insert(0.0);
        if at >= *last {
            *last = at;
            for k in ["title", "artist"] {
                cur.fields.insert(k.into(), json!(text(t, k)));
            }
            if !text(t, "thumb").is_empty() {
                cur.fields.insert("thumb".into(), json!(text(t, "thumb")));
            }
        }

        let artist = text(t, "artist");
        let artist_key = js_trim(artist).to_lowercase();
        if !artist_key.is_empty() && artist_key != "unknown artist" {
            let a = artists.entry(&artist_key, || json!({"name": artist}));
            a.ms += ms;
            a.plays += played;
        }
        let album = text(t, "album");
        if !album.is_empty() {
            let who = if artist_key.is_empty() { "unknown artist" } else { &artist_key };
            let al = albums.entry(&format!("{}|{who}", album.to_lowercase()), || json!({"name": album, "artist": artist, "thumb": text(t, "thumb")}));
            al.ms += ms;
            al.plays += played;
        }

        // When the listen started (a JS Date drops the fraction of a millisecond).
        let began = (at - ms).trunc();
        let off = offs.get(i).and_then(Value::as_f64).unwrap_or(0.0);
        let (y, m, d, hour) = civil(began, off);
        hours[hour] += ms;
        *days.entry(format!("{y}-{m:02}-{d:02}")).or_insert(0.0) += ms;
    }
    let credited: HashSet<String> = artists.keys.iter().flat_map(|k| credit_names(k)).collect();
    json!({
        "totalMs": num(total),
        "plays": num(plays),
        "tracks": tracks.top(),
        "artists": artists.top(),
        "albums": albums.top(),
        "hours": hours.iter().map(|x| num(*x)).collect::<Vec<_>>(),
        "days": days.into_iter().map(|(date, ms)| json!({"date": date, "ms": num(ms)})).collect::<Vec<_>>(),
        "period": "week",
        "months": [],
        "counts": {"tracks": tracks.rows.len(), "artists": credited.len(), "albums": albums.rows.len()},
    })
}

/// Dispatched from `recs_op`.
pub fn op(name: &str, a: &Value) -> Option<Value> {
    let list = |k: &str| a.get(k).and_then(Value::as_array).cloned().unwrap_or_default();
    let number = |k: &str| a.get(k).and_then(Value::as_f64).unwrap_or(0.0);
    let day = |k: &str| parse_day(text(a, k));
    Some(match name {
        "replayActivityDays" => day("today").map_or(json!([]), |t| Value::Array(activity_days(text(a, "period"), &list("days"), t))),
        "replayVivid" => json!(vivid_rgb(text(a, "triplet"), number("minS"), number("l"))),
        "replayCreditArtists" => {
            let whole = list("whole").iter().filter_map(|x| x.as_str().map(str::to_string)).collect();
            Value::Array(credit_artists(&list("lines"), &whole))
        }
        "replayPeakHour" => peak_hour(&list("hours")),
        "replayBiggestDay" => biggest_day(&list("days")),
        "replayStreaks" => {
            let set = listened(&list("days"));
            json!({"active": set.len(), "longest": longest_run(&set).0})
        }
        "replayStreakNow" => day("today").map_or(Value::Null, |t| streak_now(&list("days"), t)),
        "replayShiftDay" => day("date").map_or(Value::Null, |d| json!(iso(d + number("by") as i64))),
        "replayPeriodRange" => day("today").map_or(Value::Null, |t| period_range(text(a, "period"), t)),
        "replayCalendar" => match (day("from"), day("to")) {
            (Some(f), Some(t)) => Value::Array(calendar_weeks(f, t, &list("days"), text(a, "today"), number("firstDay") as i64)),
            _ => json!([]),
        },
        "replayJournal" => journal_replay(&list("entries"), number("now"), number("since"), &list("offs")),
        _ => return None,
    })
}

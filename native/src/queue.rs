//! The play queue's reducers (src/stores/player.ts): shuffle that keeps "your order", AutoPlay's tail, Play next / Add to
//! queue, drag-reorder, next/previous/blend. Pure: state in, state out. A queue entry is an opaque JSON track of which only
//! `id` and `episode` are read, so the app's own Track objects travel through untouched. Randomness comes in as `seed`
//! (the original drew `Math.random() * 2^32 >>> 0`), the settings/room facts as `ctx`.

use crate::seeded::{hash32, seeded_shuffle};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};

const HISTORY_KEEP: i64 = 100;

#[derive(Clone, Copy, PartialEq)]
enum Repeat {
    Off,
    All,
    One,
}

#[derive(Clone)]
pub struct State {
    queue: Vec<Value>,
    index: i64,
    playing: bool,
    position: f64,
    duration: f64,
    volume: f64,
    muted: bool,
    shuffle: bool,
    repeat: Repeat,
    seek_nonce: i64,
    error: Option<String>,
    autoplay_count: i64,
    awaiting: bool,
    context_id: i64,
    playing_from: Option<String>,
    unshuffled: Option<Vec<String>>,
    blend_into: Option<Value>,
}

/// A JS number as JSON: whole values print as integers (`0`, not `0.0`), like `JSON.stringify`.
fn num(x: f64) -> Value {
    if x.is_finite() && x.fract() == 0.0 && x.abs() < 1e15 { json!(x as i64) } else { json!(x) }
}

fn id(t: &Value) -> &str {
    t.get("id").and_then(|v| v.as_str()).unwrap_or("")
}

fn clamp(v: f64, lo: f64, hi: f64) -> f64 {
    hi.min(lo.max(v))
}

/// JS `Array.prototype.slice(a, b)` on a length-n array: negative bounds count from the end, out of range clamps.
fn bounds(n: i64, a: i64, b: i64) -> (usize, usize) {
    let f = |x: i64| if x < 0 { (n + x).max(0) } else { x.min(n) };
    let (s, e) = (f(a), f(b));
    if s >= e { (0, 0) } else { (s as usize, e as usize) }
}
fn slice<T: Clone>(v: &[T], a: i64, b: i64) -> Vec<T> {
    let (s, e) = bounds(v.len() as i64, a, b);
    v[s..e].to_vec()
}
fn slice_from<T: Clone>(v: &[T], a: i64) -> Vec<T> {
    slice(v, a, v.len() as i64)
}

pub fn is_radio_seed(id: &str) -> bool {
    id.len() == 11 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

impl State {
    fn len(&self) -> i64 {
        self.queue.len() as i64
    }

    /// Upcoming AutoPlay suggestions: always the queue's tail; the stored count is clamped.
    fn tail(&self) -> i64 {
        0.max(self.autoplay_count.min(self.len() - self.index - 1))
    }

    /// The listener's queue/index/count as the helpers take it.
    fn shape(&self) -> Shape<'_> {
        Shape { queue: &self.queue, index: self.index, tail: self.tail() }
    }

    /// The original's store subscription: once AutoPlay's suggestions take over, the queue no longer plays from where it started.
    fn settle(&mut self) {
        if self.playing_from.is_some() && self.index >= self.len() - self.autoplay_count {
            self.playing_from = None;
        }
    }

    pub fn from_value(v: &Value) -> State {
        let g = |k: &str| v.get(k);
        let num = |k: &str, d: f64| g(k).and_then(|x| x.as_f64()).unwrap_or(d);
        let flag = |k: &str| g(k).and_then(|x| x.as_bool()).unwrap_or(false);
        State {
            queue: g("queue").and_then(|x| x.as_array()).cloned().unwrap_or_default(),
            index: num("index", 0.0) as i64,
            playing: flag("playing"),
            position: num("position", 0.0),
            duration: num("duration", 0.0),
            volume: num("volume", 0.8),
            muted: flag("muted"),
            shuffle: flag("shuffle"),
            repeat: match g("repeat").and_then(|x| x.as_str()) {
                Some("all") => Repeat::All,
                Some("one") => Repeat::One,
                _ => Repeat::Off,
            },
            seek_nonce: num("seekNonce", 0.0) as i64,
            error: g("error").and_then(|x| x.as_str()).map(String::from),
            autoplay_count: num("autoplayCount", 0.0) as i64,
            awaiting: flag("awaitingAutoplay"),
            context_id: num("contextId", 0.0) as i64,
            playing_from: g("playingFrom").and_then(|x| x.as_str()).map(String::from),
            unshuffled: g("unshuffled").and_then(|x| x.as_array()).map(|a| a.iter().map(|s| s.as_str().unwrap_or("").to_string()).collect()),
            blend_into: g("blendInto").filter(|x| !x.is_null()).cloned(),
        }
    }

    pub fn to_value(&self) -> Value {
        let mut m = Map::new();
        m.insert("queue".into(), Value::Array(self.queue.clone()));
        m.insert("index".into(), json!(self.index));
        m.insert("playing".into(), json!(self.playing));
        m.insert("position".into(), num(self.position));
        m.insert("duration".into(), num(self.duration));
        m.insert("volume".into(), num(self.volume));
        m.insert("muted".into(), json!(self.muted));
        m.insert("shuffle".into(), json!(self.shuffle));
        m.insert("repeat".into(), json!(match self.repeat { Repeat::Off => "off", Repeat::All => "all", Repeat::One => "one" }));
        m.insert("seekNonce".into(), json!(self.seek_nonce));
        m.insert("error".into(), json!(self.error));
        m.insert("autoplayCount".into(), json!(self.autoplay_count));
        m.insert("awaitingAutoplay".into(), json!(self.awaiting));
        m.insert("contextId".into(), json!(self.context_id));
        m.insert("playingFrom".into(), json!(self.playing_from));
        m.insert("unshuffled".into(), json!(self.unshuffled));
        m.insert("blendInto".into(), self.blend_into.clone().unwrap_or(Value::Null));
        Value::Object(m)
    }
}

struct Shape<'a> {
    queue: &'a [Value],
    index: i64,
    tail: i64,
}

impl Shape<'_> {
    fn end(&self) -> i64 {
        self.queue.len() as i64 - self.tail
    }
}

/// Your songs' ids from the one at `index` round to the one before it: your order as a cycle read from that song.
fn order_from(tracks: &[Value], index: i64) -> Vec<String> {
    let mut v = slice_from(tracks, index);
    v.extend(slice(tracks, 0, index));
    v.iter().map(|t| id(t).to_string()).collect()
}

struct Places {
    from: i64,
    own: bool,
    at: Vec<i64>,
    spare: Vec<usize>,
}

/// Where your upcoming songs stand in your order (a cycle); see the original's long comment.
fn places_in(order: &[String], s: &Shape) -> Places {
    let end = s.end();
    let mut first: HashMap<&str, usize> = HashMap::new();
    let mut left: HashMap<&str, i64> = HashMap::new();
    for (p, id) in order.iter().enumerate() {
        first.entry(id.as_str()).or_insert(p);
        *left.entry(id.as_str()).or_insert(0) += 1;
    }
    let mut j = s.index.min(s.queue.len() as i64 - 1);
    while j >= 0 && !first.contains_key(id(&s.queue[j as usize])) {
        j -= 1;
    }
    let from: i64 = if j < 0 { -1 } else { first[id(&s.queue[j as usize])] as i64 };
    let own = j == s.index;
    if own {
        *left.get_mut(id(&s.queue[j as usize])).unwrap() -= 1; // the song playing keeps its own place
    }
    let mut free: Vec<(&str, Vec<usize>)> = Vec::new();
    let mut slot: HashMap<&str, usize> = HashMap::new();
    let n = order.len() as i64;
    for k in 1..=n {
        let p = ((from + k) % n) as usize;
        let key = order[p].as_str();
        let c = left[key];
        if c <= 0 {
            continue;
        }
        left.insert(key, c - 1);
        match slot.get(key) {
            Some(&i) => free[i].1.push(p),
            None => {
                slot.insert(key, free.len());
                free.push((key, vec![p]));
            }
        }
    }
    let mut at = Vec::new();
    for t in slice(s.queue, s.index + 1, end) {
        let v = match slot.get(id(&t)) {
            Some(&i) if !free[i].1.is_empty() => free[i].1.remove(0) as i64,
            _ => -1,
        };
        at.push(v);
    }
    let spare = free.iter().flat_map(|(_, v)| v.iter().copied()).collect();
    Places { from, own, at, spare }
}

/// Your order as a cycle read from the song playing — given a place right after the last song before it when it had none.
fn from_playing(order: &[String], s: &Shape) -> Vec<String> {
    let p = places_in(order, s);
    let k = if p.own { p.from } else { p.from + 1 };
    let mut cycle = slice_from(order, k);
    cycle.extend(slice(order, 0, k));
    if p.own {
        cycle
    } else {
        let mut v = vec![id(&s.queue[s.index as usize]).to_string()];
        v.extend(cycle);
        v
    }
}

/// `order` without the places in `drop`, with `ids` right after place `after` (-1: first).
fn reorder(order: &[String], drop: &HashSet<usize>, ids: &[String], after: i64) -> Vec<String> {
    let mut out: Vec<String> = if after < 0 { ids.to_vec() } else { Vec::new() };
    for (p, id) in order.iter().enumerate() {
        if !drop.contains(&p) {
            out.push(id.clone());
        }
        if p as i64 == after {
            out.extend(ids.iter().cloned());
        }
    }
    out
}

/// Shuffle reorders the queue itself: only your upcoming songs move; what played, the song playing and the suggestions stay.
fn shuffled_upcoming(s: &Shape, seed: u32) -> Vec<Value> {
    let end = s.end();
    let mut v = slice(s.queue, 0, s.index + 1);
    v.extend(seeded_shuffle(&slice(s.queue, s.index + 1, end), seed));
    v.extend(slice_from(s.queue, end));
    v
}

/// Shuffle off: your upcoming songs in your order on from the song playing, then songs your order doesn't hold, then the suggestions.
fn in_your_order(s: &Shape, order: &[String]) -> Vec<Value> {
    let end = s.end();
    let p = places_in(order, s);
    let n = order.len() as i64;
    let from = p.from;
    let rank = |q: i64| -> i64 { if q < 0 { n } else { (q - from - 1 + n) % n } };
    let mut upcoming: Vec<(Value, i64)> = slice(s.queue, s.index + 1, end).into_iter().enumerate().map(|(k, t)| (t, rank(p.at[k]))).collect();
    upcoming.sort_by_key(|u| u.1); // stable, like JS sort
    let mut v = slice(s.queue, 0, s.index + 1);
    v.extend(upcoming.into_iter().map(|u| u.0));
    v.extend(slice_from(s.queue, end));
    v
}

/// The next pass of a shuffled repeat-all queue: a fresh order that never starts with the song that just ended.
pub fn next_pass(queue: &[Value]) -> Vec<Value> {
    if queue.len() < 2 {
        return queue.to_vec();
    }
    let ids = queue.iter().map(id).collect::<Vec<_>>().join(",");
    let mut out = seeded_shuffle(queue, hash32(&ids));
    let last = id(&queue[queue.len() - 1]).to_string();
    if id(&out[0]) != last {
        return out;
    }
    match out.iter().position(|t| id(t) != last) {
        None => queue.to_vec(),
        Some(k) => {
            out.swap(0, k);
            out
        }
    }
}

fn advance(s: &State) -> (Vec<Value>, i64) {
    if s.index + 1 < s.len() {
        return (s.queue.clone(), s.index + 1);
    }
    (if s.shuffle { next_pass(&s.queue) } else { s.queue.clone() }, 0)
}

/// The song a blend may lead into: the one next(false) lands on. None under repeat-one, at the end without repeat-all, and on a one-song queue.
pub fn up_next(s: &State) -> Option<Value> {
    if s.repeat == Repeat::One {
        return None;
    }
    if s.index + 1 >= s.len() && (s.repeat != Repeat::All || s.len() < 2) {
        return None;
    }
    let (q, i) = advance(s);
    if i < 0 { None } else { q.get(i as usize).cloned() }
}

fn autoplay_continues(s: &State, autoplay: bool, in_room: bool) -> bool {
    let last = s.queue.last();
    autoplay && !in_room && s.repeat == Repeat::Off && last.map_or(false, |t| is_radio_seed(id(t))) && !last.and_then(|t| t.get("episode")).map_or(false, |e| e.as_bool().unwrap_or(false) || (!e.is_null() && !e.is_boolean() && truthy(e)))
}

fn truthy(v: &Value) -> bool {
    match v {
        Value::Null => false,
        Value::Bool(b) => *b,
        Value::Number(n) => n.as_f64().map_or(false, |x| x != 0.0),
        Value::String(s) => !s.is_empty(),
        _ => true,
    }
}

/// `{ queue_op }` — one reducer by name. Returns the new state and, for the ops that report one, a result.
pub fn queue_op(op: &str, state: &Value, args: &Value) -> (Value, Value) {
    let mut s = State::from_value(state);
    let mut result = Value::Null;
    let a = |k: &str| args.get(k);
    let seed = a("seed").and_then(|x| x.as_f64()).unwrap_or(0.0) as u32;
    match op {
        "playQueue" => {
            let tracks: Vec<Value> = a("tracks").and_then(|x| x.as_array()).cloned().unwrap_or_default();
            if !tracks.is_empty() {
                let start = clamp(a("startIndex").and_then(|x| x.as_f64()).unwrap_or(0.0), 0.0, tracks.len() as f64 - 1.0) as i64;
                if s.shuffle {
                    let mut rest = slice(&tracks, 0, start);
                    rest.extend(slice_from(&tracks, start + 1));
                    let mut q = vec![tracks[start as usize].clone()];
                    q.extend(seeded_shuffle(&rest, seed));
                    s.queue = q;
                    s.index = 0;
                    s.unshuffled = Some(order_from(&tracks, start));
                } else {
                    s.queue = tracks;
                    s.index = start;
                    s.unshuffled = None;
                }
                s.playing = true;
                s.position = 0.0;
                s.error = None;
                s.autoplay_count = 0;
                s.awaiting = false;
                s.context_id += 1;
                s.playing_from = a("from").and_then(|x| x.as_str()).map(String::from);
                s.settle();
            }
        }
        "playTrack" => {
            let track = a("track").cloned().unwrap_or(Value::Null);
            let at = s.queue.iter().enumerate().position(|(i, t)| i as i64 >= s.index && id(t) == id(&track));
            if !s.queue.is_empty() && at.is_some() {
                s.index = at.unwrap() as i64;
                s.playing = true;
                s.position = 0.0;
                s.error = None;
                s.awaiting = false;
            } else {
                let tail = s.tail();
                let own = slice(&s.queue, 0, s.len() - tail);
                let at2 = if !own.is_empty() { s.index + 1 } else { 0 };
                let mut q = slice(&own, 0, at2);
                q.push(track);
                q.extend(slice_from(&own, at2));
                s.queue = q;
                s.index = at2;
                s.playing = true;
                s.position = 0.0;
                s.error = None;
                s.autoplay_count = 0;
                s.awaiting = false;
                s.context_id += 1;
                s.playing_from = None;
            }
            s.settle();
        }
        "jumpTo" => {
            let i = a("i").and_then(|x| x.as_f64()).unwrap_or(-1.0);
            if !(i < 0.0 || i >= s.len() as f64) {
                s.index = i as i64;
                s.playing = true;
                s.position = 0.0;
                s.error = None;
                s.awaiting = false;
                s.settle();
            }
        }
        "addToQueue" => result = add_to_queue(&mut s, args, seed),
        "moveUpcoming" => move_upcoming(&mut s, a("from").and_then(|x| x.as_f64()).unwrap_or(0.0), a("to").and_then(|x| x.as_f64()).unwrap_or(0.0)),
        "removeAt" => {
            let i = a("i").and_then(|x| x.as_f64()).unwrap_or(-1.0);
            if !(i < 0.0 || i >= s.len() as f64) {
                let i = i as i64;
                let tail = s.tail();
                let len = s.len();
                let q: Vec<Value> = s.queue.iter().enumerate().filter(|(j, _)| *j as i64 != i).map(|(_, t)| t.clone()).collect();
                let ni = if i < s.index { s.index - 1 } else if i == s.index { s.index.min(0.max(q.len() as i64 - 1)) } else { s.index };
                let was_awaiting = s.awaiting;
                let at_index = i == s.index;
                s.queue = q;
                s.index = ni;
                s.autoplay_count = if i >= len - tail { tail - 1 } else { tail };
                if at_index {
                    s.position = 0.0;
                }
                if at_index && was_awaiting {
                    s.awaiting = false;
                    s.playing = false;
                }
                s.settle();
            }
        }
        "clearUpcoming" => {
            let tail = s.tail();
            let mut q = slice(&s.queue, 0, s.index + 1);
            q.extend(slice_from(&s.queue, s.len() - tail));
            s.queue = q;
            s.autoplay_count = tail;
            s.settle();
        }
        "appendAutoplay" => {
            let incoming: Vec<Value> = a("tracks").and_then(|x| x.as_array()).cloned().unwrap_or_default();
            let mut present: HashSet<String> = slice_from(&s.queue, s.index).iter().map(|t| id(t).to_string()).collect();
            let tracks: Vec<Value> = incoming.into_iter().filter(|t| present.insert(id(t).to_string())).collect();
            if !tracks.is_empty() {
                let tail = s.tail();
                let cut = 0.max(s.index - HISTORY_KEEP);
                let mut queue = slice_from(&s.queue, cut);
                queue.extend(tracks.iter().cloned());
                let index = s.index - cut;
                let n = tracks.len() as i64;
                if s.awaiting {
                    s.index = queue.len() as i64 - n;
                    s.queue = queue;
                    s.autoplay_count = tail + n;
                    s.playing = true;
                    s.position = 0.0;
                    s.error = None;
                    s.awaiting = false;
                } else {
                    s.queue = queue;
                    s.index = index;
                    s.autoplay_count = tail + n;
                }
                s.settle();
            }
        }
        "dropAutoplay" => {
            let tail = s.tail();
            if !(tail == 0 && s.autoplay_count == 0 && !s.awaiting) {
                s.queue = slice(&s.queue, 0, s.len() - tail);
                s.autoplay_count = 0;
                if s.awaiting {
                    s.playing = false;
                }
                s.awaiting = false;
                s.settle();
            }
        }
        "stopAwaiting" => {
            if s.awaiting {
                s.awaiting = false;
                s.playing = false;
            }
        }
        "next" => {
            let manual = a("manual").and_then(|x| x.as_bool()).unwrap_or(false);
            let autoplay = a("autoplay").and_then(|x| x.as_bool()).unwrap_or(false);
            let in_room = a("inRoom").and_then(|x| x.as_bool()).unwrap_or(false);
            if s.queue.is_empty() {
                s.playing = false;
            } else {
                let mut stop = false;
                if s.index + 1 >= s.len() && s.repeat != Repeat::All {
                    if autoplay_continues(&s, autoplay, in_room) {
                        s.awaiting = true;
                        stop = true;
                    } else if !manual {
                        s.playing = false;
                        s.position = 0.0;
                        stop = true;
                    }
                }
                if !stop {
                    let (q, i) = advance(&s);
                    s.queue = q;
                    s.index = i;
                    s.playing = true;
                    s.position = 0.0;
                    s.error = None;
                    s.awaiting = false;
                }
            }
            s.settle();
        }
        "finishBlend" => {
            let want = a("id").and_then(|x| x.as_str()).unwrap_or("");
            let pos = a("position").and_then(|x| x.as_f64()).unwrap_or(0.0);
            let ok = up_next(&s).map_or(false, |t| id(&t) == want);
            if ok {
                let (q, i) = advance(&s);
                s.queue = q;
                s.index = i;
                s.position = pos;
                s.playing = true;
                s.error = None;
                s.awaiting = false;
                s.blend_into = None;
                s.settle();
            }
            result = json!(ok);
        }
        "prev" => {
            if s.position > 3.0 {
                s.position = 0.0;
                s.seek_nonce += 1;
            } else if !s.queue.is_empty() {
                // Wrapping from the first song lands on the listener's last song, never on a suggestion.
                let ni = if s.index > 0 { s.index - 1 } else { 0.max(s.len() - s.tail() - 1) };
                s.index = ni;
                s.playing = true;
                s.position = 0.0;
                s.error = None;
                s.awaiting = false;
                s.settle();
            }
        }
        "toggle" => {
            if !s.queue.is_empty() {
                let playing = !s.playing;
                s.playing = playing;
                if !playing {
                    s.awaiting = false;
                }
            }
        }
        "setPlaying" => {
            let playing = a("playing").and_then(|x| x.as_bool()).unwrap_or(false);
            if !(playing && s.queue.is_empty()) {
                s.playing = playing;
                if !playing {
                    s.awaiting = false;
                }
            }
        }
        "seek" => {
            let sec = a("sec").and_then(|x| x.as_f64()).unwrap_or(0.0);
            s.position = clamp(sec, 0.0, if s.duration > 0.0 { s.duration } else { sec });
            s.seek_nonce += 1;
        }
        "setVolume" => {
            s.volume = clamp(a("v").and_then(|x| x.as_f64()).unwrap_or(0.0), 0.0, 1.0);
            s.muted = false;
        }
        "toggleMute" => s.muted = !s.muted,
        "toggleShuffle" => {
            let tail = s.tail();
            if !s.shuffle {
                let unsh = order_from(&slice(&s.queue, 0, s.len() - tail), s.index);
                let q = shuffled_upcoming(&s.shape(), seed);
                s.shuffle = true;
                s.unshuffled = Some(unsh);
                s.queue = q;
                s.autoplay_count = tail;
            } else {
                let order = s.unshuffled.clone().unwrap_or_default();
                let q = in_your_order(&s.shape(), &order);
                s.shuffle = false;
                s.unshuffled = None;
                s.queue = q;
                s.autoplay_count = tail;
            }
            s.settle();
        }
        "cycleRepeat" => {
            s.repeat = match s.repeat { Repeat::Off => Repeat::All, Repeat::All => Repeat::One, Repeat::One => Repeat::Off };
        }
        "hydrate" => {
            // Saved by a build whose shuffle picked songs at random: shuffle the upcoming songs once.
            if s.shuffle && s.unshuffled.is_none() {
                let tail = s.tail();
                let unsh = order_from(&slice(&s.queue, 0, s.len() - tail), s.index);
                let q = shuffled_upcoming(&s.shape(), seed);
                s.unshuffled = Some(unsh);
                s.queue = q;
            }
        }
        "upNext" => result = up_next(&s).unwrap_or(Value::Null),
        _ => {}
    }
    (s.to_value(), result)
}

fn add_to_queue(s: &mut State, args: &Value, seed: u32) -> Value {
    let tracks = args.get("tracks");
    let raw: Vec<Value> = match tracks {
        Some(Value::Array(a)) => a.clone(),
        Some(v) if !v.is_null() => vec![v.clone()],
        _ => vec![],
    };
    let play_next = args.get("playNext").and_then(|x| x.as_bool()).unwrap_or(false);
    let mut seen_in = HashSet::new();
    let list: Vec<Value> = raw.into_iter().filter(|t| seen_in.insert(id(t).to_string())).collect();
    if list.is_empty() {
        return json!(0);
    }
    if s.queue.is_empty() {
        s.queue = if s.shuffle {
            let mut q = vec![list[0].clone()];
            q.extend(seeded_shuffle(&list[1..], seed));
            q
        } else {
            list.clone()
        };
        s.unshuffled = if s.shuffle { Some(list.iter().map(|t| id(t).to_string()).collect()) } else { None };
        s.index = 0;
        s.playing = false;
        s.position = 0.0;
        s.autoplay_count = 0;
        s.settle();
        return json!(list.len());
    }
    let mut tail = s.tail();
    let queue = s.queue.clone();
    let index = s.index;
    let own_upcoming: HashSet<String> = slice(&queue, index + 1, queue.len() as i64 - tail).iter().map(|t| id(t).to_string()).collect();
    let add: Vec<Value> = if play_next { list.clone() } else { list.iter().filter(|t| !own_upcoming.contains(id(t))).cloned().collect() };
    if add.is_empty() {
        return json!(0);
    }
    let add_ids: HashSet<String> = add.iter().map(|t| id(t).to_string()).collect();
    let first_suggestion = queue.len() as i64 - tail;
    let mut adopted = 0;
    let mut q: Vec<Value> = Vec::new();
    for (j, t) in queue.iter().enumerate() {
        let j = j as i64;
        if j <= index || !add_ids.contains(id(t)) {
            q.push(t.clone());
            continue;
        }
        if j >= first_suggestion {
            adopted += 1;
        }
        // else: your upcoming copy, moving up with Play next
    }
    tail -= adopted;
    let at = if play_next { index + 1 } else { q.len() as i64 - tail };
    let mut order = s.unshuffled.clone();
    if s.shuffle {
        if let Some(unsh) = &s.unshuffled {
            // Play next also goes right after the song playing in your order; Add to queue takes no place there.
            let snap = s.shape();
            let base = from_playing(unsh, &snap);
            let pl = places_in(&base, &snap);
            let mut drop: HashSet<usize> = pl.spare.iter().copied().filter(|p| add_ids.contains(&base[*p])).collect();
            if play_next {
                for (k, p) in pl.at.iter().enumerate() {
                    if *p >= 0 && add_ids.contains(id(&queue[(index + 1) as usize + k])) {
                        drop.insert(*p as usize);
                    }
                }
            }
            let ids: Vec<String> = if play_next { add.iter().map(|t| id(t).to_string()).collect() } else { vec![] };
            order = Some(reorder(&base, &drop, &ids, 0));
        }
    }
    let mut nq = slice(&q, 0, at);
    nq.extend(add.iter().cloned());
    nq.extend(slice_from(&q, at));
    s.queue = nq;
    s.autoplay_count = tail;
    s.unshuffled = order;
    s.settle();
    if s.awaiting {
        s.index = at;
        s.playing = true;
        s.position = 0.0;
        s.error = None;
        s.awaiting = false;
        s.settle();
    }
    json!(add.len())
}

fn move_upcoming(s: &mut State, from: f64, to: f64) {
    let tail = s.tail();
    let first_suggestion = s.len() - tail;
    if from <= s.index as f64 || from >= s.len() as f64 {
        return;
    }
    let from = from as i64;
    let (lo, hi) = if from < first_suggestion { (s.index + 1, first_suggestion - 1) } else { (first_suggestion, s.len() - 1) };
    let at = (to.max(lo as f64)).min(hi as f64) as i64;
    if at == from {
        return;
    }
    let mut q = s.queue.clone();
    let moved = q.remove(from as usize);
    q.insert(at as usize, moved);
    let mut order = s.unshuffled.clone();
    if s.shuffle && from < first_suggestion {
        if let Some(o) = &s.unshuffled {
            let snap = s.shape();
            let base = from_playing(o, &snap);
            let pl = places_in(&base, &snap);
            let idv = id(&s.queue[from as usize]).to_string();
            let mut drop: HashSet<usize> = HashSet::new();
            let p0 = pl.at.get((from - s.index - 1) as usize).copied().unwrap_or(-1);
            if p0 >= 0 {
                drop.insert(p0 as usize);
            }
            for p in &pl.spare {
                if base[*p] == idv {
                    drop.insert(*p);
                }
            }
            let after = if at == s.index + 1 { 0 } else { pl.at.get(((if at < from { at - 1 } else { at }) - s.index - 1) as usize).copied().unwrap_or(-1) };
            order = Some(reorder(&base, &drop, if after >= 0 { std::slice::from_ref(&idv) } else { &[] }, after));
        }
    }
    s.queue = q;
    s.autoplay_count = tail;
    s.unshuffled = order;
    s.settle();
}

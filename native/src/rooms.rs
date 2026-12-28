//! The arithmetic and the checks of rooms (src/lib/roomSync.ts, and `fitQueue` of electron/rooms.ts): room codes, the clock offset,
//! where a room's song is, and the room's state read field by field from whatever the server sent. Golden-tested against the original.

use crate::jsutil::{js_trim, JS_S};
use crate::recs::num;
use regex::Regex;
use serde_json::{json, Map, Value};
use std::sync::OnceLock;

pub const DRIFT_MS: f64 = 1200.0;
pub const MAX_ROOM_QUEUE: usize = 100;
pub const QUEUE_BYTES: usize = 120_000;
const MAX_SAFE: f64 = 9_007_199_254_740_991.0;

fn code_ok(c: &str) -> bool {
    c.len() == 6 && c.bytes().all(|b| matches!(b, b'A'..=b'H' | b'J' | b'K' | b'M' | b'N' | b'P'..=b'Z' | b'2'..=b'9'))
}

pub fn room_code_in(text: &str) -> Option<String> {
    static LINK: OnceLock<Regex> = OnceLock::new();
    let link = LINK.get_or_init(|| Regex::new(r"(?i-u)^blutheist://room/([A-Za-z0-9-]+)/?$").unwrap());
    let t = js_trim(text);
    let picked = link.captures(t).map_or(t.to_string(), |c| c[1].to_string());
    static STRIP: OnceLock<Regex> = OnceLock::new();
    let strip = STRIP.get_or_init(|| Regex::new(&format!(r"[{JS_S}-]")).unwrap());
    let code = strip.replace_all(&picked, "").to_uppercase();
    if code_ok(&code) { Some(code) } else { None }
}

/// Server clock minus this one: the reading with the shortest round trip wins. `samples`: `[{sentAt, receivedAt, serverMs}]`.
pub fn clock_offset(samples: &[Value]) -> Option<f64> {
    let mut best: Option<(f64, f64, f64)> = None;
    for s in samples {
        let f = |k: &str| s.get(k).and_then(|x| x.as_f64());
        let (Some(sent), Some(recv), Some(server)) = (f("sentAt"), f("receivedAt"), f("serverMs")) else { continue };
        if recv < sent || !server.is_finite() {
            continue;
        }
        if best.map_or(true, |b| recv - sent < b.1 - b.0) {
            best = Some((sent, recv, server));
        }
    }
    best.map(|(sent, recv, server)| (server - (sent + recv) / 2.0 + 0.5).floor())
}

pub fn room_position(position_ms: f64, anchor_ms: f64, playing: bool, server_now: f64) -> (f64, f64) {
    if !playing {
        return (position_ms, 0.0);
    }
    let since = server_now - anchor_ms;
    if since < 0.0 { (position_ms, -since) } else { (position_ms + since, 0.0) }
}

fn text(v: Option<&Value>, max: usize) -> Option<String> {
    let s = v?.as_str()?;
    if s.encode_utf16().count() <= max { Some(s.to_string()) } else { None }
}
fn finite(v: Option<&Value>, min: f64, max: f64) -> Option<f64> {
    v?.as_f64().filter(|x| x.is_finite() && *x >= min && *x <= max)
}

/// A song as a room may carry it, or null.
pub fn room_track(v: &Value) -> Option<Value> {
    let t = v.as_object()?;
    let id = t.get("id")?.as_str()?;
    if !(id.len() == 11 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')) {
        return None;
    }
    let thumb = text(t.get("thumb"), 2000).unwrap_or_default();
    let duration = t.get("duration").and_then(|d| d.as_f64()).filter(|d| d.is_finite() && *d >= 0.0 && *d < 86_400.0).unwrap_or(0.0);
    let mut o = Map::new();
    o.insert("id".into(), json!(id));
    o.insert("title".into(), json!(text(t.get("title"), 300).filter(|x| !x.is_empty()).unwrap_or_else(|| "Unknown title".into())));
    o.insert("artist".into(), json!(text(t.get("artist"), 300).filter(|x| !x.is_empty()).unwrap_or_else(|| "Unknown artist".into())));
    o.insert("duration".into(), num(duration));
    o.insert("thumb".into(), json!(if thumb.starts_with("https://") { thumb } else { String::new() }));
    for (k, max) in [("album", 300), ("artistId", 100), ("albumId", 100)] {
        if let Some(x) = text(t.get(k), max).filter(|x| !x.is_empty()) {
            o.insert(k.into(), json!(x));
        }
    }
    if t.get("explicit").and_then(|x| x.as_bool()) == Some(true) {
        o.insert("explicit".into(), json!(true));
    }
    Some(Value::Object(o))
}

fn list(v: Option<&Value>) -> &[Value] {
    v.and_then(|x| x.as_array()).map(|a| a.as_slice()).unwrap_or(&[])
}

/// A room's state as the server sends it, checked field by field; null when it isn't one.
pub fn room_state(v: &Value) -> Option<Value> {
    let s = v.as_object()?;
    let id = text(s.get("id"), 64).filter(|x| !x.is_empty())?;
    let code = text(s.get("code"), 6).filter(|c| code_ok(c))?;
    let host_id = text(s.get("hostId"), 64).filter(|x| !x.is_empty())?;
    let position_ms = finite(s.get("positionMs"), 0.0, 86_400_000.0)?;
    let anchor_ms = finite(s.get("anchorMs"), 0.0, MAX_SAFE)?;
    let seq = finite(s.get("seq"), 0.0, MAX_SAFE)?;
    let queue: Vec<Value> = list(s.get("queue")).iter().filter_map(room_track).take(MAX_ROOM_QUEUE).collect();
    let activity: Vec<Value> = list(s.get("activity"))
        .iter()
        .filter_map(|a| {
            let at = finite(a.get("atMs"), 0.0, MAX_SAFE)?;
            let line = text(a.get("text"), 200).filter(|x| !x.is_empty())?;
            Some(json!({ "atMs": num(at), "text": line }))
        })
        .take(20)
        .collect();
    let members: Vec<Value> = list(s.get("members"))
        .iter()
        .filter_map(|m| {
            let user = text(m.get("userId"), 64).filter(|x| !x.is_empty())?;
            let name = text(m.get("name"), 40).filter(|x| !x.is_empty())?;
            let seen = finite(m.get("lastSeenMs"), 0.0, MAX_SAFE).unwrap_or(0.0);
            Some(json!({ "userId": user, "name": name, "lastSeenMs": num(seen) }))
        })
        .take(50)
        .collect();
    let track = match s.get("track") {
        None | Some(Value::Null) => Value::Null,
        Some(t) => room_track(t).unwrap_or(Value::Null),
    };
    Some(json!({
        "id": id, "code": code, "hostId": host_id,
        "hostOnly": s.get("hostOnly").and_then(|x| x.as_bool()) == Some(true),
        "track": track,
        "positionMs": num(position_ms), "anchorMs": num(anchor_ms),
        "playing": s.get("playing").and_then(|x| x.as_bool()) == Some(true),
        "queue": queue, "activity": activity, "members": members, "seq": num(seq),
    }))
}

/// The queue as the server takes it: room songs, as many as fit its limits (100 songs, 128 KB).
pub fn fit_queue(queue: &[Value]) -> Vec<Value> {
    let mut fit = Vec::new();
    let mut bytes = 2usize;
    for song in queue.iter().filter_map(room_track) {
        bytes += serde_json::to_string(&song).map(|s| s.len()).unwrap_or(0) + 1;
        if fit.len() >= MAX_ROOM_QUEUE || bytes > QUEUE_BYTES {
            break;
        }
        fit.push(song);
    }
    fit
}

pub fn op(name: &str, a: &Value) -> Option<Value> {
    let f = |k: &str| a.get(k).and_then(|x| x.as_f64()).unwrap_or(0.0);
    Some(match name {
        "roomCodeIn" => room_code_in(a["text"].as_str().unwrap_or("")).map_or(Value::Null, Value::String),
        "roomClockOffset" => clock_offset(a["samples"].as_array().map(|v| v.as_slice()).unwrap_or(&[])).map_or(Value::Null, num),
        "roomPosition" => {
            let (ms, starts) = room_position(f("positionMs"), f("anchorMs"), a["playing"].as_bool().unwrap_or(false), f("serverNow"));
            json!({ "ms": num(ms), "startsInMs": num(starts) })
        }
        "roomTrack" => room_track(&a["v"]).unwrap_or(Value::Null),
        "roomState" => room_state(&a["v"]).unwrap_or(Value::Null),
        "roomFitQueue" => Value::Array(fit_queue(a["queue"].as_array().map(|v| v.as_slice()).unwrap_or(&[]))),
        _ => return None,
    })
}

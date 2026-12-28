//! Reading Spotify's web pages and answers (electron/spotify-web.ts): playlist links, the embed page, the web player's query
//! answers, its script's secret and hashes, Canvas (protobuf) and the token's TOTP. Pure and golden-tested against the original.
//! A shape the original calls a `SpotifyFormatError` comes back as `{"error": "<message>"}`.

use crate::jsutil::{is_js_space, js_trim, JS_S};
use crate::recs::num;
use regex::Regex;
use serde_json::{json, Map, Value};
use sha1::{Digest, Sha1};
use std::sync::OnceLock;

type Res = Result<Value, String>;

fn obj(v: Option<&Value>) -> Option<&Map<String, Value>> {
    v.and_then(|x| x.as_object())
}
fn arr(v: Option<&Value>) -> &[Value] {
    v.and_then(|x| x.as_array()).map(|a| a.as_slice()).unwrap_or(&[])
}
/// A non-blank string, trimmed.
fn st(v: Option<&Value>) -> Option<String> {
    let t = v?.as_str()?;
    let t = js_trim(t);
    if t.is_empty() { None } else { Some(t.to_string()) }
}
fn nm(v: Option<&Value>) -> Option<f64> {
    v?.as_f64().filter(|x| x.is_finite())
}
/// `at(v, ...keys)`: objects only (not arrays), `undefined` for anything missing.
fn at<'a>(v: Option<&'a Value>, keys: &[&str]) -> Option<&'a Value> {
    let mut cur = v;
    for k in keys {
        cur = obj(cur)?.get(*k);
    }
    cur
}
fn nonnull(v: Option<&Value>) -> Option<&Value> {
    v.filter(|x| !x.is_null())
}
fn js_round(x: f64) -> f64 {
    (x + 0.5).floor()
}

fn id22(s: &str) -> bool {
    s.len() == 22 && s.bytes().all(|b| b.is_ascii_alphanumeric())
}

/// The playlist id in a Spotify link or URI, or null.
pub fn playlist_id(input: &str) -> Option<String> {
    let text = js_trim(input);
    static URI: OnceLock<Regex> = OnceLock::new();
    let uri = URI.get_or_init(|| Regex::new(&format!(r"^spotify:(?:user:[^:{JS_S}]+:)?playlist:([A-Za-z0-9]{{22}})$")).unwrap());
    if let Some(c) = uri.captures(text) {
        return Some(c[1].to_string());
    }
    let url = url::Url::parse(text).ok()?;
    if !matches!(url.scheme(), "http" | "https") {
        return None;
    }
    let host = url.host_str()?.to_lowercase();
    if !(host == "spotify.com" || host.ends_with(".spotify.com")) {
        return None;
    }
    let parts: Vec<&str> = url.path().split('/').filter(|p| !p.is_empty()).collect();
    let i = parts.iter().position(|p| *p == "playlist")?;
    let id = parts.get(i + 1)?;
    if id22(id) { Some(id.to_string()) } else { None }
}

pub fn is_short_link(input: &str) -> bool {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(r"^https://spotify\.link/[A-Za-z0-9]{6,20}/?$").unwrap()).is_match(js_trim(input))
}

fn https_url(v: Option<&Value>) -> Option<String> {
    st(at(v, &["url"])).filter(|u| u.starts_with("https://"))
}
/// The widest image (the later one on a tie).
fn largest(sources: Option<&Value>) -> Option<String> {
    let mut best: Option<(String, f64)> = None;
    for s in arr(sources) {
        let w = nm(at(Some(s), &["width"])).unwrap_or(0.0);
        if let Some(u) = https_url(Some(s)) {
            if best.as_ref().map_or(true, |b| w >= b.1) {
                best = Some((u, w));
            }
        }
    }
    best.map(|b| b.0)
}
/// The smallest image at least `min` wide, else the widest.
fn sized(sources: Option<&Value>) -> Option<String> {
    let mut list: Vec<(String, f64)> = arr(sources)
        .iter()
        .filter_map(|s| https_url(Some(s)).map(|u| (u, nm(at(Some(s), &["width"])).unwrap_or(0.0))))
        .collect();
    list.sort_by(|a, b| a.1.partial_cmp(&b.1).unwrap_or(std::cmp::Ordering::Equal));
    list.iter().find(|s| s.1 >= 300.0).or(list.last()).map(|s| s.0.clone())
}
fn track_id(uri: Option<&Value>) -> Option<String> {
    let t = st(uri)?;
    let rest = t.strip_prefix("spotify:track:")?;
    if id22(rest) { Some(rest.to_string()) } else { None }
}
fn seconds(ms: Option<&Value>) -> Value {
    match nm(ms) {
        Some(n) if n > 0.0 && n < 86_400_000.0 => num(js_round(n / 1000.0)),
        _ => json!(0),
    }
}
fn put(m: &mut Map<String, Value>, k: &str, v: Option<String>) {
    if let Some(v) = v {
        m.insert(k.into(), json!(v));
    }
}

fn song_of(data: Option<&Value>, uri: Option<&Value>) -> Option<Value> {
    let title = st(at(data, &["name"]))?;
    let spotify_id = track_id(uri).or_else(|| track_id(at(data, &["uri"])))?;
    let artist = arr(at(data, &["artists", "items"])).iter().filter_map(|a| st(at(Some(a), &["profile", "name"]))).collect::<Vec<_>>().join(", ");
    let album = obj(at(data, &["albumOfTrack"]));
    let mut m = Map::new();
    m.insert("spotifyId".into(), json!(spotify_id));
    m.insert("title".into(), json!(title));
    m.insert("artist".into(), json!(artist));
    put(&mut m, "album", st(album.and_then(|a| a.get("name"))));
    let dur = nonnull(at(data, &["trackDuration", "totalMilliseconds"])).or_else(|| at(data, &["duration", "totalMilliseconds"]));
    m.insert("duration".into(), seconds(dur));
    let cover = album.and_then(|a| a.get("coverArt")).and_then(|c| obj(Some(c))).and_then(|c| c.get("sources"));
    put(&mut m, "thumb", sized(cover));
    if at(data, &["contentRating", "label"]).and_then(|x| x.as_str()) == Some("EXPLICIT") {
        m.insert("explicit".into(), json!(true));
    }
    Some(Value::Object(m))
}

pub fn parse_embed_page(html: &str) -> Res {
    static R: OnceLock<Regex> = OnceLock::new();
    let re = R.get_or_init(|| Regex::new(r#"<script id="__NEXT_DATA__" type="application/json">([\s\S]*?)</script>"#).unwrap());
    let data = re.captures(html).map(|c| c[1].to_string()).ok_or("The Spotify page had no playlist data")?;
    let root: Value = serde_json::from_str(&data).map_err(|_| "The Spotify page's playlist data didn't read")?;
    let state = at(Some(&root), &["props", "pageProps", "state"]);
    let entity = obj(at(state, &["data", "entity"])).ok_or("That playlist is private or no longer exists")?;
    let mut songs = Vec::new();
    for t in arr(entity.get("trackList")) {
        let (Some(title), Some(id)) = (st(at(Some(t), &["title"])), track_id(at(Some(t), &["uri"]))) else { continue };
        let mut m = Map::new();
        m.insert("spotifyId".into(), json!(id));
        m.insert("title".into(), json!(title));
        m.insert("artist".into(), json!(st(at(Some(t), &["subtitle"])).unwrap_or_default()));
        m.insert("duration".into(), seconds(at(Some(t), &["duration"])));
        if at(Some(t), &["isExplicit"]).and_then(|x| x.as_bool()) == Some(true) {
            m.insert("explicit".into(), json!(true));
        }
        songs.push(Value::Object(m));
    }
    let mut out = Map::new();
    out.insert("name".into(), json!(st(entity.get("name")).or_else(|| st(entity.get("title"))).unwrap_or_else(|| "Spotify playlist".into())));
    put(&mut out, "owner", st(entity.get("subtitle")));
    put(&mut out, "thumb", largest(at(Some(&Value::Object(entity.clone())), &["coverArt", "sources"])));
    let n = songs.len();
    out.insert("songs".into(), Value::Array(songs));
    out.insert("total".into(), json!(n));
    out.insert("token".into(), st(at(state, &["settings", "session", "accessToken"])).map_or(Value::Null, Value::String));
    Ok(Value::Object(out))
}

pub fn parse_playlist_page(j: &Value) -> Res {
    let p = obj(at(Some(j), &["data", "playlistV2"]));
    let content = p.and_then(|p| obj(p.get("content")));
    let (Some(p), Some(content)) = (p, content) else { return Err("Spotify's playlist answer didn't read".into()) };
    let pv = Value::Object(p.clone());
    let mut songs = Vec::new();
    for item in arr(content.get("items")) {
        let data = at(Some(item), &["itemV2", "data"]);
        if at(data, &["__typename"]).and_then(|x| x.as_str()) == Some("Track") {
            if let Some(s) = song_of(data, at(data, &["uri"])) {
                songs.push(s);
            }
        }
    }
    let mut out = Map::new();
    out.insert("name".into(), json!(st(p.get("name")).unwrap_or_else(|| "Spotify playlist".into())));
    put(&mut out, "owner", st(at(Some(&pv), &["ownerV2", "data", "name"])));
    let first = arr(at(Some(&pv), &["images", "items"])).first();
    put(&mut out, "thumb", largest(at(first, &["sources"])));
    let total = nm(content.get("totalCount")).map_or(songs.len() as f64, |x| x);
    out.insert("songs".into(), Value::Array(songs));
    out.insert("total".into(), num(total));
    Ok(Value::Object(out))
}

pub fn parse_liked_page(j: &Value) -> Res {
    let tracks = obj(at(Some(j), &["data", "me", "library", "tracks"])).ok_or("Spotify's liked songs answer didn't read")?;
    let mut songs = Vec::new();
    for item in arr(tracks.get("items")) {
        let w = at(Some(item), &["track"]);
        if let Some(s) = song_of(at(w, &["data"]), at(w, &["_uri"])) {
            songs.push(s);
        }
    }
    let total = nm(tracks.get("totalCount")).unwrap_or(songs.len() as f64);
    Ok(json!({ "name": "Liked Songs", "songs": songs, "total": num(total) }))
}

pub fn parse_library_page(j: &Value) -> Res {
    let lib = obj(at(Some(j), &["data", "me", "libraryV3"])).ok_or("Spotify's library answer didn't read")?;
    let items = arr(lib.get("items"));
    let mut lists = Vec::new();
    for entry in items {
        let w = obj(at(Some(entry), &["item"]));
        let data = w.and_then(|w| obj(w.get("data")));
        let id = st(w.and_then(|w| w.get("_uri"))).and_then(|u| u.strip_prefix("spotify:playlist:").filter(|r| id22(r)).map(str::to_string));
        let name = st(data.and_then(|d| d.get("name")));
        let (Some(data), Some(id), Some(name)) = (data, id, name) else { continue };
        if data.get("__typename").and_then(|x| x.as_str()) != Some("Playlist") {
            continue;
        }
        let dv = Value::Object(data.clone());
        let mut m = Map::new();
        m.insert("id".into(), json!(id));
        m.insert("name".into(), json!(name));
        put(&mut m, "owner", st(at(Some(&dv), &["ownerV2", "data", "name"])));
        let first = arr(at(Some(&dv), &["images", "items"])).first();
        put(&mut m, "thumb", largest(at(first, &["sources"])));
        lists.push(Value::Object(m));
    }
    let total = nm(lib.get("totalCount")).unwrap_or(items.len() as f64);
    Ok(json!({ "playlists": lists, "total": num(total), "read": items.len() }))
}

pub fn parse_profile_name(j: &Value) -> Res {
    let p = obj(at(Some(j), &["data", "me", "profile"])).ok_or("Spotify's profile answer didn't read")?;
    Ok(json!(st(p.get("name")).or_else(|| st(p.get("username"))).unwrap_or_else(|| "Spotify".into())))
}

/* ------------------------------------------------- the web player's own values */

pub fn player_script_url(html: &str) -> Option<String> {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new(r"https://open\.spotifycdn\.com/cdn/build/web-player/web-player\.[0-9a-f]+\.js").unwrap()).find(html).map(|m| m.as_str().to_string())
}

fn unescape_js(body: &str) -> String {
    static R: OnceLock<Regex> = OnceLock::new();
    let re = R.get_or_init(|| Regex::new(r"\\(u\{[0-9a-fA-F]+\}|u[0-9a-fA-F]{4}|x[0-9a-fA-F]{2}|[\s\S])").unwrap());
    re.replace_all(body, |c: &regex::Captures| {
        let esc = &c[1];
        let first = esc.chars().next().unwrap();
        if first == 'u' && esc.len() > 1 {
            let hex: String = esc.chars().filter(|x| !matches!(x, 'u' | '{' | '}')).collect();
            return u32::from_str_radix(&hex, 16).ok().and_then(char::from_u32).map_or("\u{FFFD}".to_string(), |ch| ch.to_string());
        }
        if first == 'x' && esc.len() == 3 {
            return char::from_u32(u32::from_str_radix(&esc[1..], 16).unwrap()).unwrap().to_string();
        }
        match esc {
            "n" => "\n".into(),
            "r" => "\r".into(),
            "t" => "\t".into(),
            "b" => "\u{8}".into(),
            "f" => "\u{c}".into(),
            "v" => "\u{b}".into(),
            "0" => "\0".into(),
            other => other.to_string(),
        }
    })
    .into_owned()
}

/// The newest token secret the script declares, or null.
pub fn player_secret(script: &str) -> Value {
    // Linear-time `regex`, one alternative per quote: a backtracking engine gives up with an error part-way through
    // the 4 MB script, and its iterator then repeats that error for ever ("Connecting…" never ended).
    static R: OnceLock<Regex> = OnceLock::new();
    let re = R.get_or_init(|| {
        Regex::new(r#"\{secret:(?:'((?:\\[^\n\r\u{2028}\u{2029}]|[^'\\\n\r\u{2028}\u{2029}])*)'|"((?:\\[^\n\r\u{2028}\u{2029}]|[^"\\\n\r\u{2028}\u{2029}])*)"),version:([0-9]+)\}"#).unwrap()
    });
    let mut best: Option<(f64, String)> = None;
    for m in re.captures_iter(script) {
        let v: f64 = m[3].parse().unwrap_or(f64::NAN);
        let secret = unescape_js(m.get(1).or_else(|| m.get(2)).map_or("", |g| g.as_str()));
        if best.as_ref().map_or(true, |b| v > b.0) {
            best = Some((v, secret));
        }
    }
    best.map_or(Value::Null, |(v, s)| json!({ "version": num(v), "secret": s }))
}

pub fn query_hash(script: &str, operation: &str) -> Option<String> {
    let pat = format!(r#"["']{}["']\s*,\s*["']query["']\s*,\s*["']([0-9a-f]{{64}})["']"#, regex::escape(operation));
    let pat = pat.replace(r"\s", &format!("[{JS_S}]"));
    Regex::new(&pat).ok()?.captures(script).map(|c| c[1].to_string())
}

/* ----------------------------------------------------------------- canvas */

pub fn parse_track_search(j: &Value) -> Value {
    let mut out = Vec::new();
    for item in arr(at(Some(j), &["data", "searchV2", "tracksV2", "items"])) {
        let d = at(Some(item), &["item", "data"]);
        let (Some(uri), Some(name)) = (st(at(d, &["uri"])), st(at(d, &["name"]))) else { continue };
        if !uri.starts_with("spotify:track:") {
            continue;
        }
        let artists: Vec<String> = arr(at(d, &["artists", "items"])).iter().filter_map(|a| st(at(Some(a), &["profile", "name"]))).collect();
        out.push(json!({ "uri": uri, "name": name, "artists": artists, "album": st(at(d, &["albumOfTrack", "name"])).unwrap_or_default() }));
    }
    Value::Array(out)
}

fn canvas_video(url: Option<&str>) -> Option<String> {
    let u = url?;
    static R: OnceLock<Regex> = OnceLock::new();
    let re = R.get_or_init(|| Regex::new(r"(?i)\.mp4(?:[?#]|\z)").unwrap());
    if u.starts_with("https://") && re.is_match(u) { Some(u.to_string()) } else { None }
}

pub fn parse_canvas_answer(j: &Value) -> Option<String> {
    canvas_video(st(at(Some(j), &["data", "trackUnion", "canvas", "url"])).as_deref())
}

fn varint(mut n: usize) -> Vec<u8> {
    let mut out = Vec::new();
    while n > 0x7f {
        out.push(((n & 0x7f) | 0x80) as u8);
        n >>= 7;
    }
    out.push(n as u8);
    out
}
fn field1(bytes: &[u8]) -> Vec<u8> {
    let mut v = vec![0x0a];
    v.extend(varint(bytes.len()));
    v.extend_from_slice(bytes);
    v
}
pub fn canvaz_request(track_uri: &str) -> Vec<u8> {
    field1(&field1(track_uri.as_bytes()))
}

enum Field<'a> {
    Int,
    Bytes(&'a [u8]),
}
/// A protobuf message's fields up to the first problem: (fields read, whether the read ended in an error).
fn proto_fields(bytes: &[u8]) -> (Vec<(u64, Field<'_>)>, bool) {
    let mut i = 0usize;
    let mut out = Vec::new();
    macro_rules! read {
        () => {{
            let mut n = 0f64;
            let mut shift = 0u32;
            loop {
                if i >= bytes.len() || shift > 49 {
                    return (out, true);
                }
                let b = bytes[i];
                i += 1;
                n += ((b & 0x7f) as f64) * 2f64.powi(shift as i32);
                if b < 0x80 {
                    break n;
                }
                shift += 7;
            }
        }};
    }
    while i < bytes.len() {
        let tag = read!();
        let wire = (tag % 8.0) as u32;
        let fnum = (tag / 8.0).floor() as u64;
        match wire {
            0 => {
                // the value is skipped: no reader needs a number, only that the field is there
                let _ = read!();
                out.push((fnum, Field::Int));
            }
            2 => {
                let len = read!() as usize;
                if i + len > bytes.len() {
                    return (out, true);
                }
                out.push((fnum, Field::Bytes(&bytes[i..i + len])));
                i += len;
            }
            1 => i += 8,
            5 => i += 4,
            _ => return (out, true),
        }
    }
    (out, false)
}

fn text(f: &Field) -> Option<String> {
    match f {
        Field::Int => None,
        Field::Bytes(b) => Some(String::from_utf8_lossy(b).into_owned()),
    }
}

pub fn canvaz_clip(bytes: &[u8], track_uri: &str) -> Option<String> {
    let mut hits: Vec<(String, Option<String>)> = Vec::new();
    let (outer, _outer_err) = proto_fields(bytes);
    'all: for (n, canvas) in &outer {
        let Field::Bytes(cb) = canvas else { continue };
        if *n != 1 {
            continue;
        }
        let (inner, inner_err) = proto_fields(cb);
        if inner_err {
            break 'all; // the original's exception ends the whole read; what was read stands
        }
        let (mut url, mut track): (Option<String>, Option<String>) = (None, None);
        for (f, v) in &inner {
            if *f == 2 { url = text(v) } else if *f == 5 { track = text(v) }
        }
        if let Some(u) = url.filter(|u| !u.is_empty()) {
            hits.push((u, track));
        }
    }
    let chosen = hits.iter().find(|h| h.1.as_deref() == Some(track_uri)).or(hits.first()).map(|h| h.0.clone());
    let url = chosen.or_else(|| {
        static R: OnceLock<Regex> = OnceLock::new();
        let re = R.get_or_init(|| Regex::new(&format!(r#"https://[^"'{JS_S}\x00-\x1F]+\.cnvs\.mp4"#)).unwrap());
        let latin1: String = bytes.iter().map(|b| *b as char).collect();
        re.find(&latin1).map(|m| m.as_str().to_string())
    });
    canvas_video(url.as_deref())
}

/* ------------------------------------------------------------------- totp */

fn hmac_sha1(key: &[u8], msg: &[u8]) -> [u8; 20] {
    let mut k = if key.len() > 64 { Sha1::digest(key).to_vec() } else { key.to_vec() };
    k.resize(64, 0);
    let mut inner = Sha1::new();
    inner.update(k.iter().map(|b| b ^ 0x36).collect::<Vec<_>>());
    inner.update(msg);
    let ih = inner.finalize();
    let mut outer = Sha1::new();
    outer.update(k.iter().map(|b| b ^ 0x5c).collect::<Vec<_>>());
    outer.update(ih);
    outer.finalize().into()
}

pub fn hotp(key: &[u8], counter: u64) -> String {
    let h = hmac_sha1(key, &counter.to_be_bytes());
    let o = (h[19] & 0x0f) as usize;
    let code = (((h[o] & 0x7f) as u32) << 24) | ((h[o + 1] as u32) << 16) | ((h[o + 2] as u32) << 8) | h[o + 3] as u32;
    format!("{:06}", code % 1_000_000)
}

/// The web player's token code: thirty-second steps, keyed by the secret's character codes XORed with their index.
pub fn player_totp(secret: &str, epoch_ms: f64) -> String {
    let joined: String = secret
        .chars()
        .enumerate()
        .map(|(i, c)| {
            let mut u = [0u16; 2];
            let unit = c.encode_utf16(&mut u)[0] as u32; // charCodeAt(0)
            (unit ^ ((i as u32 % 33) + 9)).to_string()
        })
        .collect();
    hotp(joined.as_bytes(), (epoch_ms / 30_000.0).floor() as u64)
}

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}
fn unhex(s: &str) -> Vec<u8> {
    (0..s.len() / 2).filter_map(|i| u8::from_str_radix(&s[2 * i..2 * i + 2], 16).ok()).collect()
}

fn wrap(r: Res) -> Value {
    r.unwrap_or_else(|e| json!({ "error": e }))
}
fn or_null(o: Option<String>) -> Value {
    o.map_or(Value::Null, Value::String)
}

pub fn op(name: &str, a: &Value) -> Option<Value> {
    let s = |k: &str| a.get(k).and_then(|x| x.as_str()).unwrap_or("");
    Some(match name {
        "spotPlaylistId" => or_null(playlist_id(s("input"))),
        "spotIsShortLink" => json!(is_short_link(s("input"))),
        "spotParseEmbed" => wrap(parse_embed_page(s("html"))),
        "spotParsePlaylist" => wrap(parse_playlist_page(&a["json"])),
        "spotParseLiked" => wrap(parse_liked_page(&a["json"])),
        "spotParseLibrary" => wrap(parse_library_page(&a["json"])),
        "spotParseProfile" => wrap(parse_profile_name(&a["json"])),
        "spotPlayerScriptUrl" => or_null(player_script_url(s("html"))),
        "spotPlayerSecret" => player_secret(s("script")),
        "spotQueryHash" => or_null(query_hash(s("script"), s("operation"))),
        "spotParseTrackSearch" => parse_track_search(&a["json"]),
        "spotParseCanvas" => or_null(parse_canvas_answer(&a["json"])),
        "spotCanvazRequest" => json!(hex(&canvaz_request(s("trackUri")))),
        "spotCanvazClip" => or_null(canvaz_clip(&unhex(s("hex")), s("trackUri"))),
        "spotTotp" => json!(player_totp(s("secret"), a.get("epochMs").and_then(|x| x.as_f64()).unwrap_or(0.0))),
        _ => return None,
    })
}
#[allow(dead_code)]
fn _u() { let _ = is_js_space; }

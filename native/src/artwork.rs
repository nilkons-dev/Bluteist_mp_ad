//! Thumbnail quality, ported from electron/artwork.ts: every cover resolves to its original quality.
use fancy_regex::{Captures, Regex};
use serde_json::Value;
use std::sync::OnceLock;

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new($pat).unwrap())
        }
    };
}
re!(sparse, r"150x150|50x50");
re!(ytimg, r"(?i)^(https?://i\.ytimg\.com/vi/[^/?#]+/)(default|mqdefault|hqdefault|sddefault|hq720)(?:\.jpg)?(?:\?.*)?$");
re!(s_size, r"=s[0-9]+");
re!(w_h, r"=w[0-9]+(-c)?-h[0-9]+");
re!(path_wh, r"(?i)/w[0-9]+(-c)?-h[0-9]+((?:-[a-z0-9]+)*)/");
re!(legacy_default, r"(?i)/default\.jpg(?:\?.*)?$");

fn js_number(v: &Value) -> f64 {
    match v {
        Value::Number(n) => n.as_f64().unwrap_or(f64::NAN),
        Value::String(s) => {
            let t = s.trim();
            if t.is_empty() { 0.0 } else { t.parse::<f64>().unwrap_or(f64::NAN) }
        }
        Value::Null => 0.0,
        Value::Bool(b) => *b as i32 as f64,
        _ => f64::NAN,
    }
}

/// Largest-area entry wins; entries without dimensions never beat a measured one.
pub fn largest_thumb_url(thumbnails: &Value) -> String {
    let Some(arr) = thumbnails.as_array() else { return String::new() };
    let Some(mut best) = arr.last() else { return String::new() };
    let mut best_area = -1.0f64;
    for t in arr {
        let norm = |x: f64| if x.is_nan() || x == 0.0 { 0.0 } else { x };
        let (w, h) = (norm(js_number(&t["width"])), norm(js_number(&t["height"])));
        let area = if w > 0.0 && h > 0.0 { w * h } else { -1.0 };
        if area > best_area {
            best_area = area;
            best = t;
        }
    }
    best["url"].as_str().unwrap_or("").to_string()
}

pub fn upgrade_thumb(url: &str, target: u32) -> String {
    let mut out = url.trim().to_string();
    if out.is_empty() {
        return String::new();
    }
    out = sparse().replace_all(&out, "500x500").into_owned();
    out = ytimg()
        .replace_all(&out, |c: &Captures| {
            let name = &c[2];
            let lower = name.to_lowercase();
            let pick = if lower == "default" || lower == "mqdefault" { "hqdefault".to_string() } else { lower };
            format!("{}{}.jpg", &c[1], pick)
        })
        .into_owned();
    out = s_size().replace_all(&out, format!("=s{target}").as_str()).into_owned();
    out = w_h()
        .replace_all(&out, |c: &Captures| format!("=w{target}{}-h{target}", c.get(1).map_or("", |m| m.as_str())))
        .into_owned();
    out = path_wh()
        .replace_all(&out, |c: &Captures| format!("/w{target}{}-h{target}{}/", c.get(1).map_or("", |m| m.as_str()), c.get(2).map_or("", |m| m.as_str())))
        .into_owned();
    out = legacy_default().replace_all(&out, "/hqdefault.jpg").into_owned();
    out
}

pub fn best_thumb_url(thumbnails: &Value) -> String {
    upgrade_thumb(&largest_thumb_url(thumbnails), 544)
}

/* src/lib/artwork.ts: the renderer's cover rules. Its replacements after the scheme gate and the Spotify swap are those of
 * [upgrade_thumb] above (golden_artwork.rs checks that). */

re!(url_ok, r"(?i)^(https?://|data:image/|blob:|localart:)");
re!(spotify_image, r"(?i)^(https://(?:i\.scdn\.co|image-cdn-[a-z]{2}\.spotifycdn\.com)/image/)([0-9a-f]{16})([0-9a-f]+)([^\n\r\u{2028}\u{2029}]*)$");
re!(spotify_mosaic, r"(?i)^(https://mosaic\.scdn\.co/)(?:60|120|300)(/)");
re!(google_host, r"^https?://[^/?#]*googleusercontent\.com/");

pub fn artwork_url_ok(url: &str) -> bool {
    url_ok().is_match(url).unwrap_or(false)
}

pub fn spotify_hi_res(url: &str, include_playlists: bool) -> String {
    if let Ok(Some(m)) = spotify_image().captures(url) {
        let to = match m[2].to_ascii_lowercase().as_str() {
            "ab67616d00004851" | "ab67616d00001e02" => Some("ab67616d0000b273"),
            "ab6761610000f178" | "ab67616100005174" => Some("ab6761610000e5eb"),
            "ab67706c0000da84" | "ab67706c00001e02" | "ab67706c00004851" if include_playlists => Some("ab67706c0000bebb"),
            _ => None,
        };
        return to.map_or_else(|| url.to_string(), |t| format!("{}{}{}{}", &m[1], t, &m[3], &m[4]));
    }
    spotify_mosaic().replace(url, "${1}640${2}").into_owned()
}

pub fn upgrade_artwork(url: &str, target: u32) -> String {
    let out = crate::jsutil::js_trim(url);
    if out.is_empty() || !artwork_url_ok(&out) {
        return String::new();
    }
    upgrade_thumb(&spotify_hi_res(&out, false), target)
}

/// Full-frame rendition for artist-photo headers.
pub fn wide_artwork(url: &str) -> String {
    let out = upgrade_artwork(url, 544);
    if google_host().is_match(&out).unwrap_or(false) {
        if let Some(i) = out.find('=') {
            // JS `/=.*$/` stops at line ends; a URL has none
            return format!("{}=w1200", &out[..i]);
        }
    }
    out
}

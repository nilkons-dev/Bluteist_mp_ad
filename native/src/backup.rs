//! Backup document transforms (electron/backup-transfer.ts and the validation half of electron/backup.ts). The renderer's stores
//! persist as `{state, version}` envelopes while a backup carries portable shapes (a settings map, a searches array); these unwrap on
//! the way out and re-wrap on the way in. Pure; golden-tested against the original. A thrown `Error` there is `{"error": msg}` here.

use crate::jsutil::js_trim;
use serde_json::{json, Map, Value};

pub const BACKUP_VERSION: f64 = 1.0;

const DEVICE_LOCAL: [&str; 8] = ["downloadDir", "localMusicFolder", "audioSinkId", "lyricsOffset", "closeToTray", "discordEnabled", "discordAppId", "discordShowPaused"];
const SETTINGS_KEYS: [&str; 35] = [
    "downloadDir", "downloadQuality", "exportDownloads", "streamingQuality", "crossfadeSeconds", "smartFade", "skipSilence", "autoplay", "playbackSpeed", "reduceAnimation", "introSound", "reduceDynamicBlur", "liquidGlass", "fullBleedArtwork", "legacyMeshGradient", "animatedCanvas", "syncedLyrics", "blurUnfocusedLyrics", "romanizeLyrics", "localMusicFolder", "filterNonMusicAudio", "dontRepeatSuggestions", "hideVolumeBar", "closeToTray", "discordEnabled", "discordAppId", "discordShowPaused", "eqEnabled", "eqGains", "eqPresets", "eqAutoHeadroom", "audioSinkId", "lyricsOffset", "loudnessLevel", "matchLanguage",
];
const MATCH_LANGUAGES: [&str; 6] = ["telugu", "tamil", "hindi", "kannada", "malayalam", "english"];

fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

pub fn match_language_ok(v: &Value) -> bool {
    matches!(v.as_str(), Some(s) if s.is_empty() || MATCH_LANGUAGES.contains(&s))
}
pub fn eq_gains_ok(v: &Value) -> bool {
    v.as_array().map_or(false, |a| a.len() == 10 && a.iter().all(|g| g.as_f64().map_or(false, |x| x.is_finite() && (-12.0..=12.0).contains(&x))))
}
pub fn eq_presets_ok(v: &Value) -> bool {
    v.as_array().map_or(false, |a| {
        a.len() <= 20
            && a.iter().all(|p| {
                let Some(o) = p.as_object() else { return false }; // arrays have no name either
                o.get("name").and_then(|n| n.as_str()).map_or(false, |n| !js_trim(n).is_empty() && utf16_len(n) <= 40) && eq_gains_ok(o.get("gains").unwrap_or(&Value::Null))
            })
    })
}

/// Inner state of a persisted store: unwraps the envelope, or passes a bare map through.
fn state_of(payload: &Value) -> Map<String, Value> {
    match payload.as_object() {
        Some(o) => match o.get("state").and_then(|s| s.as_object()) {
            Some(s) => s.clone(),
            None => o.clone(),
        },
        None => Map::new(),
    }
}

pub fn envelope(state: Map<String, Value>) -> Value {
    json!({ "state": state, "version": 0 })
}

/// A whole-store section (library, player) as an envelope, or the document's "malformed section" error.
pub fn store_envelope_from_backup(raw: &Value, name: &str) -> Result<Value, String> {
    let bad = || format!("That doesn't look like a Blutheist backup (malformed {name} section)");
    let o = raw.as_object().ok_or_else(bad)?;
    let state = o.get("state").filter(|s| s.is_object()).ok_or_else(bad)?;
    let version = o.get("version").and_then(|v| v.as_f64()).filter(|v| v.is_finite()).ok_or_else(bad)?;
    Ok(json!({ "state": state, "version": crate::recs::num(version) }))
}

pub fn settings_to_backup(env: &Value) -> Value {
    let state = state_of(env);
    let mut out = Map::new();
    for k in SETTINGS_KEYS {
        if DEVICE_LOCAL.contains(&k) {
            continue;
        }
        if let Some(v) = state.get(k) {
            out.insert(k.to_string(), v.clone());
        }
    }
    Value::Object(out)
}

pub fn settings_from_backup(incoming: &Value, current_env: &Value) -> Map<String, Value> {
    let inc = state_of(incoming);
    let cur = state_of(current_env);
    let mut next = Map::new();
    for k in SETTINGS_KEYS {
        if DEVICE_LOCAL.contains(&k) {
            if let Some(v) = cur.get(k) {
                next.insert(k.to_string(), v.clone());
            }
            continue;
        }
        let Some(v) = inc.get(k) else { continue };
        let ok = match k {
            "eqGains" => eq_gains_ok(v),
            "eqPresets" => eq_presets_ok(v),
            "loudnessLevel" => matches!(v.as_str(), Some("off" | "quiet" | "normal" | "loud")),
            "matchLanguage" => match_language_ok(v),
            _ => true,
        };
        if ok {
            next.insert(k.to_string(), v.clone());
        }
    }
    next
}

pub fn searches_to_backup(env: &Value) -> Value {
    let st = state_of(env);
    let Some(a) = st.get("searches").and_then(|s| s.as_array()) else { return json!([]) };
    Value::Array(a.iter().filter(|q| q.as_str().map_or(false, |s| !js_trim(s).is_empty())).take(50).cloned().collect())
}

pub fn searches_from_backup(raw: &Value) -> Value {
    let list: Option<Vec<Value>> = match raw.as_array() {
        Some(a) => Some(a.clone()),
        None => state_of(raw).get("searches").and_then(|s| s.as_array()).cloned(),
    };
    Value::Array(list.unwrap_or_default().into_iter().filter(|q| q.is_string()).take(50).collect())
}

/// Everything a restore will write, or the first error the original would throw (checked in its order).
/// `{error}` | `{settings, library?, player?, recentSearches?, listening?: [...], months}`.
pub fn prepare_import(doc: &Value, current_settings: &Value) -> Value {
    let Some(o) = doc.as_object() else { return json!({ "error": "That doesn't look like a Blutheist backup" }) };
    if o.get("app").and_then(|x| x.as_str()) != Some("bytune") {
        return json!({ "error": "That backup is from another app" });
    }
    match o.get("version").and_then(|v| v.as_f64()) {
        Some(v) if v <= BACKUP_VERSION => {}
        _ => return json!({ "error": "That backup was written by a newer version of Blutheist" }),
    }
    let present = |k: &str| o.get(k).filter(|v| !v.is_null());
    let library = match present("library").map(|v| store_envelope_from_backup(v, "library")).transpose() {
        Ok(v) => v,
        Err(e) => return json!({ "error": e }),
    };
    let player = match present("player").map(|v| store_envelope_from_backup(v, "player")).transpose() {
        Ok(v) => v,
        Err(e) => return json!({ "error": e }),
    };
    let mut out = Map::new();
    out.insert("settings".into(), envelope(settings_from_backup(o.get("settings").unwrap_or(&Value::Null), current_settings)));
    if let Some(l) = library { out.insert("library".into(), l); }
    if let Some(p) = player { out.insert("player".into(), p); }
    if let Some(r) = present("recentSearches") {
        out.insert("recentSearches".into(), envelope(Map::from_iter([("searches".to_string(), searches_from_backup(r))])));
    }
    let mut months = 0;
    if let Some(l) = o.get("listening").and_then(|l| l.as_array()) {
        let buckets: Vec<Value> = l.iter().filter(|b| b.get("month").map_or(false, |m| m.is_string()) && b.is_object()).take(36).cloned().collect();
        months = buckets.len();
        out.insert("listening".into(), Value::Array(buckets));
    }
    out.insert("months".into(), json!(months));
    Value::Object(out)
}

pub fn op(name: &str, a: &Value) -> Option<Value> {
    Some(match name {
        "backupSettingsTo" => settings_to_backup(&a["env"]),
        "backupSettingsFrom" => Value::Object(settings_from_backup(&a["incoming"], &a["current"])),
        "backupSearchesTo" => searches_to_backup(&a["env"]),
        "backupSearchesFrom" => searches_from_backup(&a["raw"]),
        "backupStoreEnvelope" => store_envelope_from_backup(&a["raw"], a["name"].as_str().unwrap_or("")).unwrap_or_else(|e| json!({ "error": e })),
        "backupPrepare" => prepare_import(&a["doc"], &a["current"]),
        "backupEqGainsOk" => json!(eq_gains_ok(&a["v"])),
        "backupEqPresetsOk" => json!(eq_presets_ok(&a["v"])),
        _ => return None,
    })
}

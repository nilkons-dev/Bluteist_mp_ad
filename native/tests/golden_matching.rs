use blutheist_native::matching::*;
use serde_json::{json, Value};

fn g() -> Value {
    serde_json::from_str(include_str!("golden/matching.json")).unwrap()
}
fn searches() -> Value {
    serde_json::from_str::<Value>(include_str!("fixtures/match/yt-songs.json")).unwrap()["searches"].clone()
}
fn close(a: f64, b: f64) -> bool {
    (a - b).abs() < 1e-9
}
fn report(name: &str, bad: Vec<String>) {
    assert!(bad.is_empty(), "{name}: {} differ; first:\n{}", bad.len(), bad.iter().take(3).cloned().collect::<Vec<_>>().join("\n---\n"));
}
fn opt_f(v: &Value) -> Option<f64> {
    v.as_f64()
}

#[test]
fn text_helpers() {
    let g = g();
    let mut bad = Vec::new();
    for c in g["normalize"].as_array().unwrap() {
        let (i, w) = (c[0].as_str().unwrap(), c[1].as_str().unwrap());
        if normalize_title(i) != w { bad.push(format!("normalize {i:?} want {w:?} got {:?}", normalize_title(i))); }
    }
    for c in g["keys"].as_array().unwrap() {
        let a = c[0].as_str().unwrap();
        if artist_key(a) != c[1].as_str().unwrap() { bad.push(format!("artistKey {a:?} want {} got {:?}", c[1], artist_key(a))); }
        if recording_key("Title X", a) != c[2].as_str().unwrap() { bad.push(format!("recordingKey {a:?} want {} got {:?}", c[2], recording_key("Title X", a))); }
    }
    for c in g["sim"].as_array().unwrap() {
        let (a, b) = (c[0].as_str().unwrap(), c[1].as_str().unwrap());
        if !close(similarity(a, b), c[2].as_f64().unwrap()) { bad.push(format!("similarity {a:?} {b:?} want {} got {}", c[2], similarity(a, b))); }
    }
    for c in g["ver"].as_array().unwrap() {
        let s = c[0].as_str().unwrap();
        if version_marks(s) != c[1].as_str().unwrap() { bad.push(format!("versionMarks {s:?} want {} got {:?}", c[1], version_marks(s))); }
    }
    for c in g["words"].as_array().unwrap() {
        let s = c[0].as_str().unwrap();
        if title_words(s) != c[1].as_str().unwrap() { bad.push(format!("titleWords {s:?} want {} got {:?}", c[1], title_words(s))); }
    }
    for c in g["lang"].as_array().unwrap() {
        let s = c[0].as_str().unwrap();
        if language_of(s) != c[1].as_str() { bad.push(format!("languageOf {s:?} want {} got {:?}", c[1], language_of(s))); }
    }
    for c in g["artists"].as_array().unwrap() {
        let a = c[0].as_str().unwrap();
        let want: Vec<&str> = c[1].as_array().unwrap().iter().map(|x| x.as_str().unwrap()).collect();
        if match_artist_names(a) != want { bad.push(format!("artistNames {a:?} want {:?} got {:?}", want, match_artist_names(a))); }
    }
    report("text", bad);
}

#[test]
fn queries() {
    let g = g();
    let mut bad = Vec::new();
    for (k, f) in [("queries", search_queries as fn(&Value) -> Vec<String>), ("videoQ", video_search_queries)] {
        for c in g[k].as_array().unwrap() {
            let want: Vec<String> = c[1].as_array().unwrap().iter().map(|x| x.as_str().unwrap().to_string()).collect();
            let got = f(&c[0]);
            if got != want { bad.push(format!("{k} {}\n want {:?}\n got  {:?}", c[0], want, got)); }
        }
    }
    report("queries", bad);
}

#[test]
fn best_matches_and_scores() {
    let g = g();
    let s = searches();
    let mut bad = Vec::new();
    for (k, video) in [("best", false), ("vbest", true)] {
        for c in g[k].as_array().unwrap() {
            let rows = s[c[0].as_str().unwrap()].as_array().unwrap();
            let got = if video { best_video_match(&c[1], rows, c[2].as_str().unwrap()) } else { best_match(&c[1], rows, c[2].as_str().unwrap()) };
            // JSON null (no candidate) vs an object; compare by id, which the originals returned by identity.
            if got.get("id") != c[3].get("id") || (got.is_null() != c[3].is_null()) { bad.push(format!("{k} {} {}\n want {}\n got  {}", c[0], c[1], c[3], got)); }
        }
    }
    for (k, video) in [("score", false), ("vscore", true)] {
        for c in g[k].as_array().unwrap() {
            let got = if video { video_match_score(&c[1], &c[0], "") } else { match_score(&c[1], &c[0], "") };
            let ok = match (got, opt_f(&c[3])) { (None, None) => true, (Some(a), Some(b)) => close(a, b), _ => false };
            if !ok { bad.push(format!("{k} {} {}\n want {} got {:?}", c[0], c[1], c[3], got)); }
        }
    }
    report("best", bad);
}

#[test]
fn radio_picks() {
    let g = g();
    let mut bad = Vec::new();
    for c in g["pick"].as_array().unwrap() {
        let got = Value::Array(pick_suggestions(c[0].as_array().unwrap(), &c[1]));
        if got != c[2] { bad.push(format!("opts {}\n want {}\n got  {}", c[1], c[2], got)); }
    }
    report("pick", bad);
    let _ = json!(null);
}

use blutheist_native::recs::recs_op;
use serde_json::{json, Value};
use std::collections::HashSet;

fn op(name: &str, args: Value) -> Value { recs_op(name, &args) }

fn opt_album(a: &Value) -> Value { a.get("album").cloned().map(|x| json!({ "album": x })).unwrap_or(json!({})) }
fn merge(mut base: Value, extra: Value) -> Value {
    for (k, v) in extra.as_object().unwrap() { base[k] = v.clone(); }
    base
}

/// What Kotlin's `Canvas` does around the ops for Apple: search term, ranked hits, album reads, HLS hops. Returns (url, visited).
fn apple_flow(a: &Value) -> (Value, Vec<String>, String, String) {
    let (title, artist) = (a["title"].as_str().unwrap(), a["artist"].as_str().unwrap());
    let store = {
        let c = a["store"].as_str().unwrap();
        if c.len() == 2 && c.chars().all(|x| x.is_ascii_alphabetic()) { c.to_lowercase() } else { "us".to_string() }
    };
    let term = op("canvasAppleTerm", merge(json!({ "title": title, "artist": artist }), opt_album(a)));
    let ranked = op("canvasAppleRank", merge(json!({ "songs": a["songs"], "title": title, "artist": artist }), opt_album(a)));
    let mut visited = Vec::new();
    let mut tried: HashSet<String> = HashSet::new();
    let fetch_master = |m: &str, visited: &mut Vec<String>| -> Option<String> {
        visited.push(m.to_string());
        let text = a["masterTexts"].get(m)?.as_str()?.to_string();
        let variant = op("canvasHlsVariant", json!({ "master": text, "base": m })).as_str().map(str::to_string)?;
        visited.push(variant.clone());
        let media = a["media"].get(&variant)?.as_str()?.to_string();
        op("canvasHlsSingle", json!({ "media": media, "base": variant })).as_str().map(str::to_string)
    };
    for c in ranked.as_array().unwrap() {
        let urls: Vec<String> = if c["hasVideo"].as_bool().unwrap() {
            c["urls"].as_array().unwrap().iter().map(|u| u.as_str().unwrap().to_string()).collect()
        } else {
            let Some(id) = c["albumId"].as_str() else { continue };
            if !tried.insert(id.to_string()) { continue }
            visited.push(format!("https://amp-api.music.apple.com/v1/catalog/{store}/albums/{id}?extend=editorialVideo"));
            let Some(rec) = a["albums"].get(id).and_then(|x| x.pointer("/data/0/attributes")) else { continue };
            if op("canvasIsCompilation", json!({ "name": rec["name"].as_str().unwrap_or("") })).as_bool().unwrap() { continue }
            op("canvasMotionUrls", json!({ "video": rec["editorialVideo"] })).as_array().unwrap().iter().map(|u| u.as_str().unwrap().to_string()).collect()
        };
        for m in urls {
            if let Some(u) = fetch_master(&m, &mut visited) { return (json!(u), visited, term.as_str().unwrap().to_string(), store); }
        }
    }
    (Value::Null, visited, term.as_str().unwrap().to_string(), store)
}

#[test]
fn canvas_matches_the_original() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Vec<Value> = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/canvas.json")).unwrap()).unwrap();
    let mut bad = Vec::new();
    let (mut apple_hits, mut apple_visits, mut comm_hits, mut tidal_hits) = (0, 0, 0, 0);
    let mut per: std::collections::BTreeMap<String, usize> = Default::default();
    for (i, c) in g.iter().enumerate() {
        let name = c["op"].as_str().unwrap();
        *per.entry(name.to_string()).or_default() += 1;
        let a = &c["args"];
        let want = &c["out"];
        let got: Value = match name {
            "community" => {
                let idx = op("canvasCommunityParse", json!({ "manifest": a["manifest"] }));
                let r = op("canvasCommunityPick", merge(json!({ "index": idx, "title": a["title"], "artist": a["artist"] }), opt_album(a)));
                if !r.is_null() { comm_hits += 1 }
                r
            }
            "tidal" => {
                let (title, artist) = (a["title"].as_str().unwrap(), a["artist"].as_str().unwrap());
                let mut r = Value::Null;
                if let Some(al) = a.get("album").and_then(|x| x.as_str()).filter(|x| !x.is_empty()) {
                    r = op("canvasTidalAlbum", json!({ "items": a["albums"], "album": al, "artist": artist }));
                }
                if r.is_null() { r = op("canvasTidalTrack", json!({ "items": a["tracks"], "title": title, "artist": artist })); }
                if !r.is_null() { tidal_hits += 1 }
                r
            }
            "apple" => {
                let (url, visited, term, store) = apple_flow(a);
                if !url.is_null() { apple_hits += 1 }
                if !visited.is_empty() { apple_visits += 1 }
                json!({ "url": url, "visited": visited, "term": term, "storeUsed": store })
            }
            "canvasHlsVariant" if want == "THROW" => continue,
            _ => op(name, a.clone()),
        };
        if got != *want && bad.len() < 6 {
            bad.push(format!("case {i} {name}\n  args {}\n  want {}\n  got  {}", a.to_string().chars().take(900).collect::<String>(), want, got));
        }
    }
    println!("{} cases {:?}\n apple hits {apple_hits} with visits {apple_visits}; community hits {comm_hits}; tidal hits {tidal_hits}", g.len(), per);
    for b in &bad { println!("{b}") }
    assert!(bad.is_empty());
}

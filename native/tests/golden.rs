//! Compares the Rust parsers with the output of the ORIGINAL TypeScript functions (tests/golden/lyrics.json).
use blutheist_native::lyrics::parse_to_json;
use serde_json::Value;

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => (x.as_f64().unwrap() - y.as_f64().unwrap()).abs() < 1e-9,
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}

#[test]
fn rust_matches_the_typescript_original() {
    let cases: Vec<Value> = serde_json::from_str(include_str!("golden/lyrics.json")).unwrap();
    assert!(cases.len() >= 40);
    let mut failures = vec![];
    for (i, c) in cases.iter().enumerate() {
        let mode = match c["mode"].as_str().unwrap() { "lrc" => 0, "enhanced" => 1, "karaoke" => 2, _ => 3 };
        let got: Value = serde_json::from_str(&parse_to_json(c["input"].as_str().unwrap(), mode)).unwrap();
        if !same(&got, &c["out"]) {
            failures.push(format!("case {i} mode {} input {:?}\n  want {}\n  got  {}", c["mode"], c["input"], c["out"], got));
        }
    }
    assert!(failures.is_empty(), "{} mismatches:\n{}", failures.len(), failures.join("\n"));
}

// ---------------------------------------------------------------- name matching
use blutheist_native::names::*;

fn s(v: &Value) -> &str {
    v.as_str().unwrap_or("")
}

#[test]
fn names_match_the_typescript_original() {
    let cases: Vec<Value> = serde_json::from_str(include_str!("golden/names.json")).unwrap();
    assert!(cases.len() > 3000);
    let mut failures: Vec<String> = vec![];
    for (i, c) in cases.iter().enumerate() {
        let a = &c["a"];
        let op = c["op"].as_str().unwrap();
        let got: Value = match op {
            "cleanTitle" => clean_title(s(&a[0])).into(),
            "queryTitle" => query_title(s(&a[0])).into(),
            "searchTitle" => search_title(s(&a[0])).into(),
            "plainWords" => plain_words(s(&a[0])).into(),
            "searchArtist" => search_artist(s(&a[0])).into(),
            "creditForms" => credit_forms(s(&a[0])).into(),
            "artistNames" => artist_names(s(&a[0])).into(),
            "withinTolerance" => within_tolerance(a[0].as_f64().unwrap(), a[1].as_f64().unwrap()).into(),
            "recordingName" => {
                let r = recording_name(s(&a[0]), a[1].as_bool().unwrap());
                serde_json::json!({"core": r.core, "aliases": r.aliases, "versions": r.versions})
            }
            "names" => {
                let q = &a[2];
                let check = NameCheck {
                    length: a[3]["length"].as_f64().unwrap_or(f64::NAN),
                    plain_text: a[3]["plainText"].as_bool().unwrap_or(false),
                };
                names_recording(s(&a[0]), s(&a[1]), s(&q["title"]), s(&q["artist"]), q["duration"].as_f64().unwrap_or(f64::NAN), &check).into()
            }
            other => panic!("unknown op {other}"),
        };
        if !same(&got, &c["out"]) && failures.len() < 25 {
            failures.push(format!("#{i} {op} {}\n  want {}\n  got  {}", a, c["out"], got));
        }
    }
    assert!(failures.is_empty(), "mismatches (first 25):\n{}", failures.join("\n"));
}

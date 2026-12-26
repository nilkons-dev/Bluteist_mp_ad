//! Row parser and thumbnails vs. the TypeScript original, on real YouTube Music responses and synthetic rows.
use blutheist_native::artwork::*;
use blutheist_native::ytm::*;
use serde_json::Value;

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => (x.as_f64().unwrap() - y.as_f64().unwrap()).abs() < 1e-9,
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}

fn golden() -> Value {
    serde_json::from_str(include_str!("golden/ytm1.json")).unwrap()
}

#[test]
fn thumbnails_match() {
    let g = golden();
    for t in g["thumbs"].as_array().unwrap() {
        let url = t[0].as_str().unwrap();
        assert_eq!(upgrade_thumb(url, 544), t[1].as_str().unwrap(), "upgrade {url}");
        assert_eq!(upgrade_thumb(url, 300), t[2].as_str().unwrap(), "upgrade300 {url}");
    }
}

#[test]
fn fixture_rows_match() {
    let g = golden();
    let fallbacks = [Credits::default(), Credits { artist_id: Some("UCfb".into()), artist_name: Some("Fallback Artist".into()), album_id: Some("MPREfb".into()), album_name: Some("Fallback Album".into()) }];
    let mut total = 0;
    for f in g["files"].as_array().unwrap() {
        let name = f.as_str().unwrap();
        let root: Value = serde_json::from_str(&std::fs::read_to_string(format!("tests/fixtures/{name}.json")).unwrap()).unwrap();
        let rows = collect_renderers(&root, "musicResponsiveListItemRenderer");
        let want = g["rows"][name].as_array().unwrap();
        assert_eq!(rows.len(), want.len(), "{name} row count");
        for (i, r) in rows.iter().enumerate() {
            for (k, fb) in fallbacks.iter().enumerate() {
                let got = parse_responsive_list_item(r, fb).unwrap_or(Value::Null);
                assert!(same(&got, &want[i][k]), "{name} row {i} fb {k}\n want {}\n got  {}", want[i][k], got);
                total += 1;
            }
        }
    }
    assert!(total > 50);
}

#[test]
fn synthetic_rows_match() {
    let g = golden();
    let mut parsed = 0;
    for (i, c) in g["synth"].as_array().unwrap().iter().enumerate() {
        let fb = Credits::from_json(&c["fb"]);
        let got = parse_responsive_list_item(&c["r"], &fb).unwrap_or(Value::Null);
        assert!(same(&got, &c["out"]), "synthetic {i}\n row {}\n want {}\n got  {}", c["r"], c["out"], got);
        if !got.is_null() {
            parsed += 1;
        }
    }
    assert_eq!(parsed, 308);
}

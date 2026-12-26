use blutheist_native::ytm::*;
use serde_json::{json, Value};

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => (x.as_f64().unwrap() - y.as_f64().unwrap()).abs() < 1e-9,
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}
fn fixture(name: &str) -> Value {
    serde_json::from_str(&std::fs::read_to_string(format!("tests/fixtures/{name}.json")).unwrap()).unwrap()
}
fn check(label: &str, got: &Value, want: &Value) {
    assert!(same(got, want), "{label}\n want {want}\n got  {got}");
}
fn opt<T: Into<Value>>(x: Option<T>) -> Value { x.map(Into::into).unwrap_or(Value::Null) }

fn run_all(f: &str, r: &Value, want: &Value) {
    let l = |k: &str| format!("{f}:{k}");
    check(&l("charts"), &parse_charts_shelves(r), &want["charts"]);
    check(&l("moods"), &parse_moods(r), &want["moods"]);
    check(&l("covers"), &json!(parse_mood_covers(r, 2)), &want["covers"]);
    check(&l("covers5"), &json!(parse_mood_covers(r, 5)), &want["covers5"]);
    check(&l("header"), &opt(parse_browse_header(r)), &want["header"]);
    check(&l("credit"), &page_credit(r).to_json(), &want["credit"]);
    check(&l("deep"), &json!(collect_songs_deep(r)), &want["deep"]);
    let shelf = parse_playlist_shelf(r).map(|(s, c)| json!({"songs": s, "continuation": c})).unwrap_or(Value::Null);
    check(&l("shelf"), &shelf, &want["shelf"]);
    check(&l("desc"), &opt(parse_description(r)), &want["desc"]);
    check(&l("release"), &parse_release_page(r, "MPREx"), &want["release"]);
    check(&l("releasePL"), &parse_release_page(r, "VLPLx"), &want["releasePL"]);
    check(&l("pcpage"), &parse_podcast_page(r, "MPSPx"), &want["pcpage"]);
    check(&l("pcshelves"), &parse_podcast_shelves(r), &want["pcshelves"]);
    let (s, c) = parse_playlist_continuation(r, &page_credit(r));
    check(&l("pccont"), &json!({"songs": s, "continuation": c}), &want["pccont"]);
}

#[test]
fn match_on_real_responses() {
    let g: Value = serde_json::from_str(include_str!("golden/ytm3.json")).unwrap();
    for (f, want) in g.as_object().unwrap() {
        run_all(f, &fixture(f), want);
    }
}

#[test]
fn match_on_synthetic_pages() {
    let input: Value = serde_json::from_str(include_str!("golden/ytm4_in.json")).unwrap();
    let g: Value = serde_json::from_str(include_str!("golden/ytm4.json")).unwrap();
    for (f, want) in g.as_object().unwrap() {
        run_all(f, &input[f], want);
    }
}

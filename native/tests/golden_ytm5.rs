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
fn check(label: &str, got: &Value, want: &Value) {
    assert!(same(got, want), "{label}\n want {want}\n got  {got}");
}
fn fixture(name: &str) -> Value {
    serde_json::from_str(&std::fs::read_to_string(format!("tests/fixtures/{name}.json")).unwrap()).unwrap()
}

fn run_all(name: &str, r: &Value, want: &Value) {
    let l = |k: &str| format!("{name}:{k}");
    check(&l("mood"), &parse_mood_page(r), &want["mood"]);
    check(&l("artist"), &parse_artist_page(r), &want["artist"]);
    check(&l("rpl"), &parse_remote_playlist_page(r, &[]), &want["rpl"]);
    let more = vec![json!({"id": "p2", "title": "dup"}), json!({"id": "m1", "title": "More", "thumb": ""}), json!({"id": "m2", "title": "More2", "thumb": "keep"})];
    check(&l("rplMore"), &parse_remote_playlist_page(r, &more), &want["rplMore"]);
    check(&l("radio"), &parse_radio_page(r, "seed"), &want["radio"]);
    check(&l("radio2"), &parse_radio_page(r, "c1"), &want["radio2"]);
    let q: Vec<Value> = ["q1", "q2", "q3", "q4", "q5", "zz"].iter().map(|id| parse_queue_credits(r, id)).collect();
    check(&l("queue"), &json!(q), &want["queue"]);
}

#[test]
fn match_on_synthetic_and_real() {
    let input: Value = serde_json::from_str(include_str!("golden/ytm5_in.json")).unwrap();
    let g: Value = serde_json::from_str(include_str!("golden/ytm5.json")).unwrap();
    for (k, want) in g.as_object().unwrap() {
        if k == "albums" || k == "artists" || k == "__realQueue" {
            continue;
        }
        let r = match k.strip_prefix("fx:") { Some(f) => fixture(f), None => input[k].clone() };
        run_all(k, &r, want);
    }
}

#[test]
fn queue_credits_on_real_radio_and_cards() {
    let g: Value = serde_json::from_str(include_str!("golden/ytm5.json")).unwrap();
    for f in ["radio-first", "radio-continuation"] {
        let r = fixture(f);
        let ids = g["__realQueue"][format!("{f}:ids")].as_array().unwrap();
        let got: Vec<Value> = ids.iter().map(|i| parse_queue_credits(&r, i.as_str().unwrap())).collect();
        check(f, &json!(got), &g["__realQueue"][f]);
    }
    let items = [json!({"browseId": "MPREx", "title": "T", "subtitle": "Single • Lana Del Rey • 2023", "thumb": "u"}), json!({"browseId": "a", "title": "B", "subtitle": "Album", "thumb": ""}), json!({"browseId": "b", "title": "C", "subtitle": "EP • A • B • Playlist • 1999 • 2000", "thumb": ""}), json!({"browseId": "c", "title": "D", "subtitle": "", "thumb": ""})];
    check("albums", &json!(items.iter().map(browse_to_album).collect::<Vec<_>>()), &g["albums"]);
    check("artists", &json!(items.iter().map(browse_to_artist).collect::<Vec<_>>()), &g["artists"]);
}

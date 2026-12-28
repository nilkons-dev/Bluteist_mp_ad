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
    serde_json::from_str(include_str!("golden/ytm2.json")).unwrap()
}
fn fixture(name: &str) -> Value {
    serde_json::from_str(&std::fs::read_to_string(format!("tests/fixtures/{name}.json")).unwrap()).unwrap()
}
fn check(label: &str, got: &Value, want: &Value) {
    assert!(same(got, want), "{label}\n want {want}\n got  {got}");
}

#[test]
fn browse_items_match_on_real_responses() {
    let g = golden();
    for f in ["radio-first", "radio-continuation", "charts-page", "explore-page", "mood-category-page", "search-suggestions"] {
        let root = fixture(f);
        let mut r = collect_renderers(&root, "musicResponsiveListItemRenderer");
        r.extend(collect_renderers(&root, "musicTwoRowItemRenderer"));
        let want = g["browse"][f].as_array().unwrap();
        assert_eq!(r.len(), want.len(), "{f}");
        for (i, x) in r.iter().enumerate() {
            check(&format!("{f} browse {i}"), &parse_browse_item(x).unwrap_or(Value::Null), &want[i]);
        }
    }
}

#[test]
fn search_pages_match() {
    let g = golden();
    for f in ["radio-first", "radio-continuation", "charts-page", "explore-page", "mood-category-page", "search-suggestions"] {
        let root = fixture(f);
        check(&format!("{f} page all"), &parse_search_page(&root, false), &g["page"][f][0]);
        check(&format!("{f} page videos"), &parse_search_page(&root, true), &g["page"][f][1]);
    }
    for (i, r) in g["synth"]["responses"].as_array().unwrap().iter().enumerate() {
        check(&format!("synthetic page {i} all"), &parse_search_page(r, false), &g["synth"]["pages"][i][0]);
        check(&format!("synthetic page {i} videos"), &parse_search_page(r, true), &g["synth"]["pages"][i][1]);
    }
}

#[test]
fn suggestions_match() {
    let g = golden();
    let queries = ["abc", "Abc", "zzz", "Beyoncé", ""];
    let fx = fixture("search-suggestions");
    for (qi, q) in queries.iter().enumerate() {
        check(&format!("fixture sugg {q}"), &Value::Array(parse_search_suggestions(&fx, q)), &g["sugg"][qi]);
    }
    for (ri, r) in g["synth"]["suggResponses"].as_array().unwrap().iter().enumerate() {
        for (qi, q) in queries.iter().enumerate() {
            check(&format!("synthetic sugg {ri}/{q}"), &Value::Array(parse_search_suggestions(r, q)), &g["synth"]["sugg"][ri][qi]);
        }
    }
    // withSearchRows
    let page = &g["synth"]["pages"][0][0]["rows"];
    let rows = page.as_array().unwrap();
    let resp2 = &g["synth"]["suggResponses"][2];
    for (i, q) in queries.iter().take(3).enumerate() {
        let got = with_search_rows(parse_search_suggestions(resp2, q), rows);
        check(&format!("withRows {i}"), &Value::Array(got), &g["synth"]["withRows"][i]);
    }
    for (i, q) in queries.iter().take(2).enumerate() {
        let pg = g["synth"]["pages"][0][0]["rows"].as_array().unwrap();
        let got = with_search_rows(parse_search_suggestions(&fx, q), pg);
        check(&format!("withRowsFixture {i}"), &Value::Array(got), &g["withRowsFromFixtureBase"][i]);
    }
}

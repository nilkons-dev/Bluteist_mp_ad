use blutheist_native::recs::recs_op;
use serde_json::Value;

#[test]
fn spotify_web_matches_the_original() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Vec<Value> = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/spotify.json")).unwrap()).unwrap();
    let mut bad = Vec::new();
    let mut per: std::collections::BTreeMap<String, usize> = Default::default();
    for (i, c) in g.iter().enumerate() {
        let op = c["op"].as_str().unwrap();
        *per.entry(op.to_string()).or_default() += 1;
        let got = recs_op(op, &c["args"]);
        if got != c["out"] && bad.len() < 6 {
            bad.push(format!("case {i} {op}\n  args {}\n  want {}\n  got  {}", c["args"].to_string().chars().take(700).collect::<String>(), c["out"], got));
        }
    }
    println!("{} cases {:?}", g.len(), per);
    for b in &bad { println!("{b}") }
    assert!(bad.is_empty());
}

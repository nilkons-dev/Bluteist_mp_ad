use blutheist_native::recs::recs_op;
use serde_json::Value;

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => {
            let (x, y) = (x.as_f64().unwrap(), y.as_f64().unwrap());
            x == y || (x - y).abs() <= 1e-12 * x.abs().max(y.abs())
        }
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}

#[test]
fn recs_taste_sides_region_match_the_original() {
    let root = env!("CARGO_MANIFEST_DIR");
    let mut g: Vec<Value> = Vec::new();
    for f in ["recs1.json", "recs_profile.json", "recs2.json", "recs_sections.json"] {
        let v: Vec<Value> = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/{f}")).unwrap()).unwrap();
        g.extend(v);
    }
    let mut bad = Vec::new();
    let mut per: std::collections::BTreeMap<String, usize> = Default::default();
    for (i, c) in g.iter().enumerate() {
        let op = c["op"].as_str().unwrap();
        *per.entry(op.to_string()).or_default() += 1;
        let got = recs_op(op, &c["args"]);
        if !same(&got, &c["out"]) && bad.len() < 8 {
            bad.push(format!("case {i} {op}\n  args {}\n  want {}\n  got  {}", c["args"], c["out"], got));
        }
    }
    println!("{} cases {:?}", g.len(), per);
    for b in &bad { println!("{b}") }
    assert!(bad.is_empty());
}

#[test]
fn shuffle_by_seed_key_matches_seeded_shuffle() {
    use blutheist_native::seeded::{hash32, seeded_shuffle};
    let items: Vec<Value> = (0..12).map(|i| serde_json::json!({ "id": i })).collect();
    let got = recs_op("shuffleBySeedKey", &serde_json::json!({ "items": items, "key": "UC123", "salt": 1_800_000_123_456.0f64 }));
    let seed = (hash32("UC123") as i32) ^ ((1_800_000_123_456u64 % 4294967296) as u32 as i32);
    assert_eq!(got, Value::Array(seeded_shuffle(&items, seed as u32)));
}

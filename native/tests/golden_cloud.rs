use blutheist_native::recs::recs_op;
use serde_json::Value;

/// Same text as JSON.stringify would give: key order counts, numbers by value.
fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => x.as_f64() == y.as_f64(),
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().zip(y.iter()).all(|((k1, v1), (k2, v2))| k1 == k2 && same(v1, v2)),
        _ => a == b,
    }
}

fn diff(a: &Value, b: &Value, path: &str) -> Option<String> {
    match (a, b) {
        (Value::Array(x), Value::Array(y)) => {
            if x.len() != y.len() { return Some(format!("{path}: len {} vs {}", x.len(), y.len())) }
            x.iter().zip(y).enumerate().find_map(|(i, (p, q))| diff(p, q, &format!("{path}[{i}]")))
        }
        (Value::Object(x), Value::Object(y)) => {
            let kx: Vec<_> = x.keys().collect(); let ky: Vec<_> = y.keys().collect();
            if kx != ky { return Some(format!("{path}: keys {:?} vs {:?}", kx.iter().take(12).collect::<Vec<_>>(), ky.iter().take(12).collect::<Vec<_>>())) }
            x.iter().find_map(|(k, v)| diff(v, &y[k], &format!("{path}.{k}")))
        }
        _ => if same(a, b) { None } else { Some(format!("{path}: {} vs {}", a.to_string().chars().take(120).collect::<String>(), b.to_string().chars().take(120).collect::<String>())) },
    }
}

#[test]
fn cloud_matches_the_original() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Vec<Value> = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/cloud.json")).unwrap()).unwrap();
    let mut bad = Vec::new();
    let mut nbad = 0;
    let mut per: std::collections::BTreeMap<String, usize> = Default::default();
    for (i, c) in g.iter().enumerate() {
        let op = c["op"].as_str().unwrap();
        *per.entry(op.to_string()).or_default() += 1;
        let got = recs_op(op, &c["args"]);
        if !same(&got, &c["out"]) {
            nbad += 1;
            if bad.len() < 5 {
                bad.push(format!("case {i} {op}\n  DIFF {}\n  args {}\n  want {}\n  got  {}", diff(&c["out"], &got, "").unwrap_or_default(), c["args"].to_string().chars().take(300).collect::<String>(), c["out"].to_string().chars().take(900).collect::<String>(), got.to_string().chars().take(900).collect::<String>()));
            }
        }
    }
    println!("{} cases, {nbad} bad {:?}", g.len(), per);
    for b in &bad { println!("{b}") }
    assert!(bad.is_empty());
}

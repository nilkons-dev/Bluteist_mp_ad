use blutheist_native::recs::recs_op;
use serde_json::{json, Value};
use std::collections::HashMap;

fn first_diff(a: &Value, b: &Value, path: &str) -> Option<String> {
    match (a, b) {
        (Value::Array(x), Value::Array(y)) if x.len() == y.len() => x.iter().zip(y).enumerate().find_map(|(i, (p, q))| first_diff(p, q, &format!("{path}[{i}]"))),
        (Value::Object(x), Value::Object(y)) => {
            for (k, v) in x { match y.get(k) { None => return Some(format!("{path}.{k} missing in got")), Some(w) => if let Some(d) = first_diff(v, w, &format!("{path}.{k}")) { return Some(d) } } }
            for k in y.keys() { if !x.contains_key(k) { return Some(format!("{path}.{k} extra in got")) } }
            None
        }
        _ => if same(a, b) { None } else { Some(format!("{path}: want {a} got {b}")) },
    }
}

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => {
            let (x, y) = (x.as_f64().unwrap(), y.as_f64().unwrap());
            x == y || (x - y).abs() <= 1e-9 * x.abs().max(y.abs())
        }
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}

/// What Kotlin's `Stats` does around the ops: pick the month's bucket, thread the one-play rule state, export sorted.
fn run_seq(a: &Value) -> Value {
    let (now, tz) = (a["now"].clone(), a["tz"].clone());
    let mut open: Vec<Value> = Vec::new(); // insertion order of months
    let put = |open: &mut Vec<Value>, b: Value| {
        match open.iter().position(|x| x["month"] == b["month"]) { Some(i) => open[i] = b, None => open.push(b) }
    };
    // importAll: coerce, prune, drop expired
    for raw in a["initial"].as_array().unwrap() {
        let c = recs_op("statsCoerce", &json!({ "bucket": raw }));
        if c.is_null() { continue }
        let c = recs_op("statsPrune", &json!({ "bucket": c }));
        put(&mut open, c);
    }
    let months: Vec<Value> = open.iter().map(|b| b["month"].clone()).collect();
    let dead = recs_op("statsExpired", &json!({ "months": months, "nowMs": now, "tz": tz }));
    open.retain(|b| !dead.as_array().unwrap().contains(&b["month"]));

    let mut rule_ms: HashMap<String, f64> = HashMap::new();
    let mut counted: std::collections::HashSet<String> = Default::default();
    for e in a["events"].as_array().unwrap() {
        if let Some(id) = e.get("start").and_then(|x| x.as_str()) {
            rule_ms.remove(id); counted.remove(id); continue;
        }
        let t = &e["track"];
        let id = t["id"].as_str().unwrap().to_string();
        let mk = recs_op("statsMonthKey", &json!({ "atMs": e["at"], "tz": e["tz"] }));
        let cur = open.iter().find(|b| b["month"] == mk).cloned().unwrap_or(Value::Null);
        let r = recs_op("statsRecord", &json!({
            "bucket": cur, "track": t, "listenedMs": e["ms"], "atMs": e["at"], "tz": e["tz"],
            "ruleMs": rule_ms.get(&id).copied().unwrap_or(0.0), "ruleCounted": counted.contains(&id),
        }));
        if r.is_null() { continue }
        if !counted.contains(&id) { rule_ms.insert(id.clone(), r["ruleMs"].as_f64().unwrap()); }
        if r["counted"].as_bool().unwrap() { counted.insert(id); }
        put(&mut open, r["bucket"].clone());
    }
    let mut sorted = open.clone();
    sorted.sort_by(|x, y| x["month"].as_str().cmp(&y["month"].as_str()));
    let mut sums = serde_json::Map::new();
    for p in ["month", "lastMonth", "year", "all", "weird"] {
        if !a["want_sums"].as_array().unwrap().iter().any(|x| x == p) { continue }
        sums.insert(p.into(), recs_op("statsSummary", &json!({ "buckets": open, "period": p, "nowMs": now, "tz": tz })));
    }
    json!({ "final": sorted, "sums": sums })
}

#[test]
fn stats_match_the_original_in_three_time_zones() {
    let root = env!("CARGO_MANIFEST_DIR");
    let mut bad = Vec::new();
    let mut total = 0;
    for f in ["stats_Asia_Dhaka.json", "stats_Asia_Kolkata.json", "stats_America_New_York.json"] {
        let g: Vec<Value> = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/{f}")).unwrap()).unwrap();
        for (i, c) in g.iter().enumerate() {
            total += 1;
            let op = c["op"].as_str().unwrap();
            let (got, want) = if op == "seq" {
                let mut args = c["args"].clone();
                args["want_sums"] = Value::Array(c["out"]["sums"].as_object().unwrap().keys().map(|k| json!(k)).collect());
                let got = run_seq(&args);
                let want = c["out"].clone();
                // "sums" compare per period for a readable diff
                (got, want)
            } else { (recs_op(op, &c["args"]), c["out"].clone()) };
            if !same(&got, &want) && bad.len() < 4 {
                let detail = if op == "seq" {
                    let mut d = String::new();
                    if !same(&got["final"], &want["final"]) { d += &format!("final differs {:?}\n", first_diff(&want["final"], &got["final"], "final")); }
                    for p in want["sums"].as_object().unwrap().keys() {
                        if !same(&got["sums"][p.as_str()], &want["sums"][p.as_str()]) { d += &format!("{p} differs {:?}\n", first_diff(&want["sums"][p.as_str()], &got["sums"][p.as_str()], p)); }
                    }
                    d
                } else { format!("  args {}\n  want {}\n  got  {}", c["args"], want, got) };
                bad.push(format!("{f} case {i} {op}\n{}", detail.chars().take(3000).collect::<String>()));
            }
        }
    }
    println!("{total} cases");
    for b in &bad { println!("{b}") }
    assert!(bad.is_empty());
}

#[test]
fn month_arithmetic_is_the_same_on_every_day() {
    // 2026-10-31: the original's setMonth(-1) landed on 1 Oct; whole-month stepping gives September.
    let now = 1_793_448_000_000.0f64; // 2026-10-31 12:00 UTC
    let s = recs_op("statsSummary", &json!({ "buckets": [], "period": "lastMonth", "nowMs": now, "tz": 0 }));
    assert_eq!(s["months"], json!(["2026-09"]));
    let s = recs_op("statsSummary", &json!({ "buckets": [], "period": "year", "nowMs": now, "tz": 0 }));
    assert_eq!(s["months"].as_array().unwrap().len(), 10);
    let dead = recs_op("statsExpired", &json!({ "months": ["2023-09", "2023-10", "2023-11"], "nowMs": now, "tz": 0 }));
    assert_eq!(dead, json!(["2023-09"]));
    // January wraps into December of the year before.
    let jan = 1_769_860_800_000.0f64; // 2026-01-31 12:00 UTC
    let s = recs_op("statsSummary", &json!({ "buckets": [], "period": "lastMonth", "nowMs": jan, "tz": 0 }));
    assert_eq!(s["months"], json!(["2025-12"]));
}

use blutheist_native::queue::{queue_op, State};
use blutheist_native::seeded::{hash32, seeded_shuffle};
use serde_json::{json, Value};

/// Replays random op sequences recorded from the ORIGINAL src/stores/player.ts and compares every state.
#[test]
fn queue_matches_original_player_store() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Value = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/queue.json")).unwrap()).unwrap();
    let (mut steps, mut bad) = (0usize, Vec::new());
    for (si, sc) in g["scenarios"].as_array().unwrap().iter().enumerate() {
        let mut state = sc["first"].clone();
        for (k, st) in sc["steps"].as_array().unwrap().iter().enumerate() {
            let op = st["op"].as_str().unwrap();
            let mut args = st["args"].clone();
            if let Some(c) = st["ctx"].as_object() {
                for (a, b) in c {
                    args[a] = b.clone();
                }
            }
            let (next, result) = if op == "setTime" {
                // _setTime: a finite positive duration replaces the stored one.
                let mut s = state.clone();
                let d = args["duration"].as_f64().unwrap_or(0.0);
                s["position"] = args["position"].clone();
                if d > 0.0 {
                    s["duration"] = if d.fract() == 0.0 { json!(d as i64) } else { json!(d) };
                }
                (s, Value::Null)
            } else {
                queue_op(op, &state, &args)
            };
            steps += 1;
            let want = &st["after"];
            if &next != want || (!st["result"].is_null() && result != st["result"] && !(op == "upNext")) || (op == "upNext" && result != st["result"]) {
                if bad.len() < 6 {
                    bad.push(format!("scenario {si} step {k} op {op} args {}\n  want {}\n  got  {}\n  result want {} got {}", args, want, next, st["result"], result));
                } else {
                    bad.push(String::new());
                }
            }
            state = want.clone(); // follow the original, so one divergence doesn't cascade
        }
    }
    for p in g["passes"].as_array().unwrap() {
        let ids: Vec<&str> = p["q"].as_array().unwrap().iter().map(|x| x.as_str().unwrap()).collect();
        let q: Vec<Value> = ids.iter().map(|i| json!({ "id": i })).collect();
        let out: Vec<String> = blutheist_native::queue::next_pass(&q).iter().map(|t| t["id"].as_str().unwrap().to_string()).collect();
        let want: Vec<String> = p["out"].as_array().unwrap().iter().map(|x| x.as_str().unwrap().to_string()).collect();
        if out != want {
            bad.push(format!("next_pass {ids:?}: want {want:?} got {out:?}"));
        }
    }
    println!("{steps} steps, {} different", bad.len());
    for b in bad.iter().filter(|b| !b.is_empty()) {
        println!("{b}");
    }
    assert!(bad.is_empty());
    let _ = (hash32("a"), seeded_shuffle(&[1], 1), State::from_value(&json!({})));
}

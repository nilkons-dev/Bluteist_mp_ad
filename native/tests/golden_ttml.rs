use blutheist_native::ttml::*;
use serde_json::{json, Value};

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => {
            let (x, y) = (x.as_f64().unwrap(), y.as_f64().unwrap());
            (x - y).abs() < 1e-9 || (x.is_infinite() && x == y)
        }
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}

fn golden() -> Value {
    serde_json::from_str(include_str!("golden/ttml.json")).unwrap()
}

#[test]
fn ttml_matches_the_original() {
    let g = golden();
    let (ins, outs) = (g["ttmlIn"].as_array().unwrap(), g["ttmlOut"].as_array().unwrap());
    let mut bad = Vec::new();
    for (i, (inp, want)) in ins.iter().zip(outs).enumerate() {
        let got = Value::Array(parse_ttml(inp.as_str().unwrap()));
        if !same(&got, want) {
            bad.push(format!("#{i}\n in   {inp}\n want {want}\n got  {got}"));
        }
    }
    assert!(bad.is_empty(), "{} of {} differ; first:\n{}", bad.len(), ins.len(), bad.iter().take(2).cloned().collect::<Vec<_>>().join("\n---\n"));
}

#[test]
fn provider_payloads_match_the_original() {
    let g = golden();
    let (ins, outs) = (g["anyIn"].as_array().unwrap(), g["anyOut"].as_array().unwrap());
    let mut bad = Vec::new();
    for (i, (inp, want)) in ins.iter().zip(outs).enumerate() {
        let got = parse_provider_any(inp.as_str().unwrap());
        // The original returns the line array itself; the port wraps it as {lines} / {plain}.
        let want = match want {
            Value::Array(a) => json!({"lines": a}),
            other => other.clone(),
        };
        if !same(&got, &want) {
            bad.push(format!("#{i}\n in   {inp}\n want {want}\n got  {got}"));
        }
    }
    assert!(bad.is_empty(), "{} differ; first:\n{}", bad.len(), bad.iter().take(2).cloned().collect::<Vec<_>>().join("\n---\n"));
}

#[test]
fn results_and_gaps_match() {
    for (i, c) in golden()["toRes"].as_array().unwrap().iter().enumerate() {
        let lines = c["in"].as_array().unwrap();
        assert!(same(&to_result("src", lines), &c["out"]), "toResult #{i}\n want {}\n got {}", c["out"], to_result("src", lines));
        assert!(same(&json!(with_instrumental_gaps(lines)), &c["gaps"]), "gaps #{i}");
    }
}

use blutheist_native::providers::*;
use serde_json::{json, Value};

fn same(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Number(x), Value::Number(y)) => (x.as_f64().unwrap() - y.as_f64().unwrap()).abs() < 1e-9,
        (Value::Array(x), Value::Array(y)) => x.len() == y.len() && x.iter().zip(y).all(|(p, q)| same(p, q)),
        (Value::Object(x), Value::Object(y)) => x.len() == y.len() && x.iter().all(|(k, v)| y.get(k).map_or(false, |w| same(v, w))),
        _ => a == b,
    }
}
fn golden() -> Value {
    serde_json::from_str(include_str!("golden/providers.json")).unwrap()
}
fn check_all(name: &str, ins: &[Value], wants: &[Value], f: impl Fn(&Value) -> Value) {
    let mut bad = Vec::new();
    for (i, (inp, want)) in ins.iter().zip(wants).enumerate() {
        if want.get("__err").is_some() {
            continue; // the original throws on malformed input (a non-string syllable text); the port skips the entry instead
        }
        let got = f(inp);
        if !same(&got, want) {
            bad.push(format!("{name} #{i}\n in   {inp}\n want {want}\n got  {got}"));
        }
    }
    assert!(bad.is_empty(), "{} differ; first:\n{}", bad.len(), bad.iter().take(2).cloned().collect::<Vec<_>>().join("\n---\n"));
}

#[test]
fn plus_and_pax() {
    let g = golden();
    check_all("plus", g["plusIn"].as_array().unwrap(), g["plus"].as_array().unwrap(), |i| Value::Array(parse_plus_response(i)));
    check_all("pax", g["paxIn"].as_array().unwrap(), g["paxOut"].as_array().unwrap(), |i| Value::Array(parse_pax_structured(i)));
}

#[test]
fn kugou() {
    let g = golden();
    check_all("strip", g["stripIn"].as_array().unwrap(), g["strip"].as_array().unwrap(), |i| json!(kugou_strip_credits(i.as_str().unwrap())));
    check_all("kugou", g["kug"].as_array().unwrap(), g["kugOut"].as_array().unwrap(), |c| {
        let len = c["len"].as_f64().unwrap_or(f64::NAN);
        match kugou_lines(c["lrc"].as_str().unwrap(), &Query::from_json(&c["q"]), c["must"].as_bool().unwrap(), len) {
            Some(l) => serde_json::to_value(l).unwrap(),
            None => Value::Null,
        }
    });
}

#[test]
fn lrclib() {
    let g = golden();
    check_all("lrclib", g["lrclib"].as_array().unwrap(), g["lrclibOut"].as_array().unwrap(), |c| pick_lrclib_search_hit(&c["r"], &Query::from_json(&c["q"])));
    check_all("record", g["recs"].as_array().unwrap(), g["recOut"].as_array().unwrap(), |r| provider_op(4, &r.to_string(), ""));
}

fn golden2() -> Value {
    serde_json::from_str(include_str!("golden/providers2.json")).unwrap()
}

#[test]
fn lrc_red_and_bini() {
    let g = golden2();
    check_all("hit", g["hitsets"].as_array().unwrap(), g["hitOut"].as_array().unwrap(), |c| pick_lrc_red_hit(&c["h"], &Query::from_json(&c["q"])));
    check_all("row", g["rowsets"].as_array().unwrap(), g["rowOut"].as_array().unwrap(), |c| pick_lrc_red_row(&c["r"], &Query::from_json(&c["q"])));
    check_all("doc", g["docIn"].as_array().unwrap(), g["docs"].as_array().unwrap(), |s| lrc_red_document(s.as_str().unwrap_or("")).map_or(Value::Null, Value::String));
}

#[test]
fn musixmatch() {
    let g = golden2();
    for (i, (inp, want)) in g["mxIn"].as_array().unwrap().iter().zip(g["mx"].as_array().unwrap()).enumerate() {
        let got = mx_score(&inp[0], inp[1].as_str().unwrap(), inp[2].as_str().unwrap(), inp[3].as_f64().unwrap());
        assert_eq!(got, want.as_f64().unwrap(), "mxScore #{i}");
    }
    check_all("rich", g["richIn"].as_array().unwrap(), g["rich"].as_array().unwrap(), |b| Value::Array(parse_musixmatch_richsync(b.as_str().unwrap())));
    check_all("sub", g["subIn"].as_array().unwrap(), g["subOut"].as_array().unwrap(), |b| mx_subtitle_to_lrc(b.as_str().unwrap()).map_or(Value::Null, Value::String));
}

#[test]
fn genius_and_embedded() {
    let g = golden2();
    for (i, (inp, want)) in g["cq"].as_array().unwrap().iter().zip(g["cqOut"].as_array().unwrap()).enumerate() {
        assert_eq!(genius_clean_query(inp.as_str().unwrap()), want.as_str().unwrap(), "geniusCleanQuery #{i}: {inp}");
    }
    check_all("genius", g["gs"].as_array().unwrap(), g["gsOut"].as_array().unwrap(), |c| genius_best_match(&c["c"], c["t"].as_str().unwrap(), c["a"].as_str().unwrap(), &Query::from_json(&c["q"])).map_or(Value::Null, Value::String));
    check_all("embedded", g["emb"].as_array().unwrap(), g["embOut"].as_array().unwrap(), |s| embedded_lrc(s.as_str().unwrap()));
}

#[test]
fn small_query_helpers() {
    let g: Value = serde_json::from_str(include_str!("golden/providers3.json")).unwrap();
    for (i, (inp, want)) in g["ac"].as_array().unwrap().iter().zip(g["acOut"].as_array().unwrap()).enumerate() {
        assert_eq!(apple_clean(inp.as_str().unwrap()), want.as_str().unwrap(), "appleClean #{i}: {inp}");
    }
    for (i, (inp, want)) in g["sp"].as_array().unwrap().iter().zip(g["spOut"].as_array().unwrap()).enumerate() {
        assert_eq!(kugou_strip_paren(inp.as_str().unwrap()), want.as_str().unwrap(), "stripParen #{i}: {inp}");
    }
    for (i, (inp, want)) in g["names"].as_array().unwrap().iter().zip(g["namesOut"].as_array().unwrap()).enumerate() {
        assert_eq!(same_recording_name(inp[0].as_str().unwrap(), inp[1].as_str().unwrap()), want.as_bool().unwrap(), "sameName #{i}: {inp}");
    }
}

#[test]
fn portato_filter_matches_original() {
    let cases: Value = serde_json::from_str(include_str!("golden/providers4.json")).unwrap();
    let mut bad = Vec::new();
    for (i, c) in cases.as_array().unwrap().iter().enumerate() {
        let got = provider_op(18, c["body"].as_str().unwrap(), &c["q"].to_string());
        if !same(&got, &c["r"]) {
            bad.push(format!("#{i} {}\n want {}\n got  {}", c["body"], c["r"], got));
        }
    }
    assert!(bad.is_empty(), "{} differ; first:\n{}", bad.len(), bad.iter().take(2).cloned().collect::<Vec<_>>().join("\n---\n"));
}

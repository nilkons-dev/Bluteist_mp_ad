use blutheist_native::analysis::analyse_buffer;
use serde_json::Value;

fn synth(c: &Value) -> Vec<Vec<f32>> {
    let f = |k: &str| c[k].as_f64().unwrap();
    let (sr, ch) = (f("sr"), f("ch") as usize);
    let n = (sr * f("secs")).floor() as usize;
    let mut l = vec![0f32; n];
    let mut r = vec![0f32; if ch > 1 { n } else { 0 }];
    let mut s = f("seed") as u32;
    let mut rnd = || {
        s = s.wrapping_mul(1664525).wrapping_add(1013904223);
        s as f64 / 4294967296.0
    };
    let h0 = (sr * f("head")).floor() as i64;
    let t0 = n as i64 - (sr * f("tail")).floor() as i64;
    let beat = ((sr * 60.0 / f("bpm") + 0.5).floor() as i64).max(100);
    let kl = sr * 0.12;
    let half = beat / 2;
    let quiet_to = (sr * f("quiet")).floor() as i64;
    let (amp, noise) = (f("amp"), f("noise"));
    let sri = sr as i64;
    for i in 0..n as i64 {
        if i >= h0 && i < t0 {
            let pos = (i - h0) % beat;
            let e = (1.0 - pos as f64 / kl).max(0.0);
            let q = if i < quiet_to { 0.1 } else { 1.0 };
            let saw1 = ((i * 55) % sri) as f64 / sr * 2.0 - 1.0;
            let saw2 = ((i * 330) % sri) as f64 / sr * 2.0 - 1.0;
            let hat = if ((pos % half) as f64) < sr * 0.02 { 0.3 } else { 0.0 };
            let base = amp * q * (e * saw1 + hat * saw2);
            l[i as usize] = (base + noise * (rnd() - 0.5)) as f32;
            if ch > 1 {
                r[i as usize] = (base * 0.9 + noise * (rnd() - 0.5)) as f32;
            }
        }
    }
    if ch > 1 { vec![l, r] } else { vec![l] }
}

fn same(want: &Value, got: Option<f64>, what: &str, bad: &mut Vec<String>, idx: usize) {
    let ok = match (want, got) {
        (Value::Null, None) => true,
        (Value::String(s), Some(g)) => (s == "-Infinity" && g == f64::NEG_INFINITY) || (s == "Infinity" && g == f64::INFINITY),
        (w, Some(g)) if w.is_number() => {
            let a = w.as_f64().unwrap();
            (a - g).abs() <= 1e-9 * a.abs().max(1.0)
        }
        _ => false,
    };
    if !ok {
        bad.push(format!("case {idx} {what}: want {want} got {got:?}"));
    }
}

#[test]
fn analysis_matches_original() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Value = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/analysis.json")).unwrap()).unwrap();
    let mut bad = Vec::new();
    for (idx, case) in g.as_array().unwrap().iter().enumerate() {
        let data = synth(&case["c"]);
        let refs: Vec<&[f32]> = data.iter().map(|v| v.as_slice()).collect();
        let a = analyse_buffer(&refs, case["c"]["sr"].as_f64().unwrap());
        same(&case["head"], Some(a.head), "head", &mut bad, idx);
        same(&case["tail"], Some(a.tail), "tail", &mut bad, idx);
        same(&case["lufs"], a.lufs, "lufs", &mut bad, idx);
        same(&case["onset"], a.onset, "onset", &mut bad, idx);
        for (k, b) in [("intro", &a.intro), ("outro", &a.outro)] {
            let w = &case[k];
            if w.is_null() != b.is_none() {
                bad.push(format!("case {idx} {k}: want {w} got {b:?}"));
            } else if let Some(b) = b {
                same(&w["bpm"], Some(b.bpm), &format!("{k}.bpm"), &mut bad, idx);
                same(&w["at"], Some(b.at), &format!("{k}.at"), &mut bad, idx);
            }
        }
    }
    println!("{} cases, {} mismatches", g.as_array().unwrap().len(), bad.len());
    for b in bad.iter().take(30) {
        println!("  {b}");
    }
    assert!(bad.is_empty());
}

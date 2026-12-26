use blutheist_native::local_gain::track_gain_db_file;
use serde_json::Value;

#[test]
fn gain_matches_music_metadata() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Value = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/gain.json")).unwrap()).unwrap();
    let (mut ok, mut bad) = (0, Vec::new());
    for (name, v) in g.as_object().unwrap() {
        let want = v["db"].as_f64();
        let got = track_gain_db_file(&format!("{root}/tests/fixtures/gain/{name}"));
        let same = match (want, got) {
            (None, None) => true,
            (Some(a), Some(b)) => (a - b).abs() <= 1e-9 * a.abs().max(1.0),
            _ => false,
        };
        if same { ok += 1 } else { bad.push(format!("{name}: want {want:?} got {got:?} (err {:?})", v["err"])) }
    }
    println!("{ok} identical, {} different", bad.len());
    for b in &bad { println!("  {b}") }
    assert!(bad.is_empty());
}

use blutheist_native::local_gain::lyrics_candidates_file;
use serde_json::Value;

#[test]
fn lyrics_tags_match_music_metadata() {
    let root = env!("CARGO_MANIFEST_DIR");
    let g: Value = serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/golden/lyrics_tags.json")).unwrap()).unwrap();
    let mut bad = Vec::new();
    for (name, v) in g.as_object().unwrap() {
        let want: Vec<String> = v.as_array().unwrap().iter().map(|x| x.as_str().unwrap().to_string()).collect();
        let got = lyrics_candidates_file(&format!("{root}/tests/fixtures/lyrics/{name}"));
        if want != got {
            bad.push(format!("{name}: want {want:?} got {got:?}"));
        }
    }
    println!("{} files, {} different", g.as_object().unwrap().len(), bad.len());
    for b in &bad { println!("  {b}") }
    assert!(bad.is_empty());
}

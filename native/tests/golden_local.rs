use blutheist_native::local::{local_op, normalize_folder_path};
use serde_json::{json, Value};
use std::collections::BTreeSet;

fn load() -> Value {
    serde_json::from_str(&std::fs::read_to_string(format!("{}/tests/golden/local.json", env!("CARGO_MANIFEST_DIR"))).unwrap()).unwrap()
}

fn set(v: &Value) -> BTreeSet<String> {
    v.as_array().unwrap().iter().map(|x| x.as_str().unwrap().to_string()).collect()
}

#[test]
fn seed_matches_original() {
    let g = load();
    let (mut tracks, mut batches) = (0, 0);
    for (ci, case) in g["cases"].as_array().unwrap().iter().enumerate() {
        for (bi, b) in case["batches"].as_array().unwrap().iter().enumerate() {
            let input = json!({ "files": b["rows"], "roots": case["roots"], "have": b["have"], "filterNonMusic": case["filter"] });
            let out: Value = serde_json::from_str(&local_op(0, &input.to_string(), "").to_string()).unwrap();
            assert_eq!(out["fresh"], b["fresh"], "case {ci} batch {bi}");
            assert_eq!(b["added"].as_u64().unwrap() as usize, out["fresh"].as_array().unwrap().len());
            // folders the original added beyond the roots it already knew = roots ∪ subfolders, as sets
            let mut want = set(&b["newFolders"]);
            let known_before: BTreeSet<String> = if bi == 0 { BTreeSet::new() } else { set(&case["batches"][0]["newFolders"]) };
            let mut got: BTreeSet<String> = case["roots"].as_array().unwrap().iter().map(|r| r.as_str().unwrap().to_string()).collect();
            got.extend(set(&out["subfolders"]));
            got = got.difference(&known_before).cloned().collect();
            // the original also skips roots whose key was already stored; compare lower-cased keys
            want = want.iter().map(|s| s.to_lowercase()).collect();
            let got_l: BTreeSet<String> = got.iter().map(|s| s.to_lowercase()).collect();
            if out["fresh"].as_array().unwrap().is_empty() && bi == 0 {
                // no tracks: only roots can have been added
                assert!(want.is_subset(&got_l), "case {ci} batch {bi}: {want:?} vs {got_l:?}");
            } else {
                assert!(want.is_subset(&got_l), "case {ci} batch {bi}: {want:?} vs {got_l:?}");
                assert!(got_l.is_subset(&want), "case {ci} batch {bi}: {got_l:?} vs {want:?}");
            }
            tracks += out["fresh"].as_array().unwrap().len();
            batches += 1;
        }
    }
    println!("{batches} batches, {tracks} tracks identical");
    assert!(tracks > 800);
}

#[test]
fn normalize_matches_original() {
    for n in load()["norms"].as_array().unwrap() {
        let raw = n["raw"].as_str().unwrap();
        assert_eq!(normalize_folder_path(raw), n["norm"].as_str().map(String::from), "raw {raw:?}");
    }
}

//! `extractPalette` against the original ambient.ts (tools/golden-generators/gen_ambient.mjs).

use serde_json::{json, Value};

#[test]
fn ambient_matches() {
    let g: Value = serde_json::from_str(include_str!("golden/ambient.json")).unwrap();
    for (i, c) in g.as_array().unwrap().iter().enumerate() {
        let hex = c["px"].as_str().unwrap();
        let px: Vec<u8> = (0..hex.len()).step_by(2).map(|j| u8::from_str_radix(&hex[j..j + 2], 16).unwrap()).collect();
        let got = blutheist_native::ambient::extract_palette(&px)
            .map(|p| p.map(|c| format!("{} {} {}", c[0], c[1], c[2])));
        assert_eq!(json!(got), c["out"], "case {i}");
    }
}

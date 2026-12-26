//! lib/artwork.ts against the original (tools/golden-generators/gen_artwork.mjs).

use blutheist_native::artwork::*;
use serde_json::Value;

#[test]
fn artwork_matches() {
    let g: Value = serde_json::from_str(include_str!("golden/artwork.json")).unwrap();
    for c in g.as_array().unwrap() {
        let url = c["url"].as_str().unwrap();
        let s = |k: &str| c[k].as_str().unwrap();
        assert_eq!(artwork_url_ok(url), c["ok"].as_bool().unwrap(), "ok {url:?}");
        assert_eq!(upgrade_artwork(url, c["target"].as_u64().unwrap() as u32), s("up"), "up {url:?}");
        assert_eq!(wide_artwork(url), s("wide"), "wide {url:?}");
        assert_eq!(spotify_hi_res(url, false), s("hi"), "hi {url:?}");
        assert_eq!(spotify_hi_res(url, true), s("hiP"), "hiP {url:?}");
    }
}

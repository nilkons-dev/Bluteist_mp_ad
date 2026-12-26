//! Cover colours against the original coverColor.ts / palette.ts (tools/golden-generators/gen_color.mjs).
//! Bytes must match exactly; OKLab floats within 1e-9 (libm differs from V8 in the last bits).

use blutheist_native::color::*;
use serde_json::{json, Value};

fn close(a: f64, b: f64, what: &str) {
    assert!((a - b).abs() < 1e-9, "{what}: {a} != {b}");
}

fn check_lch(got: Option<Lch>, want: &Value, what: &str) {
    if want.is_null() {
        assert!(got.is_none(), "{what}: expected null");
        return;
    }
    let g = got.unwrap_or_else(|| panic!("{what}: missing"));
    let w = |k: &str| want[k].as_f64().unwrap();
    close(g.l, w("l"), what);
    close(g.c, w("c"), what);
    if w("c") > 1e-6 {
        // the hue of a grey is rounding noise
        let d = (g.h - w("h")).abs();
        assert!(d.min(360.0 - d) < 1e-6, "{what}: hue {} != {}", g.h, w("h"));
    }
}

fn triplets(p: [Rgb; 9]) -> Value {
    json!(p.iter().map(|c| format!("{} {} {}", c[0], c[1], c[2])).collect::<Vec<_>>())
}

#[test]
fn covers_match() {
    let g: Value = serde_json::from_str(include_str!("golden/color.json")).unwrap();
    for (i, c) in g["covers"].as_array().unwrap().iter().enumerate() {
        let hex = c["px"].as_str().unwrap();
        let px: Vec<u8> = (0..hex.len()).step_by(2).map(|j| u8::from_str_radix(&hex[j..j + 2], 16).unwrap()).collect();
        let read = read_cover(&px, c["w"].as_u64().unwrap() as usize, c["h"].as_u64().unwrap() as usize);
        let want = &c["read"];
        assert_eq!(read.is_none(), want.is_null(), "cover {i}: null");
        if let Some(r) = &read {
            close(r.lightness, want["lightness"].as_f64().unwrap(), "lightness");
            close(r.colored, want["colored"].as_f64().unwrap(), "colored");
            check_lch(r.main, &want["main"], &format!("cover {i} main"));
            check_lch(r.vivid, &want["vivid"], &format!("cover {i} vivid"));
            check_lch(Some(r.edge), &want["edge"], &format!("cover {i} edge"));
        }
        close(glow_brightness(read.as_ref()), c["glow"].as_f64().unwrap(), "glow");
        let p = cover_palette(read.as_ref());
        assert_eq!(json!({"background": p.background, "wash": p.wash, "elevated": p.elevated, "accent": p.accent}), c["cover"], "cover {i} palette");
        assert_eq!(triplets(artwork_palette(read.as_ref(), false)), c["dark"], "cover {i} dark");
        assert_eq!(triplets(artwork_palette(read.as_ref(), true)), c["light"], "cover {i} light");
        // the JNI round trip keeps the palette
        if let Some(r) = &read {
            let back = unpack(&pack(r)).unwrap();
            assert_eq!(artwork_palette(Some(&back), false), artwork_palette(Some(r), false), "cover {i} packed");
        }
    }
}

#[test]
fn lch_to_rgb_matches() {
    let g: Value = serde_json::from_str(include_str!("golden/color.json")).unwrap();
    for c in g["lch"].as_array().unwrap() {
        let f = |k: &str| c[k].as_f64().unwrap();
        assert_eq!(json!(lch_to_rgb(f("l"), f("c"), f("h"))), c["rgb"], "{c}");
    }
}

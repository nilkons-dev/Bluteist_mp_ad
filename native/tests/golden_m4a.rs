use blutheist_native::m4a::{tag_m4a, Tags};
use serde_json::Value;

fn fnv(b: &[u8]) -> String {
    let mut h: u64 = 0xcbf29ce484222325;
    for x in b {
        h ^= *x as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    format!("{h:016x}")
}

fn fixture(name: &str) -> Vec<u8> {
    std::fs::read(format!("{}/tests/fixtures/m4a/{name}", env!("CARGO_MANIFEST_DIR"))).unwrap()
}

fn hex(s: &str) -> Vec<u8> {
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap()).collect()
}

fn apply(mut b: Vec<u8>, ops: &[Value]) -> Vec<u8> {
    for op in ops {
        if let Some(t) = op.get("t").and_then(|v| v.as_u64()) {
            b.truncate(t as usize);
        } else if let Some(x) = op.get("x").and_then(|v| v.as_array()) {
            let (i, v) = (x[0].as_u64().unwrap() as usize, x[1].as_u64().unwrap() as u8);
            if i < b.len() {
                b[i] ^= v;
            }
        } else if let Some(w) = op.get("w32").and_then(|v| v.as_array()) {
            let (i, v) = (w[0].as_u64().unwrap() as usize, w[1].as_u64().unwrap() as u32);
            if i + 4 <= b.len() {
                b[i..i + 4].copy_from_slice(&v.to_be_bytes());
            }
        }
    }
    b
}

#[test]
fn tagging_is_byte_identical_to_the_original() {
    let cases: Vec<Value> = serde_json::from_str(include_str!("golden/m4a.json")).unwrap();
    let (jpg, png) = (fixture("cover.jpg"), fixture("cover.png"));
    let (mut bad, mut ok, mut refused) = (Vec::new(), 0, 0);
    for (n, c) in cases.iter().enumerate() {
        let src = match c["fixture"].as_str() {
            Some(name) => fixture(name),
            None => hex(c["hex"].as_str().unwrap()),
        };
        let input = apply(src, c["ops"].as_array().unwrap());
        let t = &c["tags"];
        let cover = match t["cover"].as_str() {
            Some("jpg") => Some((jpg.as_slice(), false)),
            Some("png") => Some((png.as_slice(), true)),
            _ => None,
        };
        let tags = Tags { title: t["title"].as_str().unwrap(), artist: t["artist"].as_str().unwrap(), album: t["album"].as_str(), cover };
        let mut out = tag_m4a(&input, &tags);
        if c["twice"].as_bool().unwrap() {
            if let Ok(first) = &out {
                let again = Tags { title: &format!("{} II", t["title"].as_str().unwrap()), artist: tags.artist, album: None, cover };
                out = tag_m4a(first, &again);
            }
        }
        let want = &c["res"];
        let want_ok = want["ok"].as_bool().unwrap();
        match (&out, want_ok) {
            (Ok(o), true) => {
                ok += 1;
                if o.len() as u64 != want["len"].as_u64().unwrap() || fnv(o) != want["fnv"].as_str().unwrap() {
                    bad.push(format!("#{n} {:?} ops {}: output differs (len {} want {})", c["fixture"], c["ops"], o.len(), want["len"]));
                }
            }
            (Err(_), false) => refused += 1,
            (Ok(_), false) => bad.push(format!("#{n} {:?} ops {}: original refused, port accepted", c["fixture"], c["ops"])),
            (Err(e), true) => bad.push(format!("#{n} {:?} ops {}: original accepted, port refused ({e})", c["fixture"], c["ops"])),
        }
    }
    println!("{ok} identical outputs, {refused} identical refusals");
    assert!(bad.is_empty(), "{} differ; first:\n{}", bad.len(), bad.iter().take(5).cloned().collect::<Vec<_>>().join("\n"));
}

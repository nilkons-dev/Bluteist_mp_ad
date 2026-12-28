//! Deterministic randomness (src/lib/recs/seeded.ts): FNV-1a 32-bit, Mulberry32 and a seeded Fisher-Yates.
//! Every operation reproduces JS 32-bit integer semantics (`Math.imul`, `>>>`, `|0`).

/// FNV-1a over the string's UTF-16 code units (JS `charCodeAt`).
pub fn hash32(input: &str) -> u32 {
    let mut h: u32 = 0x811c9dc5;
    for u in input.encode_utf16() {
        h ^= u as u32;
        h = h.wrapping_mul(0x01000193);
    }
    h
}

pub fn day_bucket(now_ms: f64) -> f64 {
    (now_ms / 86_400_000.0).floor()
}

pub struct Mulberry32 {
    a: i32,
}

impl Mulberry32 {
    pub fn new(seed: u32) -> Self {
        Self { a: seed as i32 }
    }

    pub fn next_f64(&mut self) -> f64 {
        self.a = self.a.wrapping_add(0x6d2b79f5);
        let a = self.a;
        let mut t = (a ^ ((a as u32) >> 15) as i32).wrapping_mul(1 | a);
        t = t.wrapping_add((t ^ ((t as u32) >> 7) as i32).wrapping_mul(61 | t)) ^ t;
        ((t ^ ((t as u32) >> 14) as i32) as u32) as f64 / 4294967296.0
    }
}

/// Fisher-Yates with a seeded PRNG — same seed, same order, always.
pub fn seeded_shuffle<T: Clone>(items: &[T], seed: u32) -> Vec<T> {
    let mut out = items.to_vec();
    let mut rng = Mulberry32::new(seed);
    let mut i = out.len();
    while i > 1 {
        i -= 1;
        let j = (rng.next_f64() * (i as f64 + 1.0)).floor() as usize;
        out.swap(i, j);
    }
    out
}

/// Normalised 0..1 hash of a string + seed — tie-breaks and daily rotation.
pub fn seeded_unit(key: &str, seed: i32) -> f64 {
    Mulberry32::new((hash32(key) as i32 ^ seed) as u32).next_f64()
}

//! The two dominant colours of an artwork: 1:1 port of `extractPalette` in `src/lib/ambient.ts`.
//! The bucket sums are a JS `Float32Array`: added in f64, stored back as f32.

pub type Rgb = [u8; 3];

const BINS: usize = 18;

fn js_round(x: f64) -> f64 {
    (x + 0.5).floor()
}

fn add(slot: &mut f32, v: f64) {
    *slot = (*slot as f64 + v) as f32;
}

/// `rgba`: 4 bytes a pixel (alpha ignored, as in the original). None = no usable pixel.
pub fn extract_palette(rgba: &[u8]) -> Option<[Rgb; 2]> {
    let (mut score, mut r_sum, mut g_sum, mut b_sum, mut w_sum) = ([0f32; BINS], [0f32; BINS], [0f32; BINS], [0f32; BINS], [0f32; BINS]);
    for px in rgba.chunks_exact(4) {
        let (r, g, b) = (px[0] as f64 / 255.0, px[1] as f64 / 255.0, px[2] as f64 / 255.0);
        let max = r.max(g).max(b);
        let min = r.min(g).min(b);
        let lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        let sat = if max == 0.0 { 0.0 } else { (max - min) / max };
        if lum < 0.08 || lum > 0.95 {
            continue;
        }
        let mut h = 0.0;
        if max != min {
            let d = max - min;
            h = if max == r {
                ((g - b) / d + if g < b { 6.0 } else { 0.0 }) / 6.0
            } else if max == g {
                ((b - r) / d + 2.0) / 6.0
            } else {
                ((r - g) / d + 4.0) / 6.0
            };
        }
        let bin = ((h * BINS as f64).floor() as usize).min(BINS - 1);
        let w = sat.powf(1.25) * (0.35 + 0.65 * (1.0 - (lum - 0.45).abs() * 1.6)) + 0.02;
        add(&mut score[bin], w);
        add(&mut r_sum[bin], r * w);
        add(&mut g_sum[bin], g * w);
        add(&mut b_sum[bin], b * w);
        add(&mut w_sum[bin], w);
    }

    let mut first = 0;
    for i in 1..BINS {
        if score[i] > score[first] {
            first = i;
        }
    }
    if w_sum[first] == 0.0 {
        return None;
    }
    // secondary: strongest bucket at least 3 hue steps away
    let mut second: Option<usize> = None;
    for i in 0..BINS {
        if w_sum[i] == 0.0 || i == first {
            continue;
        }
        let gap = i.abs_diff(first);
        if gap.min(BINS - gap) < 3 {
            continue;
        }
        if second.map_or(true, |s| score[i] > score[s]) {
            second = Some(i);
        }
    }
    let avg = |i: usize| {
        let w = if w_sum[i] == 0.0 { 1.0 } else { w_sum[i] as f64 };
        let to = |v: f32| js_round((v as f64 / w) * 255.0).clamp(28.0, 255.0) as u8;
        [to(r_sum[i]), to(g_sum[i]), to(b_sum[i])]
    };
    Some([avg(first), second.map_or_else(|| shift(first), avg)])
}

/// Desaturated companion of the primary hue bucket.
fn shift(bin: usize) -> Rgb {
    let h = ((bin + 4) % BINS) as f64 / BINS as f64;
    let (s, l) = (0.42, 0.34);
    let q: f64 = l * (1.0 + s);
    let p: f64 = 2.0 * l - q;
    let channel = |mut t: f64| {
        if t < 0.0 {
            t += 1.0;
        }
        if t > 1.0 {
            t -= 1.0;
        }
        let v = if t < 1.0 / 6.0 {
            p + (q - p) * 6.0 * t
        } else if t < 1.0 / 2.0 {
            q
        } else if t < 2.0 / 3.0 {
            p + (q - p) * (2.0 / 3.0 - t) * 6.0
        } else {
            p
        };
        js_round(v * 255.0) as u8
    };
    [channel(h + 1.0 / 3.0), channel(h), channel(h - 1.0 / 3.0)]
}

//! Cover colours: 1:1 port of `src/lib/coverColor.ts` and the pure part of `src/lib/palette.ts` (`toPalette`,
//! the neutral palettes). Pixels are read once per cover, never per frame.

use std::f64::consts::PI;

pub type Rgb = [u8; 3];

#[derive(Clone, Copy, Debug)]
pub struct Lch {
    pub l: f64,
    pub c: f64,
    pub h: f64,
}

#[derive(Clone, Debug)]
pub struct CoverRead {
    pub lightness: f64,
    pub colored: f64,
    pub main: Option<Lch>,
    pub vivid: Option<Lch>,
    pub edge: Lch,
}

fn to_linear(v: u8) -> f64 {
    let c = v as f64 / 255.0;
    if c <= 0.04045 { c / 12.92 } else { ((c + 0.055) / 1.055).powf(2.4) }
}

fn linear_to_oklab(r: f64, g: f64, b: f64) -> (f64, f64, f64) {
    let l = (0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b).cbrt();
    let m = (0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b).cbrt();
    let s = (0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b).cbrt();
    (
        0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
    )
}

fn oklab_to_linear(l0: f64, a: f64, b: f64) -> [f64; 3] {
    let l = (l0 + 0.3963377774 * a + 0.2158037573 * b).powf(3.0);
    let m = (l0 - 0.1055613458 * a - 0.0638541728 * b).powf(3.0);
    let s = (l0 - 0.0894841775 * a - 1.291485548 * b).powf(3.0);
    [
        4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
    ]
}

/// JS `Math.round` for the non-negative values used here.
fn js_round(x: f64) -> u8 {
    (x + 0.5).floor().clamp(0.0, 255.0) as u8
}

fn encode(c: f64) -> u8 {
    let v = if c <= 0.0031308 { 12.92 * c } else { 1.055 * c.powf(1.0 / 2.4) - 0.055 };
    js_round(v.clamp(0.0, 1.0) * 255.0)
}

pub fn lch_to_rgb(l: f64, c: f64, h: f64) -> Rgb {
    let rad = (h * PI) / 180.0;
    let at = |chroma: f64| oklab_to_linear(l, chroma * rad.cos(), chroma * rad.sin());
    let fits = |x: &[f64; 3]| x.iter().all(|&v| v >= -1e-4 && v <= 1.0 + 1e-4);
    let mut rgb = at(c);
    if !fits(&rgb) {
        let mut lo = 0.0;
        let mut hi = c;
        for _ in 0..18 {
            let mid = (lo + hi) / 2.0;
            if fits(&at(mid)) { lo = mid } else { hi = mid }
        }
        rgb = at(lo);
    }
    [encode(rgb[0]), encode(rgb[1]), encode(rgb[2])]
}

const CHROMA_FROM: f64 = 0.03;
const CHROMA_FULL: f64 = 0.06;
const DARK: f64 = 0.12;
const COLORED_MIN: f64 = 0.06;
const BINS: usize = 36;

fn score(share: f64, chroma: f64) -> f64 {
    let cam = chroma * 370.0;
    70.0 * share + (cam - 48.0) * (if cam < 48.0 { 0.1 } else { 0.3 })
}

fn hue_deg(a: f64, b: f64) -> f64 {
    ((b.atan2(a) * 180.0) / PI + 360.0) % 360.0
}

/// `rgba` holds `width * height` pixels of 4 bytes; None when nothing is left to read.
pub fn read_cover(rgba: &[u8], width: usize, height: usize) -> Option<CoverRead> {
    if rgba.len() < width.checked_mul(height)?.checked_mul(4)? {
        return None;
    }
    let mut lin = [0f64; 256];
    for (i, v) in lin.iter_mut().enumerate() {
        *v = to_linear(i as u8);
    }
    let (mut area, mut sum_a, mut sum_b, mut sum_l, mut sum_c) = ([0f64; BINS], [0f64; BINS], [0f64; BINS], [0f64; BINS], [0f64; BINS]);
    let (mut counted, mut colored, mut all_l) = (0u64, 0f64, 0f64);
    let edge_from = (height as f64 * 0.82).floor() as usize;
    let (mut edge_l, mut edge_a, mut edge_b, mut edge_n) = (0f64, 0f64, 0f64, 0u64);
    for y in 0..height {
        for x in 0..width {
            let i = (y * width + x) * 4;
            if rgba[i + 3] < 128 {
                continue;
            }
            let (l, a, b) = linear_to_oklab(lin[rgba[i] as usize], lin[rgba[i + 1] as usize], lin[rgba[i + 2] as usize]);
            counted += 1;
            all_l += l;
            if y >= edge_from {
                edge_l += l;
                edge_a += a;
                edge_b += b;
                edge_n += 1;
            }
            let c = a.hypot(b);
            if l < DARK || c <= CHROMA_FROM {
                continue;
            }
            let t = ((c - CHROMA_FROM) / (CHROMA_FULL - CHROMA_FROM)).min(1.0);
            let w = t * t * (3.0 - 2.0 * t);
            colored += w;
            let bin = ((hue_deg(a, b) / 360.0) * BINS as f64).floor() as usize % BINS;
            area[bin] += w;
            sum_a[bin] += a * w;
            sum_b[bin] += b * w;
            sum_l[bin] += l * w;
            sum_c[bin] += c * w;
        }
    }
    if counted == 0 {
        return None;
    }
    let edge = if edge_n > 0 {
        let n = edge_n as f64;
        let (l, a, b) = (edge_l / n, edge_a / n, edge_b / n);
        Lch { l, c: a.hypot(b), h: hue_deg(a, b) }
    } else {
        Lch { l: 0.2, c: 0.0, h: 0.0 }
    };
    let share = colored / counted as f64;
    let lightness = all_l / counted as f64;
    let grey = CoverRead { lightness, colored: share, main: None, vivid: None, edge };
    if share < COLORED_MIN {
        return Some(grey);
    }
    // A hue family: a bin and its neighbours (30 degrees). Returns (n, a, b, l, c).
    let family = |bin: usize| {
        let (mut n, mut a, mut bb, mut l, mut c) = (0f64, 0f64, 0f64, 0f64, 0f64);
        for d in [BINS - 1, 0, 1] {
            let k = (bin + d) % BINS;
            n += area[k];
            a += sum_a[k];
            bb += sum_b[k];
            l += sum_l[k];
            c += sum_c[k];
        }
        (n, a, bb, l, c)
    };
    let as_lch = |bin: usize| {
        let (n, a, bb, l, c) = family(bin);
        Lch { l: l / n, c: c / n, h: hue_deg(a, bb) }
    };
    let (mut main, mut main_score) = (None, f64::NEG_INFINITY);
    let (mut vivid, mut vivid_score) = (None, f64::NEG_INFINITY);
    for b in 0..BINS {
        if area[b] == 0.0 {
            continue;
        }
        let (n, _, _, _, c_sum) = family(b);
        let s = n / counted as f64;
        if s < 0.01 {
            continue;
        }
        let c = c_sum / n;
        let ms = score(s, c);
        if ms > main_score {
            main_score = ms;
            main = Some(b);
        }
        let vs = if s >= 0.015 { c * c * s.sqrt() } else { f64::NEG_INFINITY };
        if vs > vivid_score {
            vivid_score = vs;
            vivid = Some(b);
        }
    }
    let Some(main) = main else { return Some(grey) };
    Some(CoverRead { main: Some(as_lch(main)), vivid: Some(as_lch(vivid.unwrap_or(main))), ..grey })
}

pub fn glow_brightness(read: Option<&CoverRead>) -> f64 {
    match read {
        None => 0.62,
        Some(r) => (0.62 - (r.lightness - 0.6) * 0.45).min(0.62).max(0.45),
    }
}

fn dark_chroma(c: f64, h: f64, cap: f64) -> f64 {
    if (35.0..=115.0).contains(&h) && c < 0.1 {
        return (c * 0.2).min(0.012);
    }
    c.min(cap)
}

#[derive(Clone, Copy, Debug)]
pub struct CoverPalette {
    pub background: Rgb,
    pub wash: Rgb,
    pub elevated: Rgb,
    pub accent: Rgb,
}

fn grey(l: f64) -> Rgb {
    lch_to_rgb(l, 0.0, 0.0)
}

pub fn cover_palette(read: Option<&CoverRead>) -> CoverPalette {
    let wash = match read.map(|r| r.edge) {
        Some(e) => lch_to_rgb((0.2 + e.l * 0.15).max(0.22).min(0.34), dark_chroma(e.c * 0.9, e.h, 0.09), e.h),
        None => grey(0.22),
    };
    let Some((read, main)) = read.and_then(|r| r.main.map(|m| (r, m))) else {
        return CoverPalette { background: grey(0.22), wash, elevated: grey(0.33), accent: [255, 255, 255] };
    };
    let amount = 0.55 + 0.45 * ((read.colored - COLORED_MIN) / 0.3).max(0.0).min(1.0);
    let c = dark_chroma(main.c * amount, main.h, 0.13);
    let vivid = read.vivid.unwrap_or(main);
    CoverPalette {
        background: lch_to_rgb(0.235, (c * 0.6).min(0.07), main.h),
        wash,
        elevated: lch_to_rgb(0.36, c, main.h),
        accent: lch_to_rgb(0.8, vivid.c.max(0.08).min(0.15), vivid.h),
    }
}

fn mix(a: Rgb, b: Rgb, t: f64) -> Rgb {
    let m = |i: usize| js_round(a[i] as f64 + (b[i] as f64 - a[i] as f64) * t);
    [m(0), m(1), m(2)]
}

const CREAM: Rgb = [250, 247, 240];
const BLACK: Rgb = [0, 0, 0];

/// `ArtworkPalette` in order: background, wash, elevated, accent, onBackground, onBackgroundVariant, divider, glow, end.
/// `None` = no cover, or one that can't be read (the neutral palettes).
pub fn artwork_palette(read: Option<&CoverRead>, light: bool) -> [Rgb; 9] {
    let Some(read) = read else {
        return if light {
            [CREAM, CREAM, [255, 253, 248], [17, 17, 19], [17, 17, 19], [92, 92, 98], BLACK, [226, 222, 212], [246, 242, 233]]
        } else {
            [[13, 13, 15], [13, 13, 15], [28, 28, 30], [255; 3], [255; 3], [142, 142, 147], [31, 31, 31], [60, 60, 66], [5, 5, 6]]
        };
    };
    let p = cover_palette(Some(read));
    let glow = match read.vivid.or(read.main) {
        Some(v) => lch_to_rgb(if light { 0.8 } else { 0.5 }, (v.c * 1.1).max(0.05).min(0.2), v.h),
        None if light => [226, 222, 212],
        None => [60, 60, 66],
    };
    if light {
        let bg = mix(mix(p.background, glow, 0.35), CREAM, 0.8);
        return [
            bg,
            mix(mix(p.wash, glow, 0.4), CREAM, 0.7),
            mix(p.elevated, CREAM, 0.88),
            mix(p.accent, BLACK, 0.55),
            [17, 17, 19],
            [92, 92, 98],
            BLACK,
            glow,
            mix(bg, CREAM, 0.55),
        ];
    }
    [p.background, p.wash, p.elevated, p.accent, [255; 3], [204, 204, 204], [31, 31, 31], glow, mix(p.background, BLACK, 0.55)]
}

/// Flat form for JNI: [lightness, colored, glowBrightness, hasMain, main l c h, vivid l c h, edge l c h].
pub const READ_LEN: usize = 13;

pub fn pack(r: &CoverRead) -> [f64; READ_LEN] {
    let z = Lch { l: 0.0, c: 0.0, h: 0.0 };
    let (m, v) = (r.main.unwrap_or(z), r.vivid.unwrap_or(z));
    let has = if r.main.is_some() { 1.0 } else { 0.0 };
    [r.lightness, r.colored, glow_brightness(Some(r)), has, m.l, m.c, m.h, v.l, v.c, v.h, r.edge.l, r.edge.c, r.edge.h]
}

pub fn unpack(a: &[f64]) -> Option<CoverRead> {
    if a.len() != READ_LEN {
        return None;
    }
    let lch = |i: usize| Lch { l: a[i], c: a[i + 1], h: a[i + 2] };
    let has = a[3] != 0.0;
    Some(CoverRead { lightness: a[0], colored: a[1], main: has.then(|| lch(4)), vivid: has.then(|| lch(7)), edge: lch(10) })
}

//! Song analysis — a line-for-line port of `analyseBuffer` in the original `src/lib/analysis.ts`:
//! silent edges, music onset, BS.1770 integrated loudness and the intro/outro beat grids.
//! Arithmetic mirrors JS exactly: samples are f32 (Float32Array) read as f64, the onset envelope is
//! stored back as f32, `Math.round` is floor(x + 0.5). Verified against the original by golden test.

#[derive(Debug, Clone, PartialEq)]
pub struct Beat {
    pub bpm: f64,
    pub at: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Analysis {
    pub head: f64,
    pub tail: f64,
    pub lufs: Option<f64>,
    pub onset: Option<f64>,
    pub intro: Option<Beat>,
    pub outro: Option<Beat>,
}

fn js_round(x: f64) -> f64 {
    (x + 0.5).floor()
}

fn high_shelf(f0: f64, db_gain: f64, q: f64, fs: f64) -> [f64; 5] {
    let k = (std::f64::consts::PI * f0 / fs).tan();
    let vh = 10f64.powf(db_gain / 20.0);
    let vb = vh.powf(0.4996667741545416);
    let a0 = 1.0 + k / q + k * k;
    [
        (vh + (vb * k) / q + k * k) / a0,
        (2.0 * (k * k - vh)) / a0,
        (vh - (vb * k) / q + k * k) / a0,
        (2.0 * (k * k - 1.0)) / a0,
        (1.0 - k / q + k * k) / a0,
    ]
}

fn high_pass(f0: f64, q: f64, fs: f64) -> [f64; 5] {
    let k = (std::f64::consts::PI * f0 / fs).tan();
    let a0 = 1.0 + k / q + k * k;
    [1.0, -2.0, 1.0, (2.0 * (k * k - 1.0)) / a0, (1.0 - k / q + k * k) / a0]
}

/// Onset strength of the L/R mix over samples [from, to): one f32 per hop. None under 64 frames.
fn onset_envelope(chans: &[&[f32]], from: i64, to: i64, hop: i64) -> Option<Vec<f32>> {
    let win = hop * 2;
    let frames = ((to - from - win) as f64 / hop as f64).floor() as i64;
    if frames < 64 {
        return None;
    }
    let left = chans[0];
    let right = chans.get(1).copied();
    let mut onset = vec![0f32; (frames - 1) as usize];
    let mut prev = 0f64;
    for f in 0..frames {
        let mut sum = 0f64;
        let base = from + f * hop;
        for i in base..base + win {
            let v = match right {
                Some(r) => (left[i as usize] as f64 + r[i as usize] as f64) / 2.0,
                None => left[i as usize] as f64,
            };
            sum += v * v;
        }
        let energy = (sum / win as f64).sqrt();
        if f > 0 {
            onset[(f - 1) as usize] = (energy - prev).max(0.0) as f32;
        }
        prev = energy;
    }
    Some(onset)
}

fn fold_bpm(mut bpm: f64) -> f64 {
    while bpm < 85.0 {
        bpm *= 2.0;
    }
    while bpm > 180.0 {
        bpm /= 2.0;
    }
    bpm
}

/// Coarse tempo from an onset envelope's autocorrelation, folded into 85..180 BPM.
fn autocorr_tempo(env: &[f32], fps: f64) -> Option<(f64, f64)> {
    let mut mean = 0f64;
    for v in env {
        mean += *v as f64;
    }
    mean = mean / (env.len().max(1) as f64);
    if mean == 0.0 || mean.is_nan() {
        mean = 1e-9;
    }
    let onset: Vec<f32> = env.iter().map(|v| (*v as f64 - mean) as f32).collect();
    let min_lag = ((60.0 / 220.0) * fps).floor() as usize;
    let max_lag = ((60.0 / 50.0) * fps).ceil() as usize;
    let mut best_lag = 0usize;
    let mut best_val = 0f64;
    let mut sum_sq = 0f64;
    for v in &onset {
        sum_sq += (*v as f64) * (*v as f64);
    }
    if sum_sq <= 0.0 {
        return None;
    }
    let len = onset.len();
    let denom = (sum_sq * sum_sq).sqrt();
    let mut lag = min_lag;
    while lag <= max_lag && lag < len {
        let mut dot = 0f64;
        for f in 0..len - lag {
            dot += (onset[f] as f64) * (onset[f + lag] as f64);
        }
        let norm = dot / denom * len as f64;
        let bpm = fold_bpm((60.0 * fps) / lag as f64);
        let weight = if (85.0..=180.0).contains(&bpm) { 1.0 } else { 0.55 };
        let val = norm * weight;
        if val > best_val {
            best_val = val;
            best_lag = lag;
        }
        lag += 1;
    }
    if best_lag == 0 {
        return None;
    }
    let bpm = fold_bpm((60.0 * fps) / best_lag as f64);
    let confidence = best_val.max(0.0).min(1.0);
    if confidence < 0.08 {
        return None;
    }
    Some((bpm, confidence))
}

fn music_onset(chans: &[&[f32]], sr: f64) -> Option<f64> {
    let limit_sec = 75.0;
    let win = (sr * 0.5).floor() as usize;
    let total = (chans[0].len() as f64).min((sr * limit_sec).floor()) as usize;
    let windows = if win == 0 { 0 } else { total / win };
    if windows < 8 {
        return None;
    }
    let threshold = 0.055;
    let need = 4usize;
    let mut run = 0usize;
    let data = chans[0];
    let data2 = chans.get(1).copied();
    for w in 0..windows {
        let mut sum = 0f64;
        let base = w * win;
        let mut i = 0;
        while i < win {
            let v = match data2 {
                Some(d2) => (data[base + i] as f64 + d2[base + i] as f64) / 2.0,
                None => data[base + i] as f64,
            };
            sum += v * v;
            i += 2;
        }
        let rms = ((sum * 2.0) / win as f64).sqrt();
        if rms > threshold {
            run += 1;
            if run >= need {
                return Some(((w + 1 - need) * win) as f64 / sr);
            }
        } else {
            run = 0;
        }
    }
    None
}

fn beat_grid(chans: &[&[f32]], sr: f64, lo: i64, hi: i64, anchor: i64, first: bool) -> Option<Beat> {
    let hop = js_round(sr / 86.0) as i64;
    if hop < 1 {
        return None;
    }
    let from = (lo - 4 * hop).max(0);
    let env = onset_envelope(chans, from, (chans[0].len() as i64).min(hi + 4 * hop), hop)?;
    if !env.iter().any(|v| *v > 0.0) {
        return None;
    }
    let fps = sr / hop as f64;
    let (coarse_bpm, _) = autocorr_tempo(&env, fps)?;
    let p0 = (60.0 * fps) / coarse_bpm;
    let mut best = -1f64;
    let mut period = p0;
    let mut phase = 0f64;
    let len = env.len() as f64;
    for step in -30..=30 {
        let p = p0 * (1.0 + step as f64 / 1000.0);
        let mut ph = 0f64;
        while ph < p {
            let mut sum = 0f64;
            let mut count = 0f64;
            let mut x = ph;
            while x < len - 0.5 {
                sum += env[js_round(x) as usize] as f64;
                count += 1.0;
                x += p;
            }
            if sum / count > best {
                best = sum / count;
                period = p;
                phase = ph;
            }
            ph += 1.0;
        }
    }
    let a = (anchor - from) as f64 / hop as f64 - 2.5;
    let beat = phase
        + (if first { ((a - 0.5 - phase) / period).ceil() } else { ((a - phase) / period).ceil() - 1.0 }) * period;
    let mut at = beat;
    let mut peak = 0f64;
    let lo_f = (js_round(beat) - 2.0).max(0.0) as i64;
    let hi_f = (js_round(beat) + 2.0).min(len - 1.0) as i64;
    let mut f = lo_f;
    while f <= hi_f {
        let v = env[f as usize] as f64;
        if v > peak {
            peak = v;
            at = f as f64;
        }
        f += 1;
    }
    Some(Beat { bpm: (60.0 * fps) / period, at: ((from as f64 + (at + 2.5) * hop as f64) / sr).max(0.0) })
}

/// Everything `analyseTrack` reports for decoded channels (L/R used) at `sr` Hz.
pub fn analyse_buffer(channels: &[&[f32]], sr: f64) -> Analysis {
    let chans = &channels[..channels.len().min(2)];
    let n = chans[0].len();
    let sh = high_shelf(1681.974450955533, 3.999843853973347, 0.7071752369554196, sr);
    let hp = high_pass(38.13547087602444, 0.5003270373238773, sr);
    let (b0, b1, b2, a1, a2) = (sh[0], sh[1], sh[2], sh[3], sh[4]);
    let (c0, c1, c2, d1, d2) = (hp[0], hp[1], hp[2], hp[3], hp[4]);
    let sub = (sr / 10.0).floor() as usize;
    let mut energy = vec![0f64; if sub == 0 { 0 } else { n / sub }];
    let (mut first, mut last) = (n as i64, -1i64);
    if sub > 0 {
        for d in chans {
            let (mut x1, mut x2, mut y1, mut y2, mut z1, mut z2) = (0f64, 0f64, 0f64, 0f64, 0f64, 0f64);
            let (mut acc, mut k, mut j, mut dn) = (0f64, 0usize, 0usize, 1e-20f64);
            for i in 0..n {
                let s = d[i] as f64;
                if s > 0.008 || s < -0.008 {
                    if (i as i64) < first {
                        first = i as i64;
                    }
                    if (i as i64) > last {
                        last = i as i64;
                    }
                }
                dn = -dn;
                let x0 = s + dn;
                let y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
                let z0 = c0 * y0 + c1 * y1 + c2 * y2 - d1 * z1 - d2 * z2;
                x2 = x1;
                x1 = x0;
                y2 = y1;
                y1 = y0;
                z2 = z1;
                z1 = z0;
                acc += z0 * z0;
                k += 1;
                if k == sub {
                    energy[j] += acc;
                    j += 1;
                    acc = 0.0;
                    k = 0;
                }
            }
        }
    }
    let ni = n as i64;
    let margin = ((sr * 0.04).floor() as i64).max(1);
    let head_at = if last < 0 { 0 } else { (first - margin).max(0) };
    let end_at = if last < 0 { ni } else { ni.min(last + margin + 1) };

    let gated_mean = |floor: f64| -> f64 {
        let (mut sum, mut count) = (0f64, 0f64);
        let mut b = 0;
        while b + 4 <= energy.len() {
            let z = (energy[b] + energy[b + 1] + energy[b + 2] + energy[b + 3]) / (4.0 * sub as f64);
            if z > floor {
                sum += z;
                count += 1.0;
            }
            b += 1;
        }
        if count > 0.0 { sum / count } else { 0.0 }
    };
    let abs_gate = 10f64.powf((-70.0 + 0.691) / 10.0);
    let abs_mean = if sr >= 8000.0 && n as f64 >= sr { gated_mean(abs_gate) } else { 0.0 };
    let lufs = if abs_mean > 0.0 { Some(-0.691 + 10.0 * gated_mean(abs_gate.max(abs_mean / 10.0)).log10()) } else { None };

    let span = js_round(15.0 * sr) as i64;
    let onset = music_onset(chans, sr);
    let intro = beat_grid(chans, sr, head_at, end_at.min(head_at + span), head_at, true);
    let outro = beat_grid(chans, sr, head_at.max(end_at - span), end_at, end_at, false);
    Analysis { head: head_at as f64 / sr, tail: (ni - end_at) as f64 / sr, lufs, onset, intro, outro }
}

//! Live spectrum from the player's own PCM. Replaces Android's Visualizer (which needed RECORD_AUDIO).
//!
//! Band layout, weighting and normalisation are ported 1:1 from BlutheistNative.spectrumStart (the WebView build):
//! 30 log-spaced bands from 40 Hz to min(16 kHz, 0.47*sr); narrow (bass) bands interpolate between two bins, wide
//! bands mix peak and RMS; level = dB of the 8-bit-scale magnitude, tilted +3 dB/octave from 1 kHz, mapped
//! (db-4)/40 -> 0..100 with one decimal.

use std::f64::consts::PI;

/// FFT size. 2048 samples -> 1024 bins, the same capture size the Visualizer was asked for.
pub const FFT_SIZE: usize = 2048;
/// Visualizer reported magnitudes on an 8-bit scale; a full-scale sine reads about this on its bin.
const EIGHT_BIT_FULL_SCALE: f64 = 127.0;

fn fft(re: &mut [f64], im: &mut [f64]) {
    let n = re.len();
    let mut j = 0;
    for i in 1..n {
        let mut bit = n >> 1;
        while j & bit != 0 {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }
    let mut len = 2;
    while len <= n {
        let ang = -2.0 * PI / len as f64;
        let (wr, wi) = (ang.cos(), ang.sin());
        for start in (0..n).step_by(len) {
            let (mut cr, mut ci) = (1.0f64, 0.0f64);
            for k in 0..len / 2 {
                let (a, b) = (start + k, start + k + len / 2);
                let tr = re[b] * cr - im[b] * ci;
                let ti = re[b] * ci + im[b] * cr;
                re[b] = re[a] - tr;
                im[b] = im[a] - ti;
                re[a] += tr;
                im[a] += ti;
                let nr = cr * wr - ci * wi;
                ci = cr * wi + ci * wr;
                cr = nr;
            }
        }
        len <<= 1;
    }
}

/// `pcm`: mono samples in -1..1 (the most recent ones; zero-padded or truncated to FFT_SIZE).
/// Returns `bands` values in 0..100 (one decimal). Silence gives all zeros.
pub fn band_levels(pcm: &[f32], sample_rate: f32, bands: usize) -> Vec<f32> {
    let bands = bands.max(1);
    let sr = if sample_rate.is_finite() && sample_rate > 1000.0 { sample_rate as f64 } else { 44100.0 };
    // Digital silence (paused / between songs) draws no bars. Without this the +3 dB/octave tilt alone would lift the
    // treble bands off the floor.
    if pcm.iter().all(|s| !s.is_finite() || s.abs() < 1e-6) {
        return vec![0.0; bands];
    }
    let n = FFT_SIZE;
    let mut re = vec![0f64; n];
    let mut im = vec![0f64; n];
    let take = pcm.len().min(n);
    let src = &pcm[pcm.len() - take..];
    let mut win_sum = 0.0;
    for i in 0..n {
        let w = 0.5 - 0.5 * (2.0 * PI * i as f64 / (n as f64 - 1.0)).cos();
        win_sum += w;
        if i < take {
            let s = src[i] as f64;
            re[i] = if s.is_finite() { s.clamp(-1.0, 1.0) * w } else { 0.0 };
        }
    }
    fft(&mut re, &mut im);
    let bins = n / 2;
    // amplitude of a full-scale sine on its bin == 1.0, then scaled to the Visualizer's 8-bit range
    let mag: Vec<f64> = (0..bins)
        .map(|k| 2.0 * (re[k] * re[k] + im[k] * im[k]).sqrt() / win_sum * EIGHT_BIT_FULL_SCALE)
        .collect();

    let per_bin = sr / n as f64;
    let f0 = 40.0f64;
    let f1 = 16000.0f64.min(sr * 0.47);
    (0..bands)
        .map(|i| {
            let lo = f0 * (f1 / f0).powf(i as f64 / bands as f64);
            let hi = f0 * (f1 / f0).powf((i + 1) as f64 / bands as f64);
            let centre = (lo * hi).sqrt();
            let pa = lo / per_bin;
            let pb = hi / per_bin;
            let level = if pb - pa < 1.5 {
                let pos = (centre / per_bin).max(1.0);
                let k0 = (pos.floor() as usize).min(bins - 2);
                let t = (pos - k0 as f64).min(1.0);
                mag[k0] * (1.0 - t) + mag[k0 + 1] * t
            } else {
                let a = (pa.floor() as usize).max(1);
                let b = a.max(((pb.ceil() as usize).saturating_sub(1)).min(bins - 1));
                let (mut peak, mut sq) = (0.0f64, 0.0f64);
                for k in a..=b {
                    let m = mag[k];
                    if m > peak {
                        peak = m;
                    }
                    sq += m * m;
                }
                0.5 * peak + 0.5 * (sq / (b - a + 1) as f64).sqrt()
            };
            // The treble boost only lifts what is really there: added in full to near-silence it stood the
            // right-hand bars up in quiet passages with nothing playing in them.
            let raw = 20.0 * (level + 1.0).log10();
            let tilt = 3.0 * (centre / 1000.0).ln() / 2.0f64.ln();
            let db = raw + if tilt > 0.0 { tilt * (raw / 12.0).min(1.0) } else { tilt };
            let val = ((db - 4.0) / 40.0).clamp(0.0, 1.0) * 100.0;
            ((val * 10.0).round() / 10.0) as f32
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tone(hz: f64, sr: f64, n: usize, amp: f64) -> Vec<f32> {
        (0..n).map(|i| (amp * (2.0 * PI * hz * i as f64 / sr).sin()) as f32).collect()
    }

    #[test]
    fn silence_is_zero() {
        assert!(band_levels(&vec![0.0; FFT_SIZE], 44100.0, 30).iter().all(|&v| v == 0.0));
    }

    #[test]
    fn faint_noise_does_not_raise_the_treble() {
        // alternating-ish dither far below hearing, not digital silence
        let noise: Vec<f32> = (0..FFT_SIZE).map(|i| if (i * 7919) % 13 < 6 { 2e-5 } else { -2e-5 }).collect();
        let out = band_levels(&noise, 44100.0, 30);
        assert!(out.iter().all(|&v| v < 1.0), "{out:?}");
    }

    #[test]
    fn output_has_requested_length_and_range() {
        let out = band_levels(&tone(1000.0, 44100.0, FFT_SIZE, 0.9), 44100.0, 30);
        assert_eq!(out.len(), 30);
        assert!(out.iter().all(|&v| (0.0..=100.0).contains(&v)));
    }

    #[test]
    fn a_1khz_tone_peaks_in_the_1khz_band() {
        let out = band_levels(&tone(1000.0, 44100.0, FFT_SIZE, 0.9), 44100.0, 30);
        let (peak_i, peak) = out.iter().cloned().enumerate().fold((0, 0.0f32), |a, (i, v)| if v > a.1 { (i, v) } else { a });
        let (f0, f1) = (40.0f64, 16000.0f64);
        let centre = |i: usize| (f0 * (f1 / f0).powf((i as f64 + 0.5) / 30.0)) as f64;
        assert!(peak > 20.0, "peak {peak}");
        assert!((centre(peak_i) - 1000.0).abs() < 300.0, "peak band centre {}", centre(peak_i));
    }

    #[test]
    fn louder_is_not_quieter() {
        let q: f32 = band_levels(&tone(1000.0, 44100.0, FFT_SIZE, 0.05), 44100.0, 30).iter().sum();
        let l: f32 = band_levels(&tone(1000.0, 44100.0, FFT_SIZE, 0.9), 44100.0, 30).iter().sum();
        assert!(l > q);
    }

    #[test]
    fn short_empty_and_bad_input_never_panic() {
        assert_eq!(band_levels(&[0.1, 0.2, 0.3], 44100.0, 8).len(), 8);
        assert_eq!(band_levels(&[], 48000.0, 4).len(), 4);
        assert_eq!(band_levels(&[f32::NAN, f32::INFINITY], 0.0, 30).len(), 30);
        assert_eq!(band_levels(&vec![0.5; 10_000], 22050.0, 0).len(), 1);
    }
}

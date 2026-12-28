//! ReplayGain track gain from a file's tags — the part of `music-metadata` the original scan used
//! (`common.replaygain_track_gain.dB`). Formats: ID3v2.2/2.3/2.4, APEv2 footer, FLAC / Ogg Vorbis / Opus comments,
//! MP4 iTunes `----` atoms. Priority between tag kinds and "last one of a kind wins" follow music-metadata's collector.

use crate::jsutil::js_trim;
use std::io::{Read, Seek, SeekFrom};

const MAX_TAG: u64 = 16 * 1024 * 1024;

fn js_parse_float(s: &str) -> f64 {
    let t = s.trim_start_matches(crate::jsutil::is_js_space);
    let b = t.as_bytes();
    let mut i = 0;
    if i < b.len() && (b[i] == b'+' || b[i] == b'-') {
        i += 1;
    }
    if t[i..].starts_with("Infinity") {
        return if b.first() == Some(&b'-') { f64::NEG_INFINITY } else { f64::INFINITY };
    }
    let ds = i;
    while i < b.len() && b[i].is_ascii_digit() {
        i += 1;
    }
    let mut digits = i - ds;
    if i < b.len() && b[i] == b'.' {
        let j = i + 1;
        let mut k = j;
        while k < b.len() && b[k].is_ascii_digit() {
            k += 1;
        }
        digits += k - j;
        if digits > 0 {
            i = k;
        }
    }
    if digits == 0 {
        return f64::NAN;
    }
    if i < b.len() && (b[i] == b'e' || b[i] == b'E') {
        let mut k = i + 1;
        if k < b.len() && (b[k] == b'+' || b[k] == b'-') {
            k += 1;
        }
        let es = k;
        while k < b.len() && b[k].is_ascii_digit() {
            k += 1;
        }
        if k > es {
            i = k;
        }
    }
    t[..i].parse::<f64>().unwrap_or(f64::NAN)
}

/// `toRatio(value).dB`, kept only when finite (the scan's `Number.isFinite` guard).
fn gain_db(value: &str) -> Option<f64> {
    let parts: Vec<String> = value.split(' ').map(|p| js_trim(p).to_lowercase()).collect();
    let v = js_parse_float(&parts[0]);
    let db = if parts.len() == 2 && parts[1] == "db" { v } else { 10.0 * v.log10() };
    db.is_finite().then_some(db)
}

/// Candidate gain tags in the order music-metadata sees them: (origin priority, raw value). Lower priority number wins; a
/// later tag of the same priority replaces an earlier one.
#[derive(Default)]
struct Found {
    best: Option<(u8, String)>,
    /// Lyrics tags in file order, each already in the form the app reads (see `lyrics_tag`).
    lyrics: Vec<String>,
}
impl Found {
    fn add(&mut self, prio: u8, value: String) {
        if self.best.as_ref().is_none_or(|(p, _)| prio <= *p) {
            self.best = Some((prio, value));
        }
    }
}

/// JS `String.prototype.length` limit the app puts on a lyrics tag (crafted frames can be megabytes).
const MAX_LYRICS_UNITS: usize = 256 * 1024;

impl Found {
    /// An ID3 USLT frame: music-metadata keeps its text as is (no LRC split), the app reads `text`.
    fn lyrics_object(&mut self, text: String) {
        if text.encode_utf16().count() <= MAX_LYRICS_UNITS {
            self.lyrics.push(text);
        }
    }
    /// A string-valued lyrics tag (Vorbis, MP4, APE): music-metadata's `parseLyrics`, then the app's rebuild into LRC.
    fn lyrics_string(&mut self, value: &str) {
        if let Some(t) = lyrics_tag(value) {
            if t.encode_utf16().count() <= MAX_LYRICS_UNITS {
                self.lyrics.push(t);
            }
        }
    }
}

/// `[mm:ss.xx]` / `[mm:ss.xxx]` — music-metadata's LRC stamp.
fn lrc_stamp() -> &'static regex::Regex {
    static R: std::sync::OnceLock<regex::Regex> = std::sync::OnceLock::new();
    R.get_or_init(|| regex::Regex::new(r"\[(\d{2}):(\d{2})\.(\d{2,3})\]").unwrap())
}

/// What the app builds from a string tag: with a stamp anywhere, music-metadata's `parseLrc` (first stamp per line,
/// rest of the line trimmed, lines without a stamp dropped) re-serialised as `[m:ss.mmm]text` lines; otherwise the trimmed text.
fn lyrics_tag(value: &str) -> Option<String> {
    let re = lrc_stamp();
    if !re.is_match(value) {
        return Some(js_trim(value).to_string());
    }
    let mut rows: Vec<(u64, String)> = Vec::new();
    for line in value.split('\n') {
        if let Some(c) = re.captures(line) {
            let m: u64 = c[1].parse().ok()?;
            let sec: u64 = c[2].parse().ok()?;
            let frac: u64 = c[3].parse().ok()?;
            let ms = if c[3].len() == 3 { frac } else { frac * 10 };
            let whole = c.get(0).unwrap();
            let text = format!("{}{}", &line[..whole.start()], &line[whole.end()..]);
            rows.push(((m * 60 + sec) * 1000 + ms, js_trim(&text).to_string()));
        }
    }
    // The text length bound applies to the joined texts (music-metadata's `text`).
    let joined = rows.iter().map(|r| r.1.as_str()).collect::<Vec<_>>().join("\n");
    if joined.encode_utf16().count() > MAX_LYRICS_UNITS {
        return None;
    }
    Some(
        rows.iter()
            .map(|(t, x)| format!("[{}:{:02}.{:03}]{}", t / 60000, (t / 1000) % 60, t % 1000, x))
            .collect::<Vec<_>>()
            .join("\n"),
    )
}

/// USLT payload: encoding, 3-byte language, descriptor (terminated), then the text.
fn uslt(payload: &[u8]) -> Option<String> {
    let enc = *payload.first()?;
    let body = payload.get(4..)?;
    let wide = enc == 1 || enc == 2;
    let find_end = |d: &[u8]| -> Option<usize> {
        let mut i = 0;
        loop {
            if wide {
                if i + 1 >= d.len() {
                    return None;
                }
                if d[i] == 0 && d[i + 1] == 0 {
                    return Some(i);
                }
                i += 2;
            } else {
                if i >= d.len() {
                    return None;
                }
                if d[i] == 0 {
                    return Some(i);
                }
                i += 1;
            }
        }
    };
    let tl = if wide { 2 } else { 1 };
    let rest = match find_end(body) {
        Some(e) => &body[e + tl..],
        None => &body[body.len()..],
    };
    let text = match find_end(rest) {
        Some(e) => &rest[..e],
        None => rest,
    };
    Some(decode_text(enc, text))
}

const P_APE: u8 = 2;
const P_VORBIS: u8 = 3;
const P_ID3V24: u8 = 4;
const P_ID3V23: u8 = 5;
const P_ID3V22: u8 = 6;
const P_ITUNES: u8 = 9;

const KEY: &str = "REPLAYGAIN_TRACK_GAIN";

fn syncsafe(b: &[u8]) -> u32 {
    ((b[0] as u32 & 0x7f) << 21) | ((b[1] as u32 & 0x7f) << 14) | ((b[2] as u32 & 0x7f) << 7) | (b[3] as u32 & 0x7f)
}

fn syncsafe_or0(b: &[u8]) -> u64 {
    if b.iter().any(|x| x & 0x80 != 0) { 0 } else { syncsafe(b) as u64 }
}

fn unsync(d: &[u8]) -> Vec<u8> {
    let mut o = Vec::with_capacity(d.len());
    let mut i = 0;
    while i < d.len() {
        o.push(d[i]);
        if d[i] == 0xff && i + 1 < d.len() && d[i + 1] == 0 {
            i += 1;
        }
        i += 1;
    }
    o
}

fn decode_text(enc: u8, d: &[u8]) -> String {
    match enc {
        1 | 2 => {
            let (le, body) = if d.len() >= 2 && d[0] == 0xff && d[1] == 0xfe {
                (true, &d[2..])
            } else if d.len() >= 2 && d[0] == 0xfe && d[1] == 0xff {
                (false, &d[2..])
            } else {
                (enc == 1, d) // no BOM: UTF-16BE for encoding 2, little-endian guess for 1
            };
            let units: Vec<u16> = body.chunks_exact(2).map(|c| if le { u16::from_le_bytes([c[0], c[1]]) } else { u16::from_be_bytes([c[0], c[1]]) }).collect();
            String::from_utf16_lossy(&units)
        }
        3 => String::from_utf8_lossy(d).into_owned(),
        _ => d.iter().map(|&b| b as char).collect(),
    }
}

/// Split a TXXX payload into (description, value) at the first terminator of the frame's encoding.
fn txxx(payload: &[u8]) -> Option<(String, String)> {
    let enc = *payload.first()?;
    let body = &payload[1..];
    let wide = enc == 1 || enc == 2;
    let mut i = 0;
    let end = loop {
        if wide {
            if i + 1 >= body.len() {
                break None;
            }
            if body[i] == 0 && body[i + 1] == 0 {
                break Some((i, i + 2));
            }
            i += 2;
        } else {
            if i >= body.len() {
                break None;
            }
            if body[i] == 0 {
                break Some((i, i + 1));
            }
            i += 1;
        }
    };
    let (desc_end, val_start) = end.unwrap_or((body.len(), body.len()));
    let desc = decode_text(enc, &body[..desc_end]);
    let val = decode_text(enc, &body[val_start.min(body.len())..]);
    Some((desc, js_trim(val.trim_end_matches('\0')).to_string()))
}

fn read_exact_at<R: Read + Seek>(r: &mut R, pos: u64, n: u64) -> Option<Vec<u8>> {
    if n > MAX_TAG {
        return None;
    }
    r.seek(SeekFrom::Start(pos)).ok()?;
    let mut v = vec![0u8; n as usize];
    r.read_exact(&mut v).ok()?;
    Some(v)
}

/// Returns (bytes consumed by the tag, header seen)
fn id3v2<R: Read + Seek>(r: &mut R, found: &mut Found) -> u64 {
    let Some(h) = read_exact_at(r, 0, 10) else { return 0 };
    if &h[..3] != b"ID3" || h[3] < 2 || h[3] > 4 || h[6..10].iter().any(|b| b & 0x80 != 0) {
        return 0;
    }
    let ver = h[3];
    if ver == 2 {
        return 10 + syncsafe_or0(&h[6..10]); // music-metadata maps no ReplayGain from ID3v2.2 (TXX) frames
    }
    let flags = h[5];
    let size = syncsafe(&h[6..10]) as u64;
    let total = 10 + size + if ver == 4 && flags & 0x10 != 0 { 10 } else { 0 };
    let Some(mut body) = read_exact_at(r, 10, size) else { return total };
    if flags & 0x80 != 0 && ver < 4 {
        body = unsync(&body);
    }
    let mut pos = 0usize;
    if flags & 0x40 != 0 && ver >= 3 && body.len() >= 4 {
        let ext = if ver == 4 { syncsafe(&body[0..4]) as usize } else { u32::from_be_bytes([body[0], body[1], body[2], body[3]]) as usize + 4 };
        pos = ext.min(body.len());
    }
    let prio = match ver {
        4 => P_ID3V24,
        3 => P_ID3V23,
        _ => P_ID3V22,
    };
    let hdr = if ver == 2 { 6 } else { 10 };
    while pos + hdr <= body.len() {
        if body[pos] == 0 {
            break; // padding
        }
        let (id, fsize, fflags) = if ver == 2 {
            (&body[pos..pos + 3], ((body[pos + 3] as usize) << 16) | ((body[pos + 4] as usize) << 8) | body[pos + 5] as usize, 0u16)
        } else {
            let sz = if ver == 4 { syncsafe(&body[pos + 4..pos + 8]) as usize } else { u32::from_be_bytes([body[pos + 4], body[pos + 5], body[pos + 6], body[pos + 7]]) as usize };
            (&body[pos..pos + 4], sz, u16::from_be_bytes([body[pos + 8], body[pos + 9]]))
        };
        let start = pos + hdr;
        if start + fsize > body.len() {
            break;
        }
        let mut payload = body[start..start + fsize].to_vec();
        pos = start + fsize;
        let is_txxx = (ver == 2 && id == b"TXX") || (ver >= 3 && id == b"TXXX");
        let is_uslt = ver >= 3 && id == b"USLT";
        if !is_txxx && !is_uslt {
            continue;
        }
        let (mut skip, mut dli, mut un) = (0usize, false, false);
        if ver == 4 {
            if fflags & 0x0004 != 0 || fflags & 0x0008 != 0 {
                continue; // encrypted / compressed
            }
            if fflags & 0x0040 != 0 {
                skip += 1;
            }
            dli = fflags & 0x0001 != 0;
            un = fflags & 0x0002 != 0;
        } else if ver == 3 {
            if fflags & 0x00c0 != 0 {
                continue;
            }
            if fflags & 0x0020 != 0 {
                skip += 1;
            }
        }
        if dli {
            skip += 4;
        }
        if skip > payload.len() {
            continue;
        }
        payload.drain(..skip);
        if un || (ver == 4 && flags & 0x80 != 0) {
            payload = unsync(&payload);
        }
        if is_uslt {
            if let Some(t) = uslt(&payload) {
                found.lyrics_object(t);
            }
            continue;
        }
        if let Some((desc, val)) = txxx(&payload) {
            if desc.to_uppercase() == KEY {
                found.add(prio, val);
            }
        }
    }
    total
}

fn apev2<R: Read + Seek>(r: &mut R, len: u64, found: &mut Found) {
    // footer sits at the very end, or just before a 128-byte ID3v1 tag
    let mut ends = vec![len];
    if len >= 128 {
        if let Some(t) = read_exact_at(r, len - 128, 3) {
            if &t == b"TAG" {
                ends.insert(0, len - 128);
            }
        }
    }
    for end in ends {
        if end < 32 {
            continue;
        }
        let Some(f) = read_exact_at(r, end - 32, 32) else { continue };
        if &f[..8] != b"APETAGEX" {
            continue;
        }
        let le = |i: usize| u32::from_le_bytes([f[i], f[i + 1], f[i + 2], f[i + 3]]) as u64;
        let (size, count) = (le(12), le(16));
        if size < 32 || size > end {
            continue;
        }
        let Some(items) = read_exact_at(r, end - size, size - 32) else { continue };
        let mut p = 0usize;
        for _ in 0..count {
            if p + 8 > items.len() {
                break;
            }
            let vl = u32::from_le_bytes([items[p], items[p + 1], items[p + 2], items[p + 3]]) as usize;
            let iflags = u32::from_le_bytes([items[p + 4], items[p + 5], items[p + 6], items[p + 7]]);
            let Some(kend) = items[p + 8..].iter().position(|&b| b == 0) else { break };
            let key = String::from_utf8_lossy(&items[p + 8..p + 8 + kend]).into_owned();
            let vs = p + 8 + kend + 1;
            if vs + vl > items.len() {
                break;
            }
            let val = &items[vs..vs + vl];
            p = vs + vl;
            if (iflags >> 1) & 3 == 0 && key.to_uppercase() == KEY {
                found.add(P_APE, String::from_utf8_lossy(val).trim_end_matches('\0').to_string());
            } else if (iflags >> 1) & 3 == 0 && key.to_uppercase() == "LYRICS" {
                found.lyrics_string(String::from_utf8_lossy(val).trim_end_matches('\0'));
            }
        }
        return;
    }
}

fn vorbis_comments(d: &[u8], prio: u8, found: &mut Found) {
    let rd = |p: usize| -> Option<usize> { d.get(p..p + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize) };
    let Some(vl) = rd(0) else { return };
    let mut p = 4 + vl;
    let Some(n) = rd(p) else { return };
    p += 4;
    for _ in 0..n {
        let Some(l) = rd(p) else { return };
        p += 4;
        let Some(c) = d.get(p..p + l) else { return };
        p += l;
        if let Some(eq) = c.iter().position(|&b| b == b'=') {
            let k = String::from_utf8_lossy(&c[..eq]).to_uppercase();
            if k == KEY {
                found.add(prio, String::from_utf8_lossy(&c[eq + 1..]).into_owned());
            } else if k == "LYRICS" {
                found.lyrics_string(&String::from_utf8_lossy(&c[eq + 1..]));
            }
        }
    }
}

fn flac<R: Read + Seek>(r: &mut R, mut pos: u64, found: &mut Found) {
    loop {
        let Some(h) = read_exact_at(r, pos, 4) else { return };
        let (last, ty, len) = (h[0] & 0x80 != 0, h[0] & 0x7f, ((h[1] as u64) << 16) | ((h[2] as u64) << 8) | h[3] as u64);
        if ty == 4 {
            if let Some(d) = read_exact_at(r, pos + 4, len) {
                vorbis_comments(&d, P_VORBIS, found);
            }
        }
        if last {
            return;
        }
        pos += 4 + len;
    }
}

fn ogg<R: Read + Seek>(r: &mut R, found: &mut Found) {
    let mut pos = 0u64;
    let mut cur: Vec<u8> = Vec::new();
    let mut packets: Vec<Vec<u8>> = Vec::new();
    let mut serial: Option<[u8; 4]> = None;
    while packets.len() < 2 {
        let Some(h) = read_exact_at(r, pos, 27) else { return };
        if &h[..4] != b"OggS" {
            return;
        }
        let nseg = h[26] as u64;
        let Some(table) = read_exact_at(r, pos + 27, nseg) else { return };
        let body_len: u64 = table.iter().map(|&b| b as u64).sum();
        let this_serial = [h[14], h[15], h[16], h[17]];
        let Some(body) = read_exact_at(r, pos + 27 + nseg, body_len) else { return };
        pos += 27 + nseg + body_len;
        if *serial.get_or_insert(this_serial) != this_serial {
            continue;
        }
        let mut off = 0usize;
        for &s in &table {
            cur.extend_from_slice(&body[off..off + s as usize]);
            off += s as usize;
            if s < 255 {
                packets.push(std::mem::take(&mut cur));
            }
        }
        if cur.len() as u64 > MAX_TAG {
            return;
        }
    }
    let c = &packets[1];
    if c.starts_with(b"\x03vorbis") {
        vorbis_comments(&c[7..], P_VORBIS, found);
    } else if c.starts_with(b"OpusTags") {
        vorbis_comments(&c[8..], P_VORBIS, found);
    }
}

fn mp4<R: Read + Seek>(r: &mut R, len: u64, found: &mut Found) {
    // top level: find moov
    let mut pos = 0u64;
    while pos + 8 <= len {
        let Some(h) = read_exact_at(r, pos, 8) else { return };
        let mut size = u32::from_be_bytes([h[0], h[1], h[2], h[3]]) as u64;
        let mut hdr = 8u64;
        if size == 1 {
            let Some(x) = read_exact_at(r, pos + 8, 8) else { return };
            size = u64::from_be_bytes(x.try_into().unwrap());
            hdr = 16;
        } else if size == 0 {
            size = len - pos;
        }
        if size < hdr {
            return;
        }
        if &h[4..8] == b"moov" {
            if let Some(body) = read_exact_at(r, pos + hdr, (size - hdr).min(len - pos - hdr)) {
                mp4_moov(&body, found);
            }
            return;
        }
        pos += size;
    }
}

fn boxes(d: &[u8]) -> Vec<([u8; 4], &[u8])> {
    let mut out = Vec::new();
    let mut p = 0usize;
    while p + 8 <= d.len() {
        let mut size = u32::from_be_bytes([d[p], d[p + 1], d[p + 2], d[p + 3]]) as usize;
        let mut hdr = 8;
        if size == 1 {
            if p + 16 > d.len() {
                break;
            }
            size = u64::from_be_bytes(d[p + 8..p + 16].try_into().unwrap()) as usize;
            hdr = 16;
        } else if size == 0 {
            size = d.len() - p;
        }
        if size < hdr || p + size > d.len() {
            break;
        }
        out.push(([d[p + 4], d[p + 5], d[p + 6], d[p + 7]], &d[p + hdr..p + size]));
        p += size;
    }
    out
}

fn mp4_moov(moov: &[u8], found: &mut Found) {
    for (t, b) in boxes(moov) {
        if &t == b"udta" {
            for (t2, b2) in boxes(b) {
                if &t2 == b"meta" && b2.len() >= 4 {
                    mp4_ilst(&b2[4..], found);
                }
            }
        } else if &t == b"meta" && b.len() >= 4 {
            mp4_ilst(&b[4..], found);
        }
    }
}

fn mp4_ilst(meta: &[u8], found: &mut Found) {
    for (t, b) in boxes(meta) {
        if &t != b"ilst" {
            continue;
        }
        for (it, ib) in boxes(b) {
            if it == [0xa9, b'l', b'y', b'r'] {
                for (ct, cb) in boxes(ib) {
                    if &ct == b"data" && cb.len() >= 8 && cb[3] == 1 {
                        found.lyrics_string(&String::from_utf8_lossy(&cb[8..]));
                    }
                }
                continue;
            }
            if &it != b"----" {
                continue;
            }
            let (mut mean, mut name, mut data): (Option<String>, Option<String>, Option<(u8, Vec<u8>)>) = (None, None, None);
            for (ct, cb) in boxes(ib) {
                match &ct {
                    b"mean" if cb.len() >= 4 => mean = Some(String::from_utf8_lossy(&cb[4..]).into_owned()),
                    b"name" if cb.len() >= 4 => name = Some(String::from_utf8_lossy(&cb[4..]).into_owned()),
                    b"data" if cb.len() >= 8 => data = Some((cb[3], cb[8..].to_vec())),
                    _ => {}
                }
            }
            if let (Some(m), Some(n), Some((ty, d))) = (mean, name, data) {
                if format!("----:{m}:{n}").to_uppercase() == format!("----:COM.APPLE.ITUNES:{KEY}") && ty == 1 {
                    found.add(P_ITUNES, String::from_utf8_lossy(&d).into_owned());
                }
            }
        }
    }
}

/// The track's ReplayGain in dB, or None.
pub fn track_gain_db<R: Read + Seek>(r: &mut R) -> Option<f64> {
    let len = r.seek(SeekFrom::End(0)).ok()?;
    let mut found = Found::default();
    let after_id3 = id3v2(r, &mut found);
    let magic = read_exact_at(r, after_id3, 12).unwrap_or_default();
    if magic.starts_with(b"fLaC") {
        flac(r, after_id3 + 4, &mut found);
    } else if magic.starts_with(b"OggS") && after_id3 == 0 {
        ogg(r, &mut found);
    } else if magic.len() >= 8 && &magic[4..8] == b"ftyp" && after_id3 == 0 {
        mp4(r, len, &mut found);
    } else {
        apev2(r, len, &mut found);
    }
    found.best.and_then(|(_, v)| gain_db(&v))
}

/// Lyrics tags of the file (in tag order), as the app turns them into text before asking the LRC parser.
pub fn lyrics_candidates<R: Read + Seek>(r: &mut R) -> Vec<String> {
    let Ok(len) = r.seek(SeekFrom::End(0)) else { return Vec::new() };
    let mut found = Found::default();
    let after_id3 = id3v2(r, &mut found);
    let magic = read_exact_at(r, after_id3, 12).unwrap_or_default();
    if magic.starts_with(b"fLaC") {
        flac(r, after_id3 + 4, &mut found);
    } else if magic.starts_with(b"OggS") && after_id3 == 0 {
        ogg(r, &mut found);
    } else if magic.len() >= 8 && &magic[4..8] == b"ftyp" && after_id3 == 0 {
        mp4(r, len, &mut found);
    } else {
        apev2(r, len, &mut found);
    }
    found.lyrics
}

pub fn lyrics_candidates_file(path: &str) -> Vec<String> {
    match std::fs::File::open(path) {
        Ok(mut f) => lyrics_candidates(&mut f),
        Err(_) => Vec::new(),
    }
}

pub fn track_gain_db_file(path: &str) -> Option<f64> {
    let mut f = std::fs::File::open(path).ok()?;
    track_gain_db(&mut f)
}

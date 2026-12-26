//! M4A tag writer (electron/m4a-tags.ts): title, artist, album and cover go into the file as iTunes-style
//! moov/udta/meta/ilst items. Only moov is rebuilt; every other byte is copied through. moov changes size, so the
//! absolute file offsets that point past it move by the same amount: stco/co64 chunk offsets (moov before mdat),
//! tfhd base_data_offset and mfra's tfra moof offsets (fragmented files). Ported 1:1 and checked byte for byte against
//! the TypeScript original (tests/golden/m4a.json); malformed input is refused wherever the original threw.

pub struct Tags<'a> {
    pub title: &'a str,
    pub artist: &'a str,
    pub album: Option<&'a str>,
    /// (bytes, is_png)
    pub cover: Option<(&'a [u8], bool)>,
}

type Fcc = [u8; 4];
type Res<T> = Result<T, String>;

#[derive(Clone, Copy)]
struct B {
    ty: Fcc,
    start: usize,
    header: usize,
    end: usize,
}

const OWNED: [Fcc; 4] = [[0xA9, b'n', b'a', b'm'], [0xA9, b'A', b'R', b'T'], [0xA9, b'a', b'l', b'b'], *b"covr"];

fn u32_at(buf: &[u8], at: usize) -> Res<u32> {
    buf.get(at..at + 4).map(|s| u32::from_be_bytes(s.try_into().unwrap())).ok_or_else(|| "read out of range".to_string())
}
fn u64_at(buf: &[u8], at: usize) -> Res<u64> {
    buf.get(at..at + 8).map(|s| u64::from_be_bytes(s.try_into().unwrap())).ok_or_else(|| "read out of range".to_string())
}
/// `buf.toString("latin1", at, at + 4)`: clamped like Node, so a read past the end is a short (never equal) string.
fn fourcc(buf: &[u8], at: usize) -> Option<Fcc> {
    buf.get(at..at + 4).map(|s| s.try_into().unwrap())
}

fn read_boxes(buf: &[u8], from: usize, to: usize) -> Res<Vec<B>> {
    let mut boxes = Vec::new();
    let mut pos = from;
    while pos < to {
        if to - pos < 8 {
            return Err(format!("Malformed MP4: stray bytes at {pos}"));
        }
        let mut size = u32_at(buf, pos)? as u64;
        let mut header = 8usize;
        if size == 1 {
            header = 16;
            size = if to - pos >= 16 { u64_at(buf, pos + 8)? } else { 0 };
        } else if size == 0 {
            size = (to - pos) as u64; // runs to the end of its parent
        }
        let ty = fourcc(buf, pos + 4).ok_or("short")?;
        if size < header as u64 || size > (to - pos) as u64 {
            return Err("Malformed MP4: bad box size".into());
        }
        boxes.push(B { ty, start: pos, header, end: pos + size as usize });
        pos += size as usize;
    }
    Ok(boxes)
}

fn children(buf: &[u8], b: &B) -> Res<Vec<B>> {
    read_boxes(buf, b.start + b.header, b.end)
}

/// Boxes at `path` below `boxes`.
fn find(buf: &[u8], boxes: &[B], path: &[&[u8; 4]]) -> Res<Vec<B>> {
    let hits: Vec<B> = boxes.iter().filter(|b| &b.ty == path[0]).copied().collect();
    if path.len() == 1 {
        return Ok(hits);
    }
    let mut next = Vec::new();
    for h in &hits {
        next.extend(children(buf, h)?);
    }
    find(buf, &next, &path[1..])
}

/// Where a box's payload starts, after checking it holds `need` bytes.
fn body(b: &B, need: usize) -> Res<usize> {
    if (b.end - b.start - b.header) < need {
        return Err("Malformed MP4: box is too short".into());
    }
    Ok(b.start + b.header)
}

fn make_box(ty: &[u8; 4], parts: &[&[u8]]) -> Vec<u8> {
    let mut out = vec![0u8; 8];
    for p in parts {
        out.extend_from_slice(p);
    }
    let len = out.len() as u32;
    out[0..4].copy_from_slice(&len.to_be_bytes());
    out[4..8].copy_from_slice(ty);
    out
}

fn hdlr_mdir() -> Vec<u8> {
    make_box(b"hdlr", &[&0u32.to_be_bytes(), &0u32.to_be_bytes(), b"mdirappl", &0u32.to_be_bytes(), &0u32.to_be_bytes(), &[0u8]])
}

fn item(ty: &[u8; 4], data_type: u32, value: &[u8]) -> Vec<u8> {
    make_box(ty, &[&make_box(b"data", &[&data_type.to_be_bytes(), &0u32.to_be_bytes(), value])])
}

/// The ilst items of an iTunes metadata box (a meta whose hdlr is mdir), or None for any other udta child.
fn itunes_items(buf: &[u8], b: &B) -> Res<Option<Vec<B>>> {
    if &b.ty != b"meta" {
        return Ok(None);
    }
    // ISO meta is a full box (version/flags before its children); QuickTime's isn't.
    let at = b.start + b.header;
    let from = if fourcc(buf, at + 4) == Some(*b"hdlr") { at } else { at + 4 };
    let kids = read_boxes(buf, from, b.end)?;
    let Some(hdlr) = kids.first() else { return Ok(None) };
    if &hdlr.ty != b"hdlr" {
        return Ok(None);
    }
    if fourcc(buf, body(hdlr, 12)? + 8) != Some(*b"mdir") {
        return Ok(None);
    }
    match kids.iter().find(|k| &k.ty == b"ilst") {
        Some(ilst) => Ok(Some(children(buf, ilst)?)),
        None => Ok(Some(Vec::new())),
    }
}

fn build_udta(buf: &[u8], udta: Option<&B>, tags: &Tags) -> Res<Vec<u8>> {
    let mut parts: Vec<Vec<u8>> = Vec::new();
    let mut kept: Vec<Vec<u8>> = Vec::new();
    let mut meta_at: Option<usize> = None;
    let kids = match udta {
        Some(u) => children(buf, u)?,
        None => Vec::new(),
    };
    for b in &kids {
        match itunes_items(buf, b)? {
            None => parts.push(buf[b.start..b.end].to_vec()),
            Some(items) => {
                if meta_at.is_none() {
                    meta_at = Some(parts.len());
                }
                for it in items {
                    if !OWNED.contains(&it.ty) {
                        kept.push(buf[it.start..it.end].to_vec());
                    }
                }
            }
        }
    }
    let mut items = vec![item(&[0xA9, b'n', b'a', b'm'], 1, tags.title.as_bytes()), item(&[0xA9, b'A', b'R', b'T'], 1, tags.artist.as_bytes())];
    if let Some(album) = tags.album.filter(|a| !a.is_empty()) {
        items.push(item(&[0xA9, b'a', b'l', b'b'], 1, album.as_bytes()));
    }
    if let Some((data, png)) = tags.cover {
        items.push(item(b"covr", if png { 14 } else { 13 }, data));
    }
    let item_refs: Vec<&[u8]> = items.iter().chain(kept.iter()).map(|v| v.as_slice()).collect();
    let ilst = make_box(b"ilst", &item_refs);
    let meta = make_box(b"meta", &[&[0u8; 4], &hdlr_mdir(), &ilst]);
    parts.insert(meta_at.unwrap_or(parts.len()), meta);
    let refs: Vec<&[u8]> = parts.iter().map(|v| v.as_slice()).collect();
    Ok(make_box(b"udta", &refs))
}

/// Adds `delta` to every absolute file offset at or past `from`, the old end of moov.
fn shift_offsets(buf: &mut [u8], from: usize, delta: i64) -> Res<()> {
    if delta == 0 {
        return Ok(());
    }
    fn shift(buf: &mut [u8], at: usize, wide: bool, from: usize, delta: i64) -> Res<()> {
        let value = if wide { u64_at(buf, at)? as i128 } else { u32_at(buf, at)? as i128 };
        if value < from as i128 {
            return Ok(());
        }
        let moved = value + delta as i128;
        if wide {
            if moved < 0 {
                return Err("offset underflow".into());
            }
            buf[at..at + 8].copy_from_slice(&(moved as u64).to_be_bytes());
        } else {
            // throws rather than wrapping past 4 GB
            if !(0..=u32::MAX as i128).contains(&moved) {
                return Err("offset out of range".into());
            }
            buf[at..at + 4].copy_from_slice(&(moved as u32).to_be_bytes());
        }
        Ok(())
    }
    let top = read_boxes(buf, 0, buf.len())?;

    let mut stbl_kids = Vec::new();
    for stbl in find(buf, &top, &[b"moov", b"trak", b"mdia", b"minf", b"stbl"])? {
        stbl_kids.extend(children(buf, &stbl)?);
    }
    for b in &stbl_kids {
        // saio outside a fragment holds absolute offsets too; encrypted audio isn't worth supporting.
        if &b.ty == b"saio" {
            return Err("Unsupported MP4: sample auxiliary info offsets (encrypted audio)".into());
        }
        if &b.ty != b"stco" && &b.ty != b"co64" {
            continue;
        }
        let width = if &b.ty == b"co64" { 8usize } else { 4 };
        let p = body(b, 8)?;
        let count = u32_at(buf, p + 4)? as usize;
        body(b, count.checked_mul(width).and_then(|n| n.checked_add(8)).ok_or("overflow")?)?;
        for i in 0..count {
            shift(buf, p + 8 + i * width, width == 8, from, delta)?;
        }
    }

    for tfhd in find(buf, &top, &[b"moof", b"traf", b"tfhd"])? {
        if u32_at(buf, body(&tfhd, 4)?)? & 1 != 0 {
            let at = body(&tfhd, 16)? + 8;
            shift(buf, at, true, from, delta)?;
        }
    }

    for tfra in find(buf, &top, &[b"mfra", b"tfra"])? {
        let p = body(&tfra, 16)?;
        let wide = buf[p] == 1;
        let sizes = u32_at(buf, p + 8)? as usize;
        // time and moof_offset, then traf, trun and sample numbers of 1-4 bytes each
        let entry = (if wide { 16 } else { 8 }) + 3 + ((sizes >> 4) & 3) + ((sizes >> 2) & 3) + (sizes & 3);
        let count = u32_at(buf, p + 12)? as usize;
        body(&tfra, count.checked_mul(entry).and_then(|n| n.checked_add(16)).ok_or("overflow")?)?;
        for i in 0..count {
            shift(buf, p + 16 + i * entry + if wide { 8 } else { 4 }, wide, from, delta)?;
        }
    }
    Ok(())
}

pub fn tag_m4a(file: &[u8], tags: &Tags) -> Res<Vec<u8>> {
    if file.len() < 8 || fourcc(file, 4) != Some(*b"ftyp") {
        return Err("Not an MP4/M4A file (no ftyp box)".into());
    }
    let moovs: Vec<B> = read_boxes(file, 0, file.len())?.into_iter().filter(|b| &b.ty == b"moov").collect();
    if moovs.len() != 1 {
        return Err(format!("Unsupported MP4: expected one moov box, found {}", moovs.len()));
    }
    let moov = moovs[0];
    let kids = children(file, &moov)?;
    let udta = kids.iter().find(|b| &b.ty == b"udta");
    let new_udta = build_udta(file, udta, tags)?;
    let mut parts: Vec<&[u8]> = kids
        .iter()
        .map(|b| if udta.map_or(false, |u| u.start == b.start) { new_udta.as_slice() } else { &file[b.start..b.end] })
        .collect();
    if udta.is_none() {
        parts.push(&new_udta);
    }
    let new_moov = make_box(b"moov", &parts);
    let mut out = Vec::with_capacity(file.len() + new_moov.len());
    out.extend_from_slice(&file[..moov.start]);
    out.extend_from_slice(&new_moov);
    out.extend_from_slice(&file[moov.end..]);
    let delta = new_moov.len() as i64 - (moov.end - moov.start) as i64;
    shift_offsets(&mut out, moov.end, delta)?;
    Ok(out)
}

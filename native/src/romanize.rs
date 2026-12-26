//! lib/romanize.ts: a Latin-letters reading of a lyric line, worked out on the device.
use crate::jsutil;

const HANGUL_L: [&str; 19] = ["g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h"];
const HANGUL_V: [&str; 21] = ["a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i"];
const HANGUL_T: [&str; 28] = ["", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t"];
const HANGUL_T_LINK: [&str; 28] = ["", "g", "kk", "ks", "n", "nj", "n", "d", "r", "lg", "lm", "lb", "ls", "lt", "lp", "r", "m", "b", "bs", "s", "ss", "ng", "j", "ch", "k", "t", "p", ""];

fn cyr(k: char) -> Option<&'static str> {
    Some(match k {
        'а' => "a",
        'б' => "b",
        'в' => "v",
        'г' => "g",
        'ґ' => "g",
        'д' => "d",
        'е' => "e",
        'ё' => "yo",
        'є' => "ye",
        'ж' => "zh",
        'з' => "z",
        'и' => "i",
        'і' => "i",
        'ї' => "yi",
        'й' => "y",
        'к' => "k",
        'л' => "l",
        'м' => "m",
        'н' => "n",
        'о' => "o",
        'п' => "p",
        'р' => "r",
        'с' => "s",
        'т' => "t",
        'у' => "u",
        'ў' => "w",
        'ф' => "f",
        'х' => "kh",
        'ц' => "ts",
        'ч' => "ch",
        'ш' => "sh",
        'щ' => "shch",
        'ъ' => "",
        'ы' => "y",
        'ь' => "",
        'э' => "e",
        'ю' => "yu",
        'я' => "ya",
        _ => return None,
    })
}

fn vowel(k: u32) -> Option<&'static str> {
    Some(match k {
        0x05 => "a",
        0x06 => "aa",
        0x07 => "i",
        0x08 => "ee",
        0x09 => "u",
        0x0a => "oo",
        0x0b => "ri",
        0x0c => "li",
        0x0d => "e",
        0x0e => "e",
        0x0f => "e",
        0x10 => "ai",
        0x11 => "o",
        0x12 => "o",
        0x13 => "o",
        0x14 => "au",
        _ => return None,
    })
}

fn consonant(k: u32) -> Option<&'static str> {
    Some(match k {
        0x15 => "k",
        0x16 => "kh",
        0x17 => "g",
        0x18 => "gh",
        0x19 => "ng",
        0x1a => "ch",
        0x1b => "chh",
        0x1c => "j",
        0x1d => "jh",
        0x1e => "ny",
        0x1f => "t",
        0x20 => "th",
        0x21 => "d",
        0x22 => "dh",
        0x23 => "n",
        0x24 => "t",
        0x25 => "th",
        0x26 => "d",
        0x27 => "dh",
        0x28 => "n",
        0x29 => "n",
        0x2a => "p",
        0x2b => "ph",
        0x2c => "b",
        0x2d => "bh",
        0x2e => "m",
        0x2f => "y",
        0x30 => "r",
        0x31 => "r",
        0x32 => "l",
        0x33 => "l",
        0x34 => "zh",
        0x35 => "v",
        0x36 => "sh",
        0x37 => "sh",
        0x38 => "s",
        0x39 => "h",
        _ => return None,
    })
}

fn sign(k: u32) -> Option<&'static str> {
    Some(match k {
        0x3e => "a",
        0x3f => "i",
        0x40 => "ee",
        0x41 => "u",
        0x42 => "oo",
        0x43 => "ri",
        0x44 => "ri",
        0x45 => "e",
        0x46 => "e",
        0x47 => "e",
        0x48 => "ai",
        0x49 => "o",
        0x4a => "o",
        0x4b => "o",
        0x4c => "au",
        _ => return None,
    })
}

fn hangul(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::new();
    for (i, &ch) in chars.iter().enumerate() {
        let s = ch as i64 - 0xac00;
        if !(0..=11171).contains(&s) {
            out.push(ch);
            continue;
        }
        let s = s as usize;
        let next = chars.get(i + 1).map_or(-0xac00, |&c| c as i64 - 0xac00);
        let vowel_next = (0..=11171).contains(&next) && next / 588 == 11;
        out.push_str(HANGUL_L[s / 588]);
        out.push_str(HANGUL_V[(s % 588) / 28]);
        out.push_str(if vowel_next { HANGUL_T_LINK[s % 28] } else { HANGUL_T[s % 28] });
    }
    out
}

fn cyrillic(text: &str) -> String {
    let mut out = String::new();
    for ch in text.chars() {
        let mut low = ch.to_lowercase();
        let first = low.next().unwrap_or(ch);
        let single = low.next().is_none();
        match cyr(first).filter(|_| single) {
            None => out.push(ch),
            Some(latin) if ch != first && !latin.is_empty() => {
                out.push_str(&latin[..1].to_ascii_uppercase());
                out.push_str(&latin[1..]);
            }
            Some(latin) => out.push_str(latin),
        }
    }
    out
}

const KANA_LATIN: [[&str; 5]; 13] = [
    ["a", "i", "u", "e", "o"],
    ["ka", "ki", "ku", "ke", "ko"],
    ["ga", "gi", "gu", "ge", "go"],
    ["sa", "shi", "su", "se", "so"],
    ["za", "ji", "zu", "ze", "zo"],
    ["ta", "chi", "tsu", "te", "to"],
    ["da", "ji", "zu", "de", "do"],
    ["na", "ni", "nu", "ne", "no"],
    ["ha", "hi", "fu", "he", "ho"],
    ["ba", "bi", "bu", "be", "bo"],
    ["pa", "pi", "pu", "pe", "po"],
    ["ma", "mi", "mu", "me", "mo"],
    ["ra", "ri", "ru", "re", "ro"],
];
const HIRAGANA_ROWS: [&str; 13] = ["あいうえお", "かきくけこ", "がぎぐげご", "さしすせそ", "ざじずぜぞ", "たちつてと", "だぢづでど", "なにぬねの", "はひふへほ", "ばびぶべぼ", "ぱぴぷぺぽ", "まみむめも", "らりるれろ"];

fn kana_of(ch: char) -> Option<&'static str> {
    for (r, row) in HIRAGANA_ROWS.iter().enumerate() {
        if let Some(c) = row.chars().position(|x| x == ch) {
            return Some(KANA_LATIN[r][c]);
        }
    }
    Some(match ch {
        'や' => "ya",
        'ゆ' => "yu",
        'よ' => "yo",
        'わ' => "wa",
        'を' => "o",
        'ん' => "n",
        'ゔ' => "vu",
        'ぁ' => "a",
        'ぃ' => "i",
        'ぅ' => "u",
        'ぇ' => "e",
        'ぉ' => "o",
        _ => return None,
    })
}

fn to_hiragana(ch: char) -> char {
    match ch as u32 {
        c @ 0x30a1..=0x30f6 => char::from_u32(c - 0x60).unwrap_or(ch),
        _ => ch,
    }
}

fn kana(text: &str) -> String {
    let chars: Vec<char> = text.chars().map(to_hiragana).collect();
    let mut out = String::new();
    let mut double_next = false;
    let mut i = 0;
    while i < chars.len() {
        let ch = chars[i];
        i += 1;
        if ch == 'っ' {
            double_next = true;
            continue;
        }
        if ch == 'ー' {
            // long vowel: say it again
            if let Some(v) = out.chars().last().filter(|c| "aeiou".contains(*c)) {
                out.push(v);
            }
            continue;
        }
        let Some(base) = kana_of(ch) else {
            out.push(ch);
            double_next = false;
            continue;
        };
        let mut latin = base.to_string();
        let small = match chars.get(i) {
            Some('ゃ') => Some('a'),
            Some('ゅ') => Some('u'),
            Some('ょ') => Some('o'),
            _ => None,
        };
        if let Some(small) = small.filter(|_| latin.len() > 1 && latin.ends_with('i')) {
            // きゃ kya, しゃ sha, ちゃ cha, じゃ ja
            let plain = matches!(latin.as_str(), "shi" | "chi" | "ji");
            latin.pop();
            if !plain {
                latin.push('y');
            }
            latin.push(small);
            i += 1;
        }
        if double_next {
            let c = if latin.starts_with("ch") { 't' } else { latin.chars().next().unwrap_or('t') };
            latin.insert(0, c);
        }
        double_next = false;
        out.push_str(&latin);
    }
    out
}

/// (block start, drops the word-final inherent "a") for the ISCII-derived scripts, U+0900..U+0D7F.
fn indic_block(cp: u32) -> Option<(u32, bool)> {
    if !(0x0900..0x0d80).contains(&cp) {
        return None;
    }
    let start = cp & !0x7f;
    Some((start, matches!(start, 0x0900 | 0x0a00 | 0x0a80)))
}

fn nukta(c: &'static str) -> &'static str {
    match c {
        "j" => "z",
        "ph" => "f",
        "k" => "q",
        "d" => "r",
        "dh" => "rh",
        _ => c,
    }
}

fn indic(text: &str) -> String {
    let cps: Vec<char> = text.chars().collect();
    let mut out = String::new();
    let mut akshara = 0; // letters so far in this word (a one-letter word keeps its "a")
    let mut i = 0;
    while i < cps.len() {
        let Some((start, drops_a)) = indic_block(cps[i] as u32) else {
            out.push(cps[i]);
            akshara = 0;
            i += 1;
            continue;
        };
        let off = cps[i] as u32 - start;
        let off_at = |j: usize| cps.get(j).map(|&c| c as u32).filter(|&c| indic_block(c).is_some_and(|b| b.0 == start)).map(|c| c - start);
        let mut next_i = i + 1;
        if let Some(mut c) = consonant(off) {
            let mut j = i + 1;
            if off_at(j) == Some(0x3c) {
                c = nukta(c);
                j += 1;
            }
            let nxt = off_at(j);
            akshara += 1;
            out.push_str(c);
            if nxt == Some(0x4d) {
                next_i = j + 1; // virama: no vowel
            } else if let Some((n, s)) = nxt.and_then(|n| sign(n).map(|s| (n, s))) {
                // Long "aa": Hindi lyrics are typed "mera", South Indian ones "naan".
                out.push_str(if n == 0x3e && !drops_a { "aa" } else { s });
                next_i = j + 1;
            } else {
                let word_ends = nxt.is_none_or(|n| consonant(n).is_none() && vowel(n).is_none() && n != 0x01 && n != 0x02);
                if !(drops_a && word_ends && akshara > 1) {
                    out.push('a');
                }
                next_i = j;
            }
        } else if let Some(v) = vowel(off) {
            out.push_str(v);
            akshara += 1;
        } else {
            match off {
                0x01 | 0x02 => out.push('n'), // candrabindu, anusvara
                0x03 => out.push('h'),        // visarga
                0x64 | 0x65 => out.push('.'), // danda
                0x66..=0x6f => out.push_str(&(off - 0x66).to_string()),
                _ => {}
            }
        }
        i = next_i;
    }
    out
}

/// The line in Latin letters, or None when it already is, or can't be read without a dictionary.
pub fn romanize(line: &str) -> Option<String> {
    let has = |a: char, b: char, s: &str| s.chars().any(|c| (a..=b).contains(&c));
    if line.is_empty() || has('\u{3400}', '\u{4dbf}', line) || has('\u{4e00}', '\u{9fff}', line) || has('\u{f900}', '\u{faff}', line) {
        return None;
    }
    let mut out = line.to_string();
    let mut changed = false;
    let steps: [(char, char, fn(&str) -> String); 4] = [
        ('\u{ac00}', '\u{d7a3}', hangul),
        ('\u{3041}', '\u{30ff}', kana),
        ('\u{0400}', '\u{04ff}', cyrillic),
        ('\u{0900}', '\u{0d7f}', indic),
    ];
    for (a, b, f) in steps {
        if has(a, b, &out) {
            out = f(&out);
            changed = true;
        }
    }
    changed.then(|| jsutil::collapse_spaces(&out))
}

//! JavaScript string semantics the ports must reproduce exactly.

/// ECMAScript WhiteSpace + LineTerminator: what `trim()` strips and what a JS regex `\s` matches.
/// (Not Rust's `char::is_whitespace`: that includes U+0085 and leaves out U+FEFF.)
pub fn is_js_space(c: char) -> bool {
    matches!(
        c,
        '\t' | '\n' | '\u{0B}' | '\u{0C}' | '\r' | ' ' | '\u{A0}' | '\u{1680}' | '\u{2000}'..='\u{200A}' | '\u{2028}' | '\u{2029}' | '\u{202F}' | '\u{205F}' | '\u{3000}' | '\u{FEFF}'
    )
}

pub fn js_trim(s: &str) -> &str {
    s.trim_matches(is_js_space)
}

pub fn js_trim_start(s: &str) -> &str {
    s.trim_start_matches(is_js_space)
}

/// A regex character-class body equal to JS `\s` (for patterns built with `format!`).
pub const JS_S: &str = r"\t\n\x0B\x0C\r \x{A0}\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}";

/// JS `\s+` → single space, then trim.
pub fn collapse_spaces(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut in_space = false;
    for c in s.chars() {
        if is_js_space(c) {
            if !in_space {
                out.push(' ');
            }
            in_space = true;
        } else {
            out.push(c);
            in_space = false;
        }
    }
    js_trim(&out).to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn trim_matches_js() {
        assert_eq!(js_trim("\u{FEFF} a \u{3000}"), "a");
        assert_eq!(js_trim("\u{85}a"), "\u{85}a"); // NEL is not JS whitespace
        assert_eq!(collapse_spaces("  a \n\t b\u{A0}c "), "a b c");
    }
}

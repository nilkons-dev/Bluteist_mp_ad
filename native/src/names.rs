//! Naming the playing recording: title/artist cleaning and "does this catalogue entry name the playing song",
//! ported from electron/lyrics.ts. Verified against the TypeScript original with golden cases
//! (tests/golden/names.json: every case of the original test-suite plus ~3,000 cross-product cases).

use crate::han_fold::fold_han;
use fancy_regex::{Captures, Regex};
use std::collections::BTreeSet;
use std::sync::OnceLock;
use unicode_normalization::UnicodeNormalization;

macro_rules! re {
    ($name:ident, $pat:expr) => {
        fn $name() -> &'static Regex {
            static R: OnceLock<Regex> = OnceLock::new();
            R.get_or_init(|| Regex::new($pat).unwrap())
        }
    };
}

// ASCII word boundary / digit, like JS regexes without the `u` flag.
const B: &str = r"(?:(?<![A-Za-z0-9_])(?=[A-Za-z0-9_])|(?<=[A-Za-z0-9_])(?![A-Za-z0-9_]))";

re!(untopic_re, r"(?i)\s+-\s+Topic\s*$");
re!(amp_last, r" & (?!.* & )");
re!(paren_label, r"(?i)\((official\s+)?(music\s+)?(lyric[s]?\s+)?(video|audio|visualizer?|mv)\)");
re!(bracket_label, r"(?i)\[(official\s+)?(music\s+)?(lyric[s]?\s+)?(video|audio|hd|4k)\]");
re!(
    dash_label,
    &format!(
        r"(?i)\s*-\s*(?:official\s+)?(?:music\s+)?(?:lyrics?|lyrical|audio|video|visuali[sz]er|mv){B}(?=\s*(?:$|[-–—|(\[/&+:]|(?:official|oficial|music|lyrics?|lyrical|audio|video|visuali[sz]er|song|mv|hd|hq|4k){B})).*$"
    )
);
re!(pipe_tail, r"\|.*$");
re!(mv_tail, r"(?i)\s+(?:official\s+)?m/?v\s*$");
re!(lyric_word_tail, r"(?i)^(.+\s-\s.+?)\s+(?:with\s+)?(?:lyrics?|letra|歌詞|歌词|가사)\s*$");
re!(any_paren, r"\([^)]*\)|\[[^\]]*\]");
re!(ws, r"\s+");
re!(feat_paren, r"(?i)\s*[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s[^)\]]*[)\]]");
re!(feat_tail, r"(?i)\s(?:feat\.?|ft\.?|featuring)\s.*$");
re!(
    label_paren,
    r"(?i)\s*[(\[]\s*(?:official\s*)?(?:music\s*)?(?:hd\s*)?(?:video|audio|visuali[sz]er|lyrics?\s*video|lyrics?|m/?v|hd|hq|4k|full\s*song|official)\s*[)\]]"
);
re!(trail_punct, r"[\s,–—-]+$");
re!(
    version_marks,
    &format!(r"(?i)演唱会|演唱會|音乐会|音樂會|라이브|版|现场|現場|混音|伴奏|翻唱|纯音乐|純音樂|片段|剪辑|剪輯|铃声|鈴聲|抖音|倍速|加速|降速|慢速|ライブ|リミックス|アコースティック|カラオケ|インスト|{B}[0-9]+(?:\.[0-9]+)?x{B}")
);
re!(tempo_edit, &format!(r"(?i){B}(?:sped|speed|slowed|slow|reverb|nightcore|daycore|8d|lo-?fi|chopped|screwed){B}"));
re!(name_brackets, r"[(\[【「](?:[^()\[\]【】「」]|[(\[【「][^()\[\]【】「」]*[)\]】」])*[)\]】」]");
re!(credit_group, r"(?i)^.\s*(?:feat\.?|ft\.?|featuring|with|from|prod\.?|produced\s+by)\s");
re!(latin, r"\p{Script=Latin}");
re!(han, r"\p{Script=Han}");
re!(hangul, r"\p{Script=Hangul}");
re!(kana, r"[\p{Script=Hiragana}\p{Script=Katakana}]");
re!(letter, r"\p{L}");
re!(non_word, r"[^\p{L}\p{M}\p{N}]+");
re!(latin_han, r"(\p{Script=Latin})(\p{Script=Han})");
re!(lo_fi, r"(^| )lo fi(?= |$)");
re!(label_ban, r"^(?:唱片|录音室|錄音室|正式|原)$");
re!(ban_word, r"([^\s()\[\]【】「」]*?)版");
re!(artist_split, r"(?i)\s*(?:,|;|/|&|\+|、|，|\s(?:and|x|×|with|feat\.?|ft\.?|featuring|vs\.?)\s)\s*");
re!(credit_lead, r"(?i)^\s*(?:feat\.?|ft\.?|featuring|with)\s+");
re!(remaster_re, r"(?i)remaster");
re!(feat_lazy, r"(?i)\s(?:feat\.?|ft\.?|featuring)\s.*?(?=\s-\s|[(\[]|$)");
re!(
    upload_label,
    &format!(r"(?i)\s*[(\[]\s*(?:(?:official|oficial|music|lyrics?|letra|lyrical|video|audio|visuali[sz]er|mv|hd|hq|4k|with|and|y){B}[\s/&+,-]*)+[)\]]")
);
re!(foreign_bracket, r"[(\[【「][^\p{Script=Latin}0-9()\[\]【】「」]*[)\]】」]");
re!(pipe_any, r"[|｜]");
re!(open_or_dash, r"[(\[【「]| - ");
re!(latin_or_digit, r"[\p{Script=Latin}0-9]");

const PLACEHOLDER_ARTISTS: [&str; 5] = ["", "unknown artist", "unknown", "various artists", "artist"];
const VERSION_WORDS: &[&str] = &[
    "live", "vivo", "directo", "concierto", "concert", "remix", "remixed", "rmx", "mix", "mixed", "mashup", "bootleg", "flip", "rework", "vip", "dj",
    "edit", "extended", "intro", "outro", "acoustic", "acustico", "acustica", "unplugged", "instrumental", "inst", "karaoke", "cappella", "acapella",
    "demo", "maqueta", "take", "outtake", "alternate", "rehearsal", "session", "sessions", "version", "ver", "cover", "sped", "speed", "slowed", "slow",
    "reverb", "nightcore", "daycore", "lofi", "chopped", "screwed", "8d", "orchestral", "symphonic", "reprise", "pt", "part",
];
const EXTRA_NOT_A_NAME: [&str; 6] = ["originally", "performed", "famous", "style", "tribute", "prod"];
const LABEL_WORDS: [&str; 10] = ["album", "main", "single", "lp", "original", "explicit", "clean", "studio", "mono", "stereo"];
const LRCRED_TOLERANCE_SEC: f64 = 3.0;

fn is_version_word(w: &str) -> bool {
    VERSION_WORDS.contains(&w)
}
fn version_same(w: &str) -> &str {
    match w {
        "vivo" | "directo" | "concierto" | "concert" | "演唱会" | "演唱會" | "音乐会" | "音樂會" | "现场" | "現場" | "ライブ" | "라이브" => "live",
        "acustico" | "acustica" => "acoustic",
        "maqueta" => "demo",
        o => o,
    }
}

use crate::jsutil::js_trim;
fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}
fn is_match(r: &Regex, s: &str) -> bool {
    r.is_match(s).unwrap_or(false)
}
fn replace_all(r: &Regex, s: &str, rep: &str) -> String {
    r.replace_all(s, rep).into_owned()
}
fn replace_first(r: &Regex, s: &str, rep: &str) -> String {
    r.replace(s, rep).into_owned()
}
fn find_all(r: &Regex, s: &str) -> Vec<String> {
    r.find_iter(s).filter_map(|m| m.ok()).map(|m| m.as_str().to_string()).collect()
}
fn split_by(r: &Regex, s: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut last = 0;
    for m in r.find_iter(s).filter_map(|m| m.ok()) {
        out.push(s[last..m.start()].to_string());
        last = m.end();
    }
    out.push(s[last..].to_string());
    out
}
fn nfkc(s: &str) -> String {
    s.nfkc().collect()
}

pub fn untopic(artist: &str) -> String {
    replace_first(untopic_re(), artist, "")
}

/// The artist every source is asked with: the whole credit, " - Topic" off; placeholders become "".
pub fn search_artist(artist: &str) -> String {
    let credit = js_trim(&untopic(artist)).to_string();
    if PLACEHOLDER_ARTISTS.contains(&credit.to_lowercase().as_str()) { String::new() } else { credit }
}

pub fn credit_forms(artist: &str) -> Vec<String> {
    let credit = search_artist(artist);
    let list = replace_first(amp_last(), &credit, ", ");
    if list == credit { vec![credit] } else { vec![list, credit] }
}

pub fn within_tolerance(record_sec: f64, playing_sec: f64) -> bool {
    if record_sec == 0.0 || record_sec.is_nan() || playing_sec == 0.0 || playing_sec.is_nan() {
        return true;
    }
    (record_sec - playing_sec).abs() <= 12f64.max(playing_sec * 0.08)
}

pub fn clean_title(title: &str) -> String {
    let t = replace_all(paren_label(), title, "");
    let t = replace_all(bracket_label(), &t, "");
    let t = replace_all(dash_label(), &t, "");
    let t = replace_all(pipe_tail(), &t, "");
    let t = replace_all(mv_tail(), &t, "");
    let t = replace_all(lyric_word_tail(), &t, "${1}");
    js_trim(&t).to_string()
}

pub fn query_title(title: &str) -> String {
    let c = clean_title(title);
    let base = replace_all(any_paren(), &c, "");
    let base = js_trim(&replace_all(ws(), &base, " ")).to_string();
    if base.is_empty() { clean_title(title) } else { base }
}

pub fn search_title(title: &str) -> String {
    let c = clean_title(title);
    let n = replace_all(feat_paren(), &c, " ");
    let n = replace_all(feat_tail(), &n, " ");
    let n = replace_all(label_paren(), &n, " ");
    let n = replace_all(ws(), &n, " ");
    let n = replace_all(trail_punct(), &n, "");
    let n = js_trim(&n).to_string();
    if n.is_empty() { clean_title(title) } else { n }
}

/// Lower case, Latin accents folded, Chinese in Simplified form, only letters/marks/digits.
pub fn plain_words(s: &str) -> String {
    let d: String = s.nfkd().filter(|c| !('\u{0300}'..='\u{036f}').contains(c)).collect();
    let lower = d.to_lowercase();
    let spaced = replace_all(non_word(), &lower, " ");
    fold_han(js_trim(&spaced))
}

#[derive(Debug, Clone, PartialEq)]
pub struct RecordingName {
    pub core: String,
    pub aliases: Vec<String>,
    pub versions: String,
}

fn is_ver(w: &str) -> bool {
    w == "version" || w == "ver"
}

pub fn recording_name(title: &str, plain_text: bool) -> RecordingName {
    let name = nfkc(&clean_title(title));
    let groups = find_all(name_brackets(), &name);
    let mut core = replace_all(name_brackets(), &name, " ");
    let mut tail = String::new();
    if let Some(dash) = core.find(" - ") {
        tail = core[dash + 3..].to_string();
        core.truncate(dash);
    }
    let stripped = replace_all(feat_tail(), &core, "");
    let pw = plain_words(&stripped);
    let core = if pw.is_empty() { plain_words(&name) } else { pw };
    let mut versions: BTreeSet<String> = BTreeSet::new();
    let mut aliases: Vec<String> = Vec::new();
    let mut parts: Vec<String> = groups;
    parts.push(tail.clone());
    for part in &parts {
        if js_trim(part).is_empty() || is_match(credit_group(), part) {
            continue;
        }
        let remaster = is_match(remaster_re(), part);
        let tempo = plain_text && is_match(tempo_edit(), part);
        let pw = plain_words(part);
        let pw = replace_all(latin_han(), &pw, "${1} ${2}");
        let pw = replace_all(lo_fi(), &pw, "${1}lofi");
        let all: Vec<String> = pw.split(' ').filter(|w| !w.is_empty()).map(String::from).collect();
        let found = find_all(version_marks(), part);
        let mut words: Vec<String> = all
            .iter()
            .filter(|w| is_version_word(w) && !is_ver(w) && !(tempo && (is_match(tempo_edit(), w) || *w == "edit")))
            .cloned()
            .collect();
        let mut marks: Vec<String> = found.iter().filter(|m| m.as_str() != "版").cloned().collect();
        if words.is_empty() && marks.is_empty() && !remaster && !tempo {
            let qualifier: BTreeSet<&String> = all.iter().filter(|w| !is_ver(w) && !LABEL_WORDS.contains(&w.as_str())).collect();
            if !qualifier.is_empty() && all.iter().any(|w| is_ver(w)) {
                words.push(format!("version:{}", qualifier.into_iter().cloned().collect::<Vec<_>>().join("+")));
            }
            if found.iter().any(|m| m == "版") {
                for m in ban_word().captures_iter(part).filter_map(|c| c.ok()) {
                    let x = replace_all(ws(), &plain_words(m.get(1).map_or("", |g| g.as_str())), "");
                    if !x.is_empty() && !is_match(label_ban(), &x) {
                        marks.push(format!("版:{x}"));
                    }
                }
            }
        }
        for w in words.iter().chain(marks.iter()) {
            let lw = w.to_lowercase();
            versions.insert(version_same(&lw).to_string());
        }
        let named = all.iter().any(|w| is_version_word(w)) || !found.is_empty();
        if part != &tail && !named && is_match(letter(), part) && is_match(latin(), part) != is_match(latin(), &core) {
            let alias = plain_words(part);
            if !alias.is_empty() {
                aliases.push(alias);
            }
        }
    }
    RecordingName { core, aliases, versions: versions.into_iter().collect::<Vec<_>>().join(" ") }
}

fn not_a_name(w: &str) -> bool {
    is_version_word(w) || EXTRA_NOT_A_NAME.contains(&w) || w == "official"
}

pub fn artist_names(artist: &str) -> Vec<String> {
    let name = nfkc(&untopic(artist));
    let outside: Vec<String> = split_by(artist_split(), &replace_all(name_brackets(), &name, " ")).iter().map(|s| plain_words(s)).collect();
    let mut inside: Vec<String> = Vec::new();
    for b in find_all(name_brackets(), &name) {
        let mut chars = b.chars();
        chars.next();
        chars.next_back();
        let b: String = chars.collect();
        if !(is_match(credit_lead(), &b) || !plain_words(&b).split(' ').any(not_a_name)) {
            continue;
        }
        for piece in split_by(artist_split(), &replace_first(credit_lead(), &b, "")) {
            let a = plain_words(&piece);
            if utf16_len(&a) > 1 && is_match(letter(), &a) {
                inside.push(a);
            }
        }
    }
    outside.into_iter().chain(inside).filter(|a| !a.is_empty() && !PLACEHOLDER_ARTISTS.contains(&a.as_str())).collect()
}

fn share_artist(a: &[String], b: &[String]) -> bool {
    let within = |name: &str, list: &[String]| list.iter().any(|o| format!(" {o} ").contains(&format!(" {name} ")));
    a.iter().any(|x| within(x, b)) || b.iter().any(|y| within(y, a))
}

pub fn same_name(a: &RecordingName, b: &RecordingName) -> bool {
    a.versions == b.versions && std::iter::once(&a.core).chain(a.aliases.iter()).any(|x| std::iter::once(&b.core).chain(b.aliases.iter()).any(|y| x == y))
}

fn comparable(a: &[String], b: &[String]) -> bool {
    let scripts = [latin(), han(), hangul(), kana()];
    let used = |names: &[String]| -> Vec<usize> { (0..4).filter(|&i| names.iter().any(|n| is_match(scripts[i], n))).collect() };
    let (x, y) = (used(a), used(b));
    x.is_empty() || y.is_empty() || x.iter().any(|i| y.contains(i))
}

pub struct NameCheck {
    /// the entry's own length in seconds; NaN when unknown
    pub length: f64,
    pub plain_text: bool,
}

/// Whether a catalogue entry names the playing recording. `q_duration` is 0 / NaN when unknown.
pub fn names_recording(name: &str, artist: &str, q_title: &str, q_artist: &str, q_duration: f64, check: &NameCheck) -> bool {
    let title = nfkc(&clean_title(q_title));
    let their_name = recording_name(name, check.plain_text);
    let theirs = artist_names(artist);
    let mine = artist_names(q_artist);
    let dur_known = q_duration != 0.0 && !q_duration.is_nan();
    let uncheckable = !comparable(&mine, &theirs) && check.length > 0.0 && dur_known && (check.length - q_duration).abs() <= LRCRED_TOLERANCE_SEC;
    let credited = mine.is_empty() || theirs.is_empty() || uncheckable || share_artist(&mine, &theirs);
    if credited && same_name(&recording_name(&title, check.plain_text), &their_name) {
        return true;
    }
    let dash = match title.find(" - ") {
        Some(d) if d > 0 => d,
        _ => return false,
    };
    if theirs.is_empty() {
        return false;
    }
    let lead = artist_names(&title[..dash]);
    let rest = &title[dash + 3..];
    let labels = replace_first(feat_lazy(), rest, " ");
    let labels = replace_all(upload_label(), &labels, " ");
    let labels = replace_all(foreign_bracket(), &labels, " ");
    let bare = !is_match(pipe_any(), q_title)
        && !is_match(open_or_dash(), &search_title(&labels))
        && !find_all(name_brackets(), &title[..dash]).iter().any(|g| is_match(latin_or_digit(), g));
    (credited || bare) && !lead.is_empty() && share_artist(&lead, &theirs) && same_name(&recording_name(rest, check.plain_text), &their_name)
}

#[allow(dead_code)]
fn _unused(_: &Captures) {}

//! Blutheist native core. Only CPU-heavy, pure functions live here (lyrics parsing, library scanning, tag reading,
//! search index, FFT for the live spectrum). UI and playback stay in Kotlin/Media3, where Android's own stack is faster.
//! Each module is ported from the TypeScript original and is covered by tests ported from `tests/*.test.mjs`.

pub mod ambient;
pub mod artwork;
pub mod rooms;
pub mod backup;
pub mod canvas;
pub mod cloud;
pub mod color;
pub mod han_fold;
pub mod jsutil;
pub mod lyrics;
pub mod local;
pub mod local_gain;
pub mod m4a;
pub mod matching;
pub mod mayseeds;
pub mod names;
pub mod profile;
pub mod providers;
pub mod queue;
pub mod recs;
pub mod replay;
pub mod romanize;
pub mod sections;
pub mod share;
pub mod seeded;
pub mod analysis;
pub mod spectrum;
pub mod spotify;
pub mod stats;
pub mod ttml;
pub mod ytm;

use jni::objects::{JByteArray, JClass, JFloatArray, JString};
use jni::sys::{jbyteArray, jdouble, jfloatArray, jint, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// Runs `f`, turning a panic into its message.
fn caught<T>(f: impl FnOnce() -> T) -> Result<T, String> {
    catch_unwind(AssertUnwindSafe(f)).map_err(|p| {
        p.downcast_ref::<&str>()
            .map(|m| m.to_string())
            .or_else(|| p.downcast_ref::<String>().cloned())
            .unwrap_or_else(|| "native error".into())
    })
}

/// Every JNI entry point runs inside this: a panic becomes a Java `RuntimeException` the caller can catch, instead of
/// ending the whole app. Needs `panic = "unwind"` (Cargo.toml).
fn guard<'l, T>(env: &mut JNIEnv<'l>, fallback: T, f: impl FnOnce(&mut JNIEnv<'l>) -> T) -> T {
    match caught(|| f(&mut *env)) {
        Ok(out) => out,
        Err(message) => {
            if !env.exception_check().unwrap_or(true) {
                let _ = env.throw_new("java/lang/RuntimeException", message);
            }
            fallback
        }
    }
}

#[cfg(test)]
mod guard_tests {
    #[test]
    fn a_panic_is_caught_with_its_message() {
        assert_eq!(super::caught(|| 7), Ok(7));
        assert_eq!(super::caught(|| -> i32 { panic!("bad input") }), Err("bad input".to_string()));
        let n = 3;
        assert_eq!(super::caught(|| -> i32 { panic!("bad {n}") }), Err("bad 3".to_string()));
    }
}

/// `NativeBridge.spectrum(pcm: FloatArray, sampleRate: Float, bands: Int): FloatArray` (levels 0..100)
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_spectrum<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    pcm: JFloatArray<'l>,
    sample_rate: f32,
    bands: i32,
) -> jfloatArray {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let len = env.get_array_length(&pcm).unwrap_or(0) as usize;
        let mut buf = vec![0f32; len];
        if env.get_float_array_region(&pcm, 0, &mut buf).is_err() {
            return std::ptr::null_mut();
        }
        let out = spectrum::band_levels(&buf, sample_rate, bands.max(1) as usize);
        match env.new_float_array(out.len() as i32) {
            Ok(arr) => {
                let _ = env.set_float_array_region(&arr, 0, &out);
                arr.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// `NativeBridge.parseLyrics(raw: String, mode: Int): String` -> JSON.
/// mode 0 = LRC, 1 = enhanced (word-timed) LRC, 2 = karaoke (QRC/YRC), 3 = "does this look like karaoke" -> "true"/"false".
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_parseLyrics<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    raw: JString<'l>,
    mode: jint,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let input: String = match env.get_string(&raw) {
            Ok(s) => s.into(),
            Err(_) => return std::ptr::null_mut(),
        };
        let json = lyrics::parse_to_json(&input, mode);
        match env.new_string(json) {
            Ok(s) => s.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    })
}

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(|v| v.into()).unwrap_or_default()
}

/// `NativeBridge.titleOp(op: Int, text: String): String`
/// op 0 cleanTitle, 1 queryTitle, 2 searchTitle, 3 searchArtist, 4 plainWords, 5 creditForms (JSON array of strings),
/// 6 "true" when the credit names at least one artist.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_titleOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    text: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let t = jstr(env, &text);
        let out = match op {
            0 => names::clean_title(&t),
            1 => names::query_title(&t),
            2 => names::search_title(&t),
            3 => names::search_artist(&t),
            4 => names::plain_words(&t),
            5 => serde_json::to_string(&names::credit_forms(&t)).unwrap_or_else(|_| "[]".into()),
            6 => (!names::artist_names(&t).is_empty()).to_string(),
            _ => t,
        };
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.namesRecording(name, artist, qTitle, qArtist, qDuration, length, plainText): Boolean`
/// qDuration / length: seconds, 0 or NaN when unknown.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_namesRecording<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    name: JString<'l>,
    artist: JString<'l>,
    q_title: JString<'l>,
    q_artist: JString<'l>,
    q_duration: f64,
    length: f64,
    plain_text: u8,
) -> u8 {
    guard(&mut env, 0, move |env| {
        let (n, a, qt, qa) = (jstr(env, &name), jstr(env, &artist), jstr(env, &q_title), jstr(env, &q_artist));
        let check = names::NameCheck { length, plain_text: plain_text != 0 };
        names::names_recording(&n, &a, &qt, &qa, q_duration, &check) as u8
    })
}

/// `NativeBridge.ytmParse(op: Int, json: String, arg: String): String` (JSON in, JSON out; "null" on bad input).
/// op 0 search page (arg "videos" = Videos tab, else All), 1 search suggestions (arg = typed query),
/// 2 browse item from one renderer JSON, 3 continuation token of a response, 4 charts shelves, 5 moods,
/// 6 mood covers (arg = max), 7 album/playlist page (arg = browseId), 8 playlist continuation (arg = credit JSON),
/// 9 podcast page (arg = show id), 10 podcast shelves, 11 page credit, 12 mood page, 13 artist page,
/// 14 remote playlist (arg = JSON array of later-page tracks), 15 radio page (arg = seed id),
/// 16 queue credits (arg = video id), 17/18 browse item → album / artist card, 19 Home feed page, 20 podcast episodes continuation (arg = {title,author,thumb}), 21 playlist shelf continuation token,
/// 22 type-ahead rows topped up from search rows (json = suggestions, arg = rows JSON).
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_ytmParse<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    json: JString<'l>,
    arg: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (j, arg) = (jstr(env, &json), jstr(env, &arg));
        let out = match serde_json::from_str::<serde_json::Value>(&j) {
            Err(_) => "null".to_string(),
            Ok(v) => {
                let r = match op {
                    0 => ytm::parse_search_page(&v, arg == "videos"),
                    1 => serde_json::Value::Array(ytm::parse_search_suggestions(&v, &arg)),
                    2 => ytm::parse_browse_item(&v).unwrap_or(serde_json::Value::Null),
                    3 => ytm::continuation_token(&v).map(serde_json::Value::String).unwrap_or(serde_json::Value::Null),
                    4 => ytm::parse_charts_shelves(&v),
                    5 => ytm::parse_moods(&v),
                    6 => serde_json::json!(ytm::parse_mood_covers(&v, arg.parse().unwrap_or(2))),
                    7 => ytm::parse_release_page(&v, &arg),
                    8 => {
                        let credit = serde_json::from_str::<serde_json::Value>(&arg).map(|c| ytm::Credits::from_json(&c)).unwrap_or_default();
                        let (songs, continuation) = ytm::parse_playlist_continuation(&v, &credit);
                        serde_json::json!({"songs": songs, "continuation": continuation})
                    }
                    9 => ytm::parse_podcast_page(&v, &arg),
                    10 => ytm::parse_podcast_shelves(&v),
                    11 => ytm::page_credit(&v).to_json(),
                    12 => ytm::parse_mood_page(&v),
                    13 => ytm::parse_artist_page(&v),
                    14 => {
                        let more: Vec<serde_json::Value> = serde_json::from_str(&arg).unwrap_or_default();
                        ytm::parse_remote_playlist_page(&v, &more)
                    }
                    15 => ytm::parse_radio_page(&v, &arg),
                    23 => ytm::parse_mix_page(&v),
                    24 => ytm::parse_library_playlists(&v),
                    25 => ytm::parse_account(&v),
                    16 => ytm::parse_queue_credits(&v, &arg),
                    17 => ytm::browse_to_album(&v),
                    18 => ytm::browse_to_artist(&v),
                    19 => ytm::parse_home_page(&v),
                    20 => {
                        let show = serde_json::from_str::<serde_json::Value>(&arg).unwrap_or_default();
                        let g = |k: &str| show[k].as_str().unwrap_or("").to_string();
                        let (episodes, continuation) = ytm::parse_podcast_episodes(&v, &g("title"), &g("author"), &g("thumb"));
                        serde_json::json!({"episodes": episodes, "continuation": continuation})
                    }
                    22 => serde_json::Value::Array(ytm::with_search_rows(
                        v.as_array().cloned().unwrap_or_default(),
                        &serde_json::from_str::<Vec<serde_json::Value>>(&arg).unwrap_or_default(),
                    )),
                    21 => ytm::parse_playlist_shelf(&v).and_then(|(_, c)| c).map(serde_json::Value::String).unwrap_or(serde_json::Value::Null),
                    _ => serde_json::Value::Null,
                };
                r.to_string()
            }
        };
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.lyricsOp(op: Int, input: String, arg: String): String` (JSON out; "null" when nothing usable).
/// op 0 TTML → lines, 1 provider payload (any format) → `{lines}` / `{plain}`, 2 `input` = lines JSON, arg = source
/// → provider result, 3 `input` = lines JSON → lines with instrumental gaps.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_lyricsOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    input: JString<'l>,
    arg: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (input, arg) = (jstr(env, &input), jstr(env, &arg));
        let lines = || serde_json::from_str::<Vec<serde_json::Value>>(&input).unwrap_or_default();
        let out = match op {
            0 => serde_json::Value::Array(ttml::parse_ttml(&input)),
            1 => ttml::parse_provider_any(&input),
            2 => ttml::to_result(&arg, &lines()),
            3 => serde_json::Value::Array(ttml::with_instrumental_gaps(&lines())),
            _ => serde_json::Value::Null,
        };
        env.new_string(out.to_string()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.providerOp(op, input, arg)`: pure provider logic (see `providers::provider_op`); JSON out, "null" when none.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_providerOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    input: JString<'l>,
    arg: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (input, arg) = (jstr(env, &input), jstr(env, &arg));
        let out = providers::provider_op(op, &input, &arg);
        env.new_string(out.to_string()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.matchOp(op, input, arg)`: track matching and radio picking (see `matching::match_op`); JSON out.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_matchOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    input: JString<'l>,
    arg: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (input, arg) = (jstr(env, &input), jstr(env, &arg));
        let out = matching::match_op(op, &input, &arg);
        env.new_string(out.to_string()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.localOp(op, input, arg)`: local-library pure logic (see `local::local_op`); JSON out.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_localOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    input: JString<'l>,
    arg: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (input, arg) = (jstr(env, &input), jstr(env, &arg));
        let out = local::local_op(op, &input, &arg);
        env.new_string(out.to_string()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.gainFromFile(path)`: the file's ReplayGain track gain in dB, NaN when it has none.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_gainFromFile<'l>(mut env: JNIEnv<'l>, _class: JClass<'l>, path: JString<'l>) -> jdouble {
    guard(&mut env, f64::NAN, move |env| {
        let path = jstr(env, &path);
        local_gain::track_gain_db_file(&path).unwrap_or(f64::NAN)
    })
}

/// `NativeBridge.lyricsTagsFromFile(path)`: the file's lyrics tags as a JSON array of strings (already LRC-rebuilt).
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_lyricsTagsFromFile<'l>(mut env: JNIEnv<'l>, _class: JClass<'l>, path: JString<'l>) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let path = jstr(env, &path);
        let v = local_gain::lyrics_candidates_file(&path);
        let out = serde_json::to_string(&v).unwrap_or_else(|_| "[]".into());
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.queueOp(op, stateJson, argsJson)`: one play-queue reducer (see `queue.rs`); returns `{"state":…, "result":…}`.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_queueOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: JString<'l>,
    state: JString<'l>,
    args: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (op, state, args) = (jstr(env, &op), jstr(env, &state), jstr(env, &args));
        let st: serde_json::Value = serde_json::from_str(&state).unwrap_or(serde_json::Value::Null);
        let ar: serde_json::Value = serde_json::from_str(&args).unwrap_or(serde_json::Value::Null);
        let (next, result) = queue::queue_op(&op, &st, &ar);
        let out = serde_json::json!({ "state": next, "result": result }).to_string();
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.recsOp(op, argsJson)`: recommendation-engine pure logic (see `recs.rs`); returns the op's JSON result ("null" on bad input).
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_recsOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: JString<'l>,
    args: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let (op, args) = (jstr(env, &op), jstr(env, &args));
        let out = match serde_json::from_str::<serde_json::Value>(&args) {
            Ok(a) => recs::recs_op(&op, &a).to_string(),
            Err(_) => "null".to_string(),
        };
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.upgradeThumb(url, target)`: artwork URL rewritten to a `target`-px rendition (see `artwork::upgrade_thumb`).
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_upgradeThumb<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    url: JString<'l>,
    target: jint,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let url = jstr(env, &url);
        let out = artwork::upgrade_thumb(&url, target.max(0) as u32);
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.m4aTag(file, title, artist, album, cover, coverIsPng)`: the file with iTunes tags written, or null when the
/// file is not a tag-able MP4 (the caller keeps the untagged file). `album`/`cover` may be null.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_m4aTag<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    file: JByteArray<'l>,
    title: JString<'l>,
    artist: JString<'l>,
    album: JString<'l>,
    cover: JByteArray<'l>,
    cover_is_png: jni::sys::jboolean,
) -> jbyteArray {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let Ok(bytes) = env.convert_byte_array(&file) else { return std::ptr::null_mut() };
        let (title, artist) = (jstr(env, &title), jstr(env, &artist));
        let album = if album.is_null() { None } else { Some(jstr(env, &album)) };
        let cover = if cover.is_null() { None } else { env.convert_byte_array(&cover).ok() };
        let tags = m4a::Tags {
            title: &title,
            artist: &artist,
            album: album.as_deref(),
            cover: cover.as_deref().map(|c| (c, cover_is_png != 0)),
        };
        match m4a::tag_m4a(&bytes, &tags) {
            Ok(out) => env.byte_array_from_slice(&out).map(|a| a.into_raw()).unwrap_or(std::ptr::null_mut()),
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// `NativeBridge.analyse(left: ByteBuffer, right: ByteBuffer?, frames: Int, sampleRate: Int): DoubleArray`
/// Direct native-endian float32 buffers (no copy into the Java heap). Result (NaN = null):
/// [head, tail, lufs, onset, introBpm, introAt, outroBpm, outroAt]; null on bad input.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_analyse<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    left: jni::objects::JByteBuffer<'l>,
    right: jni::objects::JByteBuffer<'l>,
    frames: jint,
    sample_rate: jint,
) -> jni::sys::jdoubleArray {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let n = frames.max(0) as usize;
        let view = |env: &mut JNIEnv<'l>, b: &jni::objects::JByteBuffer<'l>| -> Option<&'static [f32]> {
            if b.is_null() {
                return None;
            }
            let ptr = env.get_direct_buffer_address(b).ok()?;
            let cap = env.get_direct_buffer_capacity(b).ok()?;
            if ptr.is_null() || cap < n * 4 || (ptr as usize) % 4 != 0 {
                return None;
            }
            Some(unsafe { std::slice::from_raw_parts(ptr as *const f32, n) })
        };
        let Some(l) = view(env, &left) else { return std::ptr::null_mut() };
        let r = view(env, &right);
        if n == 0 || sample_rate <= 0 {
            return std::ptr::null_mut();
        }
        let a = match r {
            Some(r) => analysis::analyse_buffer(&[l, r], sample_rate as f64),
            None => analysis::analyse_buffer(&[l], sample_rate as f64),
        };
        let nan = f64::NAN;
        let out = [
            a.head,
            a.tail,
            a.lufs.unwrap_or(nan),
            a.onset.unwrap_or(nan),
            a.intro.as_ref().map_or(nan, |b| b.bpm),
            a.intro.as_ref().map_or(nan, |b| b.at),
            a.outro.as_ref().map_or(nan, |b| b.bpm),
            a.outro.as_ref().map_or(nan, |b| b.at),
        ];
        match env.new_double_array(8) {
            Ok(arr) => {
                let _ = env.set_double_array_region(&arr, 0, &out);
                arr.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// `NativeBridge.coverRead(argb: IntArray, width: Int, height: Int): DoubleArray?` (`Bitmap.getPixels` order;
/// layout: `color::pack`). null when there is nothing to read.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_coverRead<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    argb: jni::objects::JIntArray<'l>,
    width: jint,
    height: jint,
) -> jni::sys::jdoubleArray {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let len = env.get_array_length(&argb).unwrap_or(0).max(0) as usize;
        let mut px = vec![0i32; len];
        if width <= 0 || height <= 0 || env.get_int_array_region(&argb, 0, &mut px).is_err() {
            return std::ptr::null_mut();
        }
        let rgba: Vec<u8> = px.iter().flat_map(|&p| [(p >> 16) as u8, (p >> 8) as u8, p as u8, (p >> 24) as u8]).collect();
        let Some(read) = color::read_cover(&rgba, width as usize, height as usize) else { return std::ptr::null_mut() };
        match env.new_double_array(color::READ_LEN as i32) {
            Ok(arr) => {
                let _ = env.set_double_array_region(&arr, 0, &color::pack(&read));
                arr.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// `NativeBridge.artworkPalette(read: DoubleArray?, light: Boolean): IntArray` — nine opaque ARGB colours,
/// in `color::artwork_palette` order.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_artworkPalette<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    read: jni::objects::JDoubleArray<'l>,
    light: jni::sys::jboolean,
) -> jni::sys::jintArray {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let mut buf = [0f64; color::READ_LEN];
        let ok = !read.is_null()
            && env.get_array_length(&read).map_or(false, |n| n as usize == color::READ_LEN)
            && env.get_double_array_region(&read, 0, &mut buf).is_ok();
        let cover = if ok { color::unpack(&buf) } else { None };
        let out: Vec<i32> = color::artwork_palette(cover.as_ref(), light != 0)
            .iter()
            .map(|c| i32::from_be_bytes([255, c[0], c[1], c[2]]))
            .collect();
        match env.new_int_array(out.len() as i32) {
            Ok(arr) => {
                let _ = env.set_int_array_region(&arr, 0, &out);
                arr.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// `NativeBridge.ambientPalette(argb: IntArray): IntArray?` — [primary, secondary] as opaque ARGB; null = no usable pixel.
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_ambientPalette<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    argb: jni::objects::JIntArray<'l>,
) -> jni::sys::jintArray {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let len = env.get_array_length(&argb).unwrap_or(0).max(0) as usize;
        let mut px = vec![0i32; len];
        if env.get_int_array_region(&argb, 0, &mut px).is_err() {
            return std::ptr::null_mut();
        }
        let rgba: Vec<u8> = px.iter().flat_map(|&p| [(p >> 16) as u8, (p >> 8) as u8, p as u8, (p >> 24) as u8]).collect();
        let Some(colors) = ambient::extract_palette(&rgba) else { return std::ptr::null_mut() };
        let out = colors.map(|c| i32::from_be_bytes([255, c[0], c[1], c[2]]));
        match env.new_int_array(2) {
            Ok(arr) => {
                let _ = env.set_int_array_region(&arr, 0, &out);
                arr.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// `NativeBridge.artworkOp(op, url, arg)`: src/lib/artwork.ts. 0 upgradeArtwork (arg = target px), 1 wideArtwork,
/// 2 spotifyHiRes (arg != 0: playlist pictures too), 3 the url if `artworkUrlOk`, else "".
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_artworkOp<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    op: jint,
    url: JString<'l>,
    arg: jint,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let url = jstr(env, &url);
        let out = match op {
            0 => artwork::upgrade_artwork(&url, arg.max(0) as u32),
            1 => artwork::wide_artwork(&url),
            2 => artwork::spotify_hi_res(&url, arg != 0),
            3 if artwork::artwork_url_ok(&url) => url,
            _ => String::new(),
        };
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    })
}

/// `NativeBridge.romanize(line): String?` (lib/romanize.ts)
#[no_mangle]
pub extern "system" fn Java_com_blutheist_music_nativebridge_NativeBridge_romanize<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    line: JString<'l>,
) -> jstring {
    guard(&mut env, std::ptr::null_mut(), move |env| {
        let line = jstr(env, &line);
        match romanize::romanize(&line) {
            Some(out) => env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
            None => std::ptr::null_mut(),
        }
    })
}

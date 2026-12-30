use blutheist_native::ytm::{parse_mix_page, parse_radio_page};
use serde_json::{json, Value};

fn row(id: &str, selected: bool) -> Value {
    json!({"playlistPanelVideoRenderer": {"videoId": id, "selected": selected, "title": {"runs": [{"text": id}]}}})
}

#[test]
fn mix_keeps_the_selected_song_and_reads_title_and_token() {
    let page = json!({"x": {"playlistPanelRenderer": {
        "title": "Mix - A", "contents": [row("aaaaaaaaaaa", true), row("bbbbbbbbbbb", false)],
        "continuations": [{"nextRadioContinuationData": {"continuation": "t1"}}]}}});
    let mix = parse_mix_page(&page);
    assert_eq!(mix["title"], "Mix - A");
    assert_eq!(mix["next"], "t1");
    assert_eq!(mix["tracks"].as_array().unwrap().len(), 2);
    assert_eq!(parse_radio_page(&page, "aaaaaaaaaaa")["tracks"].as_array().unwrap().len(), 1);
}

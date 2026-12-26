use blutheist_native::ytm::parse_home_page;
use serde_json::{json, Value};

fn card(browse: &str, title: &str, sub: &str) -> Value {
    json!({"musicTwoRowItemRenderer": {
        "title": {"runs": [{"text": title}]}, "subtitle": {"runs": [{"text": sub}]},
        "navigationEndpoint": {"browseEndpoint": {"browseId": browse}},
        "thumbnailRenderer": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://x/a=w60-h60", "width": 60, "height": 60}]}}}}})
}
fn shelf(title: &str, cards: Vec<Value>) -> Value {
    json!({"musicCarouselShelfRenderer": {"header": {"musicCarouselShelfBasicHeaderRenderer": {"title": {"runs": [{"text": title}]}}}, "contents": cards}})
}
fn first_page(sections: Vec<Value>, token: Option<&str>) -> Value {
    let mut list = json!({"contents": sections});
    if let Some(t) = token { list["continuations"] = json!([{"nextContinuationData": {"continuation": t}}]); }
    json!({"contents": {"singleColumnBrowseResultsRenderer": {"tabs": [{"tabRenderer": {"content": {"sectionListRenderer": list}}}]}}})
}

#[test]
fn shelves_keep_music_cards_and_need_three() {
    let page = first_page(vec![
        shelf("Albums", vec![card("MPREb_1", "A1", "x"), card("MPREb_2", "A2", "y"), card("UCabc", "Artist", "z"), card("VLPL1", "Mix", "w")]),
        shelf("Too short", vec![card("MPREb_3", "A3", "x"), card("MPREb_4", "A4", "y")]),
        shelf("With video word", vec![card("MPREb_5", "A5 videos", "x"), card("MPREb_6", "A6", "y"), card("MPREb_7", "A7", "y")]),
        json!({"musicShelfRenderer": {"contents": []}}),
    ], Some("TOKEN"));
    let r = parse_home_page(&page);
    let shelves = r["shelves"].as_array().unwrap();
    // "Too short" has 2 cards; "With video word" loses one card to the video filter and ends with 2: both dropped
    assert_eq!(shelves.len(), 1);
    assert_eq!(shelves[0]["title"], "Albums");
    let kinds: Vec<&str> = shelves[0]["items"].as_array().unwrap().iter().map(|i| i["kind"].as_str().unwrap()).collect();
    assert_eq!(kinds, ["album", "album", "artist", "playlist"]);
}

#[test]
fn continuation_page_shape_and_token() {
    let cont = json!({"continuationContents": {"sectionListContinuation": {
        "contents": [shelf("More", vec![card("MPREb_1", "A1", "x"), card("MPREb_2", "A2", "y"), card("MPREb_3", "A3", "z")])],
        "continuations": [{"nextContinuationData": {"continuation": "NEXT"}}]}}});
    let r = parse_home_page(&cont);
    assert_eq!(r["shelves"].as_array().unwrap().len(), 1);
    assert_eq!(r["continuation"], "NEXT");
    assert_eq!(parse_home_page(&json!({}))["shelves"], json!([]));
}

#[test]
fn caps_at_24_items() {
    let cards: Vec<Value> = (0..40).map(|i| card(&format!("MPREb_{i}"), &format!("T{i}"), "s")).collect();
    let r = parse_home_page(&first_page(vec![shelf("Big", cards)], None));
    assert_eq!(r["shelves"][0]["items"].as_array().unwrap().len(), 24);
    assert!(r["continuation"].is_null());
}

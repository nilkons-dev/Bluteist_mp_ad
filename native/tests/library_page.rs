use blutheist_native::ytm::{parse_account, parse_library_playlists};
use serde_json::json;

fn tile(id: &str, title: &str) -> serde_json::Value {
    json!({"musicTwoRowItemRenderer": {"title": {"runs": [{"text": title}]}, "subtitle": {"runs": [{"text": "3 songs"}]},
        "navigationEndpoint": {"browseEndpoint": {"browseId": id}}}})
}

#[test]
fn reads_playlists_and_skips_tiles_that_are_not() {
    let page = json!({"grid": {"items": [
        {"musicTwoRowItemRenderer": {"title": {"runs": [{"text": "New playlist"}]}}},
        tile("VLPLabc", "Video songs"), tile("UCxyz", "An artist")]}});
    let got = parse_library_playlists(&page);
    assert_eq!(got["items"].as_array().unwrap().len(), 1);
    assert_eq!(got["items"][0]["id"], "PLabc");
    assert_eq!(got["items"][0]["title"], "Video songs");
    assert_eq!(got["items"][0]["subtitle"], "3 songs");
}

#[test]
fn account_name_or_null() {
    let page = json!({"x": {"activeAccountHeaderRenderer": {"accountName": {"runs": [{"text": "Ankan"}]}}}});
    assert_eq!(parse_account(&page)["name"], "Ankan");
    assert!(parse_account(&json!({})).is_null());
}

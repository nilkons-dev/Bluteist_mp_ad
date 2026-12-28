use blutheist_native::romanize::romanize;

#[test]
fn matches_the_original() {
    let cases: Vec<(String, Option<String>)> = serde_json::from_str(include_str!("golden/romanize.json")).unwrap();
    assert!(cases.len() > 6000);
    for (line, expected) in cases {
        assert_eq!(romanize(&line), expected, "{line:?}");
    }
}

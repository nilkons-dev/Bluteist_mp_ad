//! `pastelFor` (src/lib/recs/sections.ts): values from the original `hash32(id) % 8`, run in Node.
#[test]
fn pastel_index_matches_the_original() {
    for (id, want) in [("", 5), ("a-mix", 3), ("UCx-radio", 1), ("seed-A", 6), ("বাংলা-mix", 4), ("😀-station", 5), ("UC123-station", 2), ("x-B", 4)] {
        let got = blutheist_native::recs::recs_op("pastelIndex", &serde_json::json!({ "id": id }));
        assert_eq!(got.as_u64(), Some(want), "{id}");
    }
}

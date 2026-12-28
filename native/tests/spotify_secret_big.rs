//! The web player's script is about 4 MB: finding the secret in it must finish.
use std::{sync::mpsc, thread, time::Duration};

#[test]
fn secret_is_found_in_a_script_of_real_size() {
    let filler = "var a={b:\"c\",d:function(e){return e+1}};".repeat(100_000);
    let script = format!("{filler}[{{secret:'ab\\'c',version:7}},{{secret:\"x\\\\y\",version:61}}]{filler}");
    let (tx, rx) = mpsc::channel();
    thread::spawn(move || tx.send(blutheist_native::spotify::player_secret(&script)));
    let found = rx.recv_timeout(Duration::from_secs(30)).expect("player_secret did not finish");
    assert_eq!(found["version"], 61);
    assert_eq!(found["secret"], "x\\y");
}

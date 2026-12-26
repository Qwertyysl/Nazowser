//! Runs the addresses of ad-block test pages through the engine.
//!
//!   cargo run --profile host --example iklan < rows.tsv
//!
//! Each line is `test <tab> group <tab> address`. Uses the lists that ship in
//! the APK, and asks as a script, a fetch and a picture on another site.

use std::{collections::BTreeMap, fs, io::Read};

use nazocore::filters::{self, Verdict};

fn main() {
    let assets = concat!(env!("CARGO_MANIFEST_DIR"), "/../app/src/main/assets/");
    let known: Vec<serde_json::Value> = serde_json::from_slice(&fs::read(format!("{assets}filters.json")).unwrap()).unwrap();
    let on: Vec<String> = known.iter().map(|f| f["id"].as_str().unwrap().into()).collect();
    let dir = std::env::temp_dir().join("nazo-iklan");
    fs::create_dir_all(&dir).unwrap();
    filters::unpack(&dir, &fs::read(format!("{assets}filters.br")).unwrap(), &on).unwrap();

    let mut text = String::new();
    std::io::stdin().read_to_string(&mut text).unwrap();
    let mut score = BTreeMap::<&str, (usize, usize)>::new();
    for line in text.lines() {
        let [test, group, url] = line.split('\t').collect::<Vec<_>>()[..] else { continue };
        let source = "https://test.example/";
        let blocked = ["xhr", "script", "image"].map(|kind| !matches!(filters::check(url, source, kind), Verdict::Allow));
        let s = score.entry(test).or_default();
        s.1 += 1;
        if blocked[0] { s.0 += 1 } else { println!("open  {test}  {group}  {url}  script={} image={}", blocked[1], blocked[2]) }
    }
    for (test, (blocked, all)) in score { println!("{test}: {blocked}/{all} blocked ({:.0}%)", 100. * blocked as f64 / all as f64) }
}

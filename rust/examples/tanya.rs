//! Answers what the app asks the filters, one JSON object to a line, so that
//! a page can be tried in a desktop browser with the real rules and scripts.
//!
//!   {"check": [url, source, kind]} · {"cosmetics": url} · {"generic": {…}}

use std::{fs, io::{BufRead, Write}};

use nazocore::filters::{self, Verdict};
use serde_json::{Value, json};

fn main() {
    let assets = concat!(env!("CARGO_MANIFEST_DIR"), "/../app/src/main/assets/");
    let known: Vec<Value> = serde_json::from_slice(&fs::read(format!("{assets}filters.json")).unwrap()).unwrap();
    let on: Vec<String> = known.iter().map(|f| f["id"].as_str().unwrap().into()).collect();
    let dir = std::env::temp_dir().join(format!("nazo-tanya-{}", std::process::id()));
    fs::create_dir_all(&dir).unwrap();
    filters::unpack(&dir, &fs::read(format!("{assets}filters.br")).unwrap(), &on).unwrap();
    fs::remove_dir_all(dir).unwrap();

    let mut out = std::io::stdout().lock();
    for line in std::io::stdin().lock().lines() {
        let q: Value = serde_json::from_str(&line.unwrap()).unwrap();
        let answer = if let Some(c) = q["check"].as_array() {
            match filters::check(c[0].as_str().unwrap(), c[1].as_str().unwrap(), c[2].as_str().unwrap()) {
                Verdict::Allow => Value::Null,
                Verdict::Block => json!(""),
                Verdict::Replace(data) => json!(data),
            }
        } else if let Some(url) = q["cosmetics"].as_str() {
            json!(filters::cosmetics(url))
        } else {
            let list = |v: &Value| v.as_array().into_iter().flatten().map(|s| s.as_str().unwrap().to_owned()).collect::<Vec<_>>();
            let g = &q["generic"];
            json!(filters::generic_css(&list(&g["classes"]), &list(&g["ids"]), &[0, 1, 2].map(|i| list(&g["starts"][i])), &list(&g["exceptions"]).into_iter().collect()))
        };
        writeln!(out, "{answer}").unwrap();
        out.flush().unwrap();
    }
}

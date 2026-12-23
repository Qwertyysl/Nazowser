//! Host tool: turns a directory of filter lists into the engine that ships in
//! the APK, and reports scriptlets that could not be resolved.
//!
//!   compile-filters <lists dir> <resources.json> <engine.dat>

use std::{collections::BTreeMap, fs, path::Path};

use nazocore::filters;

fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let [dir, resources, out] = &a[..] else { panic!("usage: compile-filters <lists> <resources.json> <engine.dat>") };
    let engine = filters::compile(Path::new(dir)).expect("compile lists");
    fs::write(out, engine.serialize()).expect("write engine");

    // The engine drops rules whose scriptlet is unknown without a word.
    let json: Vec<serde_json::Value> = serde_json::from_slice(&fs::read(resources).unwrap()).unwrap();
    let known: Vec<&str> = json.iter().flat_map(|r| {
        std::iter::once(&r["name"]).chain(r["aliases"].as_array().unwrap()).filter_map(|n| n.as_str())
    }).collect();
    let (mut used, mut missing) = (0, BTreeMap::<String, usize>::new());
    for f in fs::read_dir(dir).unwrap() {
        for line in filters::preprocess(&fs::read_to_string(f.unwrap().path()).unwrap()).lines() {
            let Some((_, rule)) = line.split_once("##+js(") else { continue };
            if line.starts_with('!') { continue }
            let name = rule.split([',', ')']).next().unwrap().trim();
            used += 1;
            let full = if name.ends_with(".js") { name.to_owned() } else { format!("{name}.js") };
            if !known.contains(&full.as_str()) { *missing.entry(name.to_owned()).or_default() += 1 }
        }
    }
    println!("{used} scriptlet rules, unresolved: {missing:?}");
}

//! Host tool: packs filter lists and scriptlets into the asset that ships in
//! the APK, and reports scriptlets that could not be resolved.
//!
//!   pack-filters <lists dir> <resources.json> <filters.br>

use std::{collections::BTreeMap, fs, path::Path};

use nazocore::{filters::{self, Bundle, Verdict}, hosts};

fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let [dir, resources, out] = &a[..] else { panic!("usage: pack-filters <lists> <resources.json> <filters.br>") };
    // Hosts that the rules stop anyway need not ship as well.
    let work = std::env::temp_dir().join(format!("nazo-pack-{}", std::process::id()));
    filters::activate(Path::new(dir), resources, &work).expect("lists compile");
    let _ = fs::remove_dir_all(&work);
    let new = |host: &&str| ["xhr", "script", "image", "sub_frame"].iter()
        .any(|kind| filters::check(&format!("https://{host}/a"), "https://page.example/", kind) == Verdict::Allow);
    let lists = fs::read_dir(dir).unwrap().map(|f| {
        let path = f.unwrap().path();
        // Comments are dropped, except `!#` directives.
        let text = fs::read_to_string(&path).unwrap();
        let name = path.file_stem().unwrap().to_string_lossy().into_owned();
        if name.starts_with(filters::HOSTS_PREFIX) {
            let mut left: Vec<&str> = hosts::names(&text).filter(new).collect();
            left.sort_unstable();
            println!("{name}: {} of {} hosts are new", left.len(), hosts::names(&text).count());
            return (name, left.join("\n") + "\n");
        }
        let text = text.lines()
            .filter(|l| !l.is_empty() && (!l.starts_with('!') || l.starts_with("!#")))
            .fold(String::new(), |t, l| t + l + "\n");
        (name, text)
    }).collect();
    let json = serde_json::to_vec(&Bundle { resources: fs::read_to_string(resources).unwrap(), lists }).unwrap();
    let mut packed = Vec::new();
    let params = brotli::enc::BrotliEncoderParams { quality: 11, lgwin: 24, size_hint: json.len(), ..Default::default() };
    brotli::BrotliCompress(&mut &json[..], &mut packed, &params).unwrap();
    fs::write(out, &packed).unwrap();
    println!("{} bytes packed into {}", json.len(), packed.len());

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

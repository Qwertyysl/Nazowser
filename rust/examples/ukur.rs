//! How long the blocking engine takes, on this machine:
//! `cargo run --profile host --example ukur`
use std::{fs, hint::black_box, time::Instant};

use nazocore::filters;

fn main() {
    let a = "../app/src/main/assets/";
    let known: Vec<serde_json::Value> = serde_json::from_slice(&fs::read(format!("{a}filters.json")).unwrap()).unwrap();
    let ids: Vec<String> = known.iter().map(|f| f["id"].as_str().unwrap().into()).collect();
    let dir = std::env::temp_dir().join("nazo-ukur");
    fs::create_dir_all(&dir).unwrap();
    let bundle = fs::read(format!("{a}filters.br")).unwrap();
    let t = Instant::now();
    filters::unpack(&dir, &bundle, &ids).unwrap();
    println!("unpack and compile {:?}", t.elapsed());
    for _ in 0..3 {
        let t = Instant::now();
        filters::load(&dir).unwrap();
        println!("load {:?}", t.elapsed());
    }
    println!("engine {} bytes", fs::metadata(dir.join("engine.dat")).unwrap().len());

    let page = "https://www.thestar.com.my/news";
    for (url, kind) in [
        ("https://googleads.g.doubleclick.net/pagead/id", "xhr"),
        ("https://example.com/app.js", "script"),
        ("https://i.ytimg.com/vi/abc/hqdefault.jpg", "image"),
        ("https://cdn.jsdelivr.net/npm/vue@3", "script"),
        ("https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1&ei=abc&ip=1.1.1.1&id=o-AAA&itag=251&source=youtube", "xhr"),
        ("https://static.xx.fbcdn.net/rsrc.php/v3/yN/r/abc123.css", "stylesheet"),
    ] {
        let n = 4000;
        let t = Instant::now();
        for _ in 0..n { black_box(filters::check(black_box(url), page, kind)); }
        println!("check {:?} {url}", t.elapsed() / n);
    }
    for url in ["https://m.youtube.com/watch?v=a", page, "https://www.google.com/search?q=a", "https://shopee.com.my/"] {
        let mut best = std::time::Duration::MAX;
        let mut sizes = (0, 0);
        for _ in 0..20 {
            let t = Instant::now();
            let c = filters::cosmetics(url);
            black_box(serde_json::to_string(&c).unwrap());
            best = best.min(t.elapsed());
            sizes = (c.css.len(), c.script.len());
        }
        println!("page {best:?}, css {} bytes, script {} bytes, {url}", sizes.0, sizes.1);
    }
}

//! Uses the engine and resources that ship in the APK.

use std::{fs, sync::Once};

use nazocore::filters::{self, Verdict};

fn load() {
    static ONCE: Once = Once::new();
    ONCE.call_once(|| {
        let assets = concat!(env!("CARGO_MANIFEST_DIR"), "/../app/src/main/assets/");
        let known: Vec<serde_json::Value> = serde_json::from_slice(&fs::read(format!("{assets}filters.json")).unwrap()).unwrap();
        let ids: Vec<String> = known.iter().map(|f| f["id"].as_str().unwrap().into()).collect();
        let dir = std::env::temp_dir().join(format!("nazo-filters-{}", std::process::id()));
        filters::unpack(&dir, &fs::read(format!("{assets}filters.br")).unwrap(), &ids).unwrap();
        // Everything below runs on the engine as reloaded from its cache.
        filters::unload();
        filters::load(&dir).unwrap();
        fs::remove_dir_all(dir).unwrap();
    });
}

#[test]
fn blocks_ads_and_allows_content() {
    load();
    let page = "https://example.com/";
    for (url, kind) in [
        ("https://googleads.g.doubleclick.net/pagead/id", "xhr"),
        ("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "script"),
        ("https://www.google-analytics.com/analytics.js", "script"),
        ("https://connect.facebook.net/en_US/fbevents.js", "script"),
    ] {
        assert_ne!(filters::check(url, page, kind), Verdict::Allow, "{url}");
    }
    for (url, kind) in [
        ("https://example.com/app.js", "script"),
        ("https://i.ytimg.com/vi/abc/hqdefault.jpg", "image"),
        ("https://cdn.jsdelivr.net/npm/vue@3", "script"),
        ("https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1", "xhr"),
    ] {
        assert_eq!(filters::check(url, page, kind), Verdict::Allow, "{url}");
    }
}

#[test]
fn youtube_gets_its_scriptlets() {
    load();
    let c = filters::cosmetics("https://m.youtube.com/watch?v=dQw4w9WgXcQ");
    // For tools/test-scripts.mjs, which runs them in a real browser.
    if let Ok(dir) = std::env::var("NAZO_DUMP") {
        fs::create_dir_all(&dir).unwrap();
        for host in ["m.youtube.com", "www.youtube.com"] {
            fs::write(format!("{dir}/{host}.js"), filters::cosmetics(&format!("https://{host}/")).script).unwrap();
        }
    }
    for needle in ["adPlacements", "playerAds", "adSlots", "jsonPrune(", "setConstant(", "jsonPruneFetchResponse(", "jsonEditFetchResponse("] {
        assert!(c.script.contains(needle), "missing {needle}");
    }
}

#[test]
fn plain_sites_get_no_scripts() {
    load();
    assert!(filters::cosmetics("https://example.com/").script.is_empty());
}

/// Work systems show their windows as boxes in the page.
#[test]
fn windows_drawn_in_the_page_stay() {
    load();
    let names = |l: &[&str]| l.iter().map(|s| (*s).to_owned()).collect::<Vec<_>>();
    let classes = names(&["curtain_popup", "popup", "popup_content", "popup-window", "modal", "modal-dialog", "modal-backdrop", "ui-dialog", "ui-widget-overlay", "swal2-popup", "swal2-container", "dialog", "overlay", "blockUI"]);
    let ids = names(&["curtain", "curtain2", "div_global_wait_popup", "div_item_details_popup", "popup_login", "popup", "dialog", "overlay"]);
    assert_eq!(filters::generic_css(&classes, &ids, &Default::default()), "");
}

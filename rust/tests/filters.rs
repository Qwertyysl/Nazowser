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
    assert_eq!(filters::generic_css(&classes, &ids, &Default::default(), &Default::default()), "");
}

/// Hosts of apps and phones, from a list made for DNS.
#[test]
fn listed_hosts_are_blocked_on_other_sites_only() {
    load();
    let page = "https://example.com/";
    for host in ["log.byteoversea.com", "data.mistat.xiaomi.com", "adsfs.oppomobile.com", "ads-api.tiktok.com", "sub.ads-api.tiktok.com", "metrika.yandex.ru"] {
        for kind in ["xhr", "script", "image", "sub_frame"] {
            assert_eq!(filters::check(&format!("https://{host}/a"), page, kind), Verdict::Block, "{host} {kind}");
        }
        // The user goes there, or the site is at home.
        let url = format!("https://{host}/a");
        assert_eq!(filters::check(&url, &url, "document"), Verdict::Allow, "{host}");
        assert_eq!(filters::check(&url, page, "popup"), Verdict::Allow, "{host}");
    }
    assert_eq!(filters::check("https://ads-api.tiktok.com/a", "https://www.tiktok.com/", "xhr"), Verdict::Allow);
    assert_eq!(filters::check("https://business-api.tiktok.com/a", "https://ads.tiktok.com/", "xhr"), Verdict::Allow);
    for url in [
        "https://accounts.google.com/gsi/client", "https://www.gstatic.com/recaptcha/a.js", "https://www.google.com/recaptcha/api.js", "https://connect.facebook.net/en_US/sdk.js",
        "https://js.stripe.com/v3/", "https://www.paypal.com/sdk/js", "https://fonts.googleapis.com/css2", "https://maps.googleapis.com/maps/api/js", "https://appleid.cdn-apple.com/a.js",
        "https://challenges.cloudflare.com/turnstile/v0/api.js", "https://hcaptcha.com/1/api.js", "https://login.microsoftonline.com/a", "https://player.vimeo.com/api/player.js", "https://platform.twitter.com/widgets.js",
        "https://code.jquery.com/jquery.js", "https://cdnjs.cloudflare.com/ajax/libs/a.js", "https://unpkg.com/a.js", "https://firebasestorage.googleapis.com/a.png", "https://fcmregistrations.googleapis.com/v1/a",
    ] {
        for kind in ["script", "xhr", "sub_frame"] { assert_eq!(filters::check(url, page, kind), Verdict::Allow, "{url} {kind}") }
    }
}

/// Four thousand rules on how a link begins stay with us, and the page gets
/// those that fit what it holds.
#[test]
fn rules_about_links_are_found_by_what_the_page_holds() {
    load();
    let c = filters::cosmetics("https://news.example/");
    assert!(c.generic && c.css.lines().count() < 700 && c.longest > 50, "{} rules, {} long", c.css.lines().count(), c.longest);
    let ask = |starts: [&[&str]; 3], except: &[&str]| filters::generic_css(&[], &[], &starts.map(|l| l.iter().map(|s| (*s).to_owned()).collect()), &except.iter().map(|s| (*s).to_owned()).collect());
    let rule = r#"[href^="https://h5.rp777wind.com/"]"#;
    assert!(!c.css.contains(rule));
    assert_eq!(ask([&["https://h5.rp777wind.com/a/b", "https://h5.rp777wind.com/c", "https://news.example/"], &[], &[]], &[]), format!("{rule}{{display:none!important}}\n"));
    assert_eq!(ask([&["https://h5.rp777wind.com/"], &[], &[]], &[rule]), "", "the site is an exception");
    assert_eq!(ask([&[], &["https://h5.rp777wind.com/"], &[]], &[]), "", "a title is no link");
    // Letters of any size, where the rule says so; the page decides that.
    assert!(ask([&[], &[], &["MejaVIP slot"]], &[]).contains(r#"img[alt^="mejavip" i]"#));
    assert_eq!(ask([&["/", "", "#a", "https://é.example/ü"], &["Berita hari ini"], &["Gambar"]], &[]), "");
}

/// What a page needs before it loads, without the rest.
#[test]
fn scripts_alone_are_the_same_scripts() {
    load();
    // The engine gives them in any order.
    let lines = |s: String| { let mut l: Vec<_> = s.lines().map(str::to_owned).collect(); l.sort(); l };
    for url in ["https://m.youtube.com/watch?v=a", "https://news.example/"] {
        assert!(lines(filters::scriptlets(url)) == lines(filters::cosmetics(url).script), "{url}");
    }
    assert!(!filters::scriptlets("https://m.youtube.com/").is_empty());
}

/// Rules on how links begin live outside the engine, also after a restart.
#[test]
fn link_rules_survive_a_restart() {
    let dir = std::env::temp_dir().join(format!("nazo-starts-{}", std::process::id()));
    let lists = dir.join("lists");
    std::fs::create_dir_all(&lists).unwrap();
    std::fs::write(dir.join("resources.json"), "[]").unwrap();
    std::fs::write(lists.join("a.txt"), "##a[href^=\"https://slot.example/\"]\n##[title^=\"menang\" i]\n##.iklan > a[href^=\"https://x.example/\"]\n##a[href^=\"https://y.example/\"]:has-text(z)\n").unwrap();
    let (engine, starts) = filters::compile(&lists).unwrap();
    assert_eq!(starts, ["[title^=\"menang\" i]", "a[href^=\"https://slot.example/\"]"]);
    let left = engine.url_cosmetic_resources("https://nowhere.invalid/");
    assert!(left.hide_selectors.iter().all(|s| !s.contains("slot.example") && !s.contains("menang")));
    std::fs::remove_dir_all(dir).unwrap();
}

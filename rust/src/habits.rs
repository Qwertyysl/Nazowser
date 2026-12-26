//! Which other sites a site's pages fetch from, learned from visits, so that
//! the way there can be made before the page asks. Stays on this device, goes
//! when the browsing data is cleared, and holds sites only, never addresses of
//! pages.

use std::{collections::HashMap, fs, io, path::Path, sync::{LazyLock, Mutex}, time::{Duration, Instant}};

use serde::{Deserialize, Serialize};

/// A page asks for most of what it needs soon after it opens.
const OPENING: Duration = Duration::from_secs(15);
/// Each early connection costs a little even when nobody uses it.
const HINTS: usize = 6;
const PER_SITE: usize = 20;
const SITES: usize = 300;
/// Visits in a row it takes to forget a site that was always used.
const SURE: u8 = 3;

#[derive(Default, Serialize, Deserialize)]
struct Site {
    /// Counts visits to any site, to tell which was here longest ago.
    last: u64,
    /// In the order first asked for.
    needs: Vec<Need>,
}
#[derive(Serialize, Deserialize)]
struct Need {
    origin: String,
    weight: u8,
    /// Asked for since the site was last opened.
    now: bool,
}

#[derive(Default)]
struct Habits { sites: HashMap<String, Site>, open: HashMap<String, Instant>, visits: u64, changed: bool }

static HABITS: LazyLock<Mutex<Habits>> = LazyLock::new(Default::default);

/// `https://host[:port]` of an https address, or nothing.
fn origin(url: &str) -> Option<&str> {
    let rest = url.strip_prefix("https://")?;
    let end = rest.find(['/', '?', '#']).unwrap_or(rest.len());
    (end > 0 && !rest[..end].contains('@')).then(|| &url[..8 + end])
}

impl Habits {
    fn expect(&mut self, page: &str, now: Instant) -> Vec<String> {
        let Some(site) = origin(page) else { return Vec::new() };
        self.open.retain(|_, t| now - *t < OPENING);
        // The same visit, told twice.
        if self.open.insert(site.to_owned(), now).is_some() { return Vec::new() }
        let Some(s) = self.sites.get_mut(site) else { return Vec::new() };
        self.visits += 1;
        self.changed = true;
        s.last = self.visits;
        for n in &mut s.needs {
            n.weight = if n.now { (n.weight + 1).min(SURE) } else { n.weight - 1 };
            n.now = false;
        }
        s.needs.retain(|n| n.weight > 0);
        let mut best: Vec<_> = s.needs.iter().collect();
        best.sort_by_key(|n| std::cmp::Reverse(n.weight));
        best.into_iter().take(HINTS).map(|n| n.origin.clone()).collect()
    }

    fn note(&mut self, page: &str, url: &str, now: Instant) {
        let (Some(site), Some(other)) = (origin(page), origin(url)) else { return };
        if !self.open.get(site).is_some_and(|t| now - *t < OPENING) { return }
        if !self.sites.contains_key(site) {
            if self.sites.len() >= SITES && let Some(oldest) = self.sites.iter().min_by_key(|(_, s)| s.last).map(|(k, _)| k.clone()) {
                self.sites.remove(&oldest);
            }
            self.visits += 1;
            self.sites.insert(site.to_owned(), Site { last: self.visits, needs: Vec::new() });
        }
        let s = self.sites.get_mut(site).unwrap();
        match s.needs.iter().position(|n| n.origin == other) {
            Some(i) if s.needs[i].now => return,
            Some(i) => s.needs[i].now = true,
            None if s.needs.len() < PER_SITE => s.needs.push(Need { origin: other.to_owned(), weight: 1, now: true }),
            None => return,
        }
        self.changed = true;
    }
}

/// `page` is about to open: what it is likely to need.
pub fn expect(page: &str) -> Vec<String> { HABITS.lock().unwrap().expect(page, Instant::now()) }

/// `page` fetches `url` from another site.
pub fn note(page: &str, url: &str) { HABITS.lock().unwrap().note(page, url, Instant::now()) }

pub fn load(file: &Path) {
    let Ok(sites) = fs::read(file).map_err(drop).and_then(|b| serde_json::from_slice::<HashMap<String, Site>>(&b).map_err(drop)) else { return };
    let mut h = HABITS.lock().unwrap();
    h.visits = sites.values().map(|s| s.last).max().unwrap_or(0);
    h.sites = sites;
}

pub fn save(file: &Path) -> io::Result<()> {
    // One at a time, or what was forgotten could be written after all.
    static TURN: Mutex<()> = Mutex::new(());
    let _turn = TURN.lock().unwrap();
    let json = {
        let mut h = HABITS.lock().unwrap();
        if !std::mem::take(&mut h.changed) { return Ok(()) }
        serde_json::to_vec(&h.sites)?
    };
    let tmp = file.with_extension("tmp");
    fs::write(&tmp, json)?;
    fs::rename(tmp, file)
}

pub fn forget() {
    let mut h = HABITS.lock().unwrap();
    *h = Habits { changed: true, ..Default::default() };
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn learns_and_unlearns() {
        let (mut h, mut t) = (Habits::default(), Instant::now());
        let page = "https://news.example/a?b#c";
        assert!(h.expect(page, t).is_empty());
        h.note("https://news.example/other", "https://cdn.example/x.js?token=1", t);
        h.note(page, "https://img.example:8443/a.png", t);
        h.note(page, "http://plain.example/a.png", t);
        // A page nobody opened, and one that has been open for long.
        h.note("https://frame.example/", "https://cdn.example/x.js", t);
        h.note(page, "https://late.example/", t + OPENING);
        let all = ["https://cdn.example", "https://img.example:8443"];
        assert!(h.expect(page, t).is_empty(), "told twice");
        for _ in 0..3 {
            t += OPENING;
            assert_eq!(h.expect(page, t), all);
            for a in all { h.note(page, a, t) }
        }
        t += OPENING;
        h.expect(page, t);
        // No longer used: remembered for a while, then gone.
        h.note(page, all[1], t);
        for left in [2, 2, 1, 1] {
            t += OPENING;
            let got = h.expect(page, t);
            assert_eq!(got.len(), left, "{got:?}");
            h.note(page, all[1], t);
        }
        assert_eq!(h.sites.len(), 1);
    }

    #[test]
    fn kept_until_forgotten() {
        let file = std::env::temp_dir().join(format!("nazo-habits-{}.json", std::process::id()));
        let page = "https://news.example/";
        expect(page);
        note(page, "https://cdn.example/a.js?secret=1");
        save(&file).unwrap();
        let text = fs::read_to_string(&file).unwrap();
        assert!(text.contains(r#""https://cdn.example""#) && !text.contains("secret"), "{text}");
        forget();
        load(&file);
        assert_eq!(expect(page), ["https://cdn.example"]);
        forget();
        save(&file).unwrap();
        assert_eq!(fs::read_to_string(&file).unwrap(), "{}");
        fs::remove_file(file).unwrap();
    }

    #[test]
    fn only_so_many_sites() {
        let (mut h, t) = (Habits::default(), Instant::now());
        for i in 0..SITES + 5 {
            let page = format!("https://s{i}.example/");
            h.expect(&page, t);
            // A page that needs nobody else, such as a frame, is not kept.
            h.expect(&format!("https://f{i}.example/"), t);
            h.note(&page, "https://cdn.example/", t);
        }
        assert_eq!(h.sites.len(), SITES);
        assert!(!h.sites.contains_key("https://s0.example") && h.sites.contains_key(&format!("https://s{}.example", SITES + 4)));
        assert_eq!((origin("https://a.b/c"), origin("https://u:p@a.b/"), origin("http://a.b/")), (Some("https://a.b"), None, None));
    }
}

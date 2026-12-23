//! Data saver for images.
//!
//! Many sites serve pictures through resizing CDNs whose URL carries the
//! width. Asking those for a phone-sized version saves most of the bytes and
//! the decoding work while still being sharper than the screen can show.
//! Hosts we do not know are left alone: re-encoding an image after it has been
//! downloaded would save nothing.

use std::{
    fs, io,
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering::Relaxed},
    time::{Duration, SystemTime},
};

use reqwest::header as h;
use serde::Serialize;
use sha2::{Digest, Sha256};
use url::Url;

use crate::net;

const MAX_BODY: usize = 12 * 1024 * 1024;
const CACHE_BYTES: u64 = 64 * 1024 * 1024;
const FRESH: Duration = Duration::from_secs(7 * 24 * 3600);

/// CDNs that scale by query string, with the width and height parameters.
const QUERY_CDNS: &[(&str, &str, &str)] = &[
    ("images.unsplash.com", "w", "h"),
    ("plus.unsplash.com", "w", "h"),
    ("imgix.net", "w", "h"),
    ("cdn.shopify.com", "width", "height"),
    ("images.ctfassets.net", "w", "h"),
    ("cdn.sanity.io", "w", "h"),
    ("wp.com", "w", "h"),
];

fn on(host: &str, domain: &str) -> bool {
    host.strip_suffix(domain).is_some_and(|rest| rest.is_empty() || rest.ends_with('.'))
}

/// The same picture at most `max` pixels wide, or `None` when the URL is
/// unknown or already small enough.
pub fn shrink(url: &str, max: u32) -> Option<String> {
    let u = Url::parse(url).ok().filter(|u| u.scheme() == "https")?;
    let host = u.host_str()?;

    if u.path().ends_with("/_next/image") {
        // Next.js rejects widths that are not in its configured list; these
        // two are in the default one.
        return scale_query(&u, "w", "h", if max < 1080 { 750 } else { 1080 });
    }
    if on(host, "googleusercontent.com") || on(host, "ggpht.com") {
        return google(url, max);
    }
    if host == "pbs.twimg.com" && u.path().starts_with("/media/") {
        let name = u.query_pairs().find(|(k, _)| k == "name")?.1.into_owned();
        let smaller = if max < 1080 { "small" } else { "medium" };
        return matches!(name.as_str(), "large" | "orig" | "4096x4096")
            .then(|| url.replacen(&format!("name={name}"), &format!("name={smaller}"), 1));
    }
    if host == "res.cloudinary.com" && !u.path().contains("/s--") {
        // Signed URLs (`/s--`) stop working when edited.
        return path_number(url, "/w_", &['/', ','], max).filter(|_| !url.contains(",h_"));
    }
    if host == "ichef.bbci.co.uk" {
        return path_number(url, "/news/", &['/'], if max < 1080 { 800 } else { 1024 });
    }
    if u.path().starts_with("/cdn-cgi/image/") && !u.path().contains("height=") {
        return path_number(url, "width=", &['/', ','], max);
    }
    let (_, w, ht) = QUERY_CDNS.iter().find(|(d, ..)| on(host, d))?;
    scale_query(&u, w, ht, max)
}

/// Lowers `w`, and `h` in proportion so the crop stays the same.
fn scale_query(u: &Url, w: &str, ht: &str, max: u32) -> Option<String> {
    let pairs: Vec<(String, String)> = u.query_pairs().into_owned().collect();
    let width: u32 = pairs.iter().find(|(k, _)| k == w)?.1.parse().ok()?;
    if width <= max { return None }
    // Imgix-style `dpr` multiplies the width again.
    if pairs.iter().any(|(k, _)| k == "dpr" || k == "s") { return None }
    let mut out = u.clone();
    out.query_pairs_mut().clear().extend_pairs(pairs.iter().map(|(k, v)| {
        let v = if k == w { max.to_string() }
            else if k == ht { v.parse::<u64>().map_or(v.clone(), |h| (h * max as u64 / width as u64).max(1).to_string()) }
            else { v.clone() };
        (k.clone(), v)
    }));
    Some(out.into())
}

/// Replaces the number between `key` and one of `ends`.
fn path_number(url: &str, key: &str, ends: &[char], max: u32) -> Option<String> {
    let at = url.find(key)? + key.len();
    let len = url[at..].find(ends)?;
    let n: u32 = url[at..at + len].parse().ok()?;
    (n > max).then(|| format!("{}{max}{}", &url[..at], &url[at + len..]))
}

/// Google photos: options after `=`, such as `=w1600-h900-rw` or `=s1200`.
fn google(url: &str, max: u32) -> Option<String> {
    let (base, options) = url.rsplit_once('=')?;
    let number = |o: &str, p: char| o.strip_prefix(p)?.parse::<u64>().ok();
    let biggest = options.split('-').filter_map(|o| number(o, 'w').or(number(o, 's'))).max()?;
    if biggest <= max as u64 { return None }
    let scaled = options.split('-').map(|o| {
        match ['w', 'h', 's'].iter().find_map(|p| Some((p, number(o, *p)?))) {
            Some((p, n)) => format!("{p}{}", (n * max as u64 / biggest).max(1)),
            None => o.to_owned(),
        }
    }).collect::<Vec<_>>().join("-");
    Some(format!("{base}={scaled}"))
}

const SAMPLE: u64 = 6;
static FETCHED: AtomicU64 = AtomicU64::new(0);
static SAVED: AtomicU64 = AtomicU64::new(0);

/// Estimated bytes saved since the last call.
pub fn take_saved() -> u64 { SAVED.swap(0, Relaxed) }

#[derive(Serialize)]
pub struct ImageHead { pub mime: String, pub headers: Vec<(String, String)> }

/// Returns `(head, body)` of the smaller image. Any error means "let WebView
/// load the original instead".
///
/// `original` is what the page asked for, if `url` replaces it. Its size is
/// only known to its server, so one in [`SAMPLE`] is asked for.
pub async fn fetch(url: &str, original: Option<&str>, headers: &[(String, String)], cache: &Path) -> io::Result<(Vec<u8>, Vec<u8>)> {
    let key: String = Sha256::digest(url.as_bytes()).iter().take(16).map(|b| format!("{b:02x}")).collect();
    let file = cache.join(key);
    if let Some(hit) = read_cached(&file) { return Ok(hit) }

    let mut r = net::http().get(url);
    for (k, v) in headers { r = r.header(k, v) }
    let r = r.timeout(Duration::from_secs(12)).send().await.map_err(io::Error::other)?;
    let get = |n: h::HeaderName| r.headers().get(n).and_then(|v| v.to_str().ok()).unwrap_or_default().to_owned();
    let mime = get(h::CONTENT_TYPE);
    if !r.status().is_success() || !mime.starts_with("image/") || r.content_length().unwrap_or(0) > MAX_BODY as u64 {
        return Err(io::Error::other("not a usable image"));
    }
    let store = !get(h::CACHE_CONTROL).contains("no-store") && get(h::SET_COOKIE).is_empty();
    let keep = [h::ACCESS_CONTROL_ALLOW_ORIGIN, h::CACHE_CONTROL, h::HeaderName::from_static("cross-origin-resource-policy")];
    let head = serde_json::to_vec(&ImageHead {
        mime: mime.split(';').next().unwrap_or_default().trim().to_owned(),
        headers: keep.into_iter().map(|k| (k.to_string(), get(k))).filter(|(_, v)| !v.is_empty()).collect(),
    })?;
    let body = r.bytes().await.map_err(io::Error::other)?.to_vec();
    if store { let _ = write_cached(&file, &head, &body); }
    if let Some(original) = original && FETCHED.fetch_add(1, Relaxed) % SAMPLE == SAMPLE - 1 {
        let mut ask = net::http().head(original).timeout(Duration::from_secs(8));
        for (k, v) in headers { ask = ask.header(k, v) }
        let small = body.len() as u64;
        net::rt().spawn(async move {
            let Ok(r) = ask.send().await else { return };
            let size = r.headers().get(h::CONTENT_LENGTH).and_then(|v| v.to_str().ok()?.parse::<u64>().ok());
            if r.status().is_success() && let Some(size) = size { SAVED.fetch_add(size.saturating_sub(small) * SAMPLE, Relaxed); }
        });
    }
    Ok((head, body))
}

fn read_cached(file: &Path) -> Option<(Vec<u8>, Vec<u8>)> {
    let age = SystemTime::now().duration_since(fs::metadata(file).ok()?.modified().ok()?).unwrap_or_default();
    if age > FRESH { return None }
    let mut data = fs::read(file).ok()?;
    let n = u32::from_le_bytes(data.get(..4)?.try_into().ok()?) as usize;
    let body = (data.len() >= 4 + n).then(|| data.split_off(4 + n))?;
    data.drain(..4);
    Some((data, body))
}

fn write_cached(file: &Path, head: &[u8], body: &[u8]) -> io::Result<()> {
    let dir = file.parent().ok_or(io::ErrorKind::InvalidInput)?;
    fs::create_dir_all(dir)?;
    let tmp = file.with_extension("tmp");
    fs::write(&tmp, [&(head.len() as u32).to_le_bytes(), head, body].concat())?;
    fs::rename(tmp, file)
}

/// Deletes the oldest files until the cache fits. Meant to run at startup.
pub fn trim(cache: &Path) {
    let Ok(dir) = fs::read_dir(cache) else { return };
    let mut files: Vec<(SystemTime, u64, PathBuf)> = dir.filter_map(|e| {
        let e = e.ok()?;
        let m = e.metadata().ok()?;
        Some((m.modified().ok()?, m.len(), e.path()))
    }).collect();
    files.sort();
    let mut size: u64 = files.iter().map(|f| f.1).sum();
    for (_, len, path) in files {
        if size <= CACHE_BYTES { break }
        if fs::remove_file(path).is_ok() { size -= len }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[track_caller]
    fn is(url: &str, max: u32, want: Option<&str>) { assert_eq!(shrink(url, max).as_deref(), want) }

    #[test]
    fn known_cdns() {
        is("https://images.unsplash.com/photo-1?w=1920&q=80", 720, Some("https://images.unsplash.com/photo-1?w=720&q=80"));
        is("https://assets.imgix.net/a.jpg?w=1600&h=800", 720, Some("https://assets.imgix.net/a.jpg?w=720&h=360"));
        is("https://res.cloudinary.com/demo/image/upload/w_1600/s.jpg", 720, Some("https://res.cloudinary.com/demo/image/upload/w_720/s.jpg"));
        is("https://ichef.bbci.co.uk/news/1536/x/a.jpg", 720, Some("https://ichef.bbci.co.uk/news/800/x/a.jpg"));
        is("https://lh3.googleusercontent.com/abc=w1600-h900-rw", 800, Some("https://lh3.googleusercontent.com/abc=w800-h450-rw"));
        is("https://site.my/_next/image?url=%2Fa.png&w=3840&q=75", 720, Some("https://site.my/_next/image?url=%2Fa.png&w=750&q=75"));
        is("https://site.my/cdn-cgi/image/width=2000,quality=80/a.jpg", 720, Some("https://site.my/cdn-cgi/image/width=720,quality=80/a.jpg"));
        is("https://pbs.twimg.com/media/a?format=jpg&name=orig", 1080, Some("https://pbs.twimg.com/media/a?format=jpg&name=medium"));
    }

    #[test]
    fn everything_else_is_untouched() {
        is("https://images.unsplash.com/photo-1?w=400", 720, None);
        is("https://notimgix.net/a.jpg?w=1600", 720, None);
        is("https://assets.imgix.net/a.jpg?w=1600&s=deadbeef", 720, None);
        is("https://res.cloudinary.com/d/image/upload/s--abc--/w_1600/s.jpg", 720, None);
        is("https://example.com/a.jpg?w=1600", 720, None);
        is("http://images.unsplash.com/photo-1?w=1920", 720, None);
    }

    #[test]
    fn cache_round_trip() {
        let dir = std::env::temp_dir().join(format!("nazo-saver-{}", std::process::id()));
        write_cached(&dir.join("k"), b"head", b"body").unwrap();
        assert_eq!(read_cached(&dir.join("k")).unwrap(), (b"head".to_vec(), b"body".to_vec()));
        fs::remove_dir_all(dir).unwrap();
    }
}

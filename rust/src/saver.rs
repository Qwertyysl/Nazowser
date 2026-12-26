//! Data saver for images.
//!
//! Many sites serve pictures through resizing CDNs whose URL carries the
//! width. Asking those for a phone-sized version saves most of the bytes and
//! the decoding work while still being sharper than the screen can show.
//! Most sites have no such CDN, and re-encoding an image after it has been
//! downloaded would save nothing. For those there is, if the user agreed to it,
//! a public service that fetches the picture and sends it on small: [`light`].

use std::{
    fs, io,
    path::{Path, PathBuf},
    collections::HashMap,
    sync::{Mutex, atomic::{AtomicU64, Ordering::Relaxed}},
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
        return scale_query(&u, "w", "h", if max < 640 { 640 } else if max < 1080 { 750 } else { 1080 });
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
        return path_number(url, "/news/", &['/'], if max < 640 { 480 } else if max < 1080 { 800 } else { 1024 })
            .or_else(|| path_number(url, "/ace/standard/", &['/'], if max < 640 { 480 } else if max < 1080 { 800 } else { 1024 }));
    }
    if host == "i.ytimg.com" && max < 640 {
        // 320 wide and of the same shape; the older names are of another.
        let (rest, name) = u.path().rsplit_once('/')?;
        let (name, kind) = name.rsplit_once('.')?;
        return (matches!(name, "hq720" | "maxresdefault") && rest.starts_with("/vi")).then(|| format!("https://i.ytimg.com{rest}/mqdefault.{kind}"));
    }
    if host == "upload.wikimedia.org" && u.path().contains("/thumb/") {
        // Only these widths are served.
        let (rest, name) = url.rsplit_once('/')?;
        let (n, name) = name.split_once("px-")?;
        let to = [330, 500, 960, 1280].into_iter().rfind(|w| *w <= max.max(500))?;
        return (n.parse::<u32>().ok()? > to).then(|| format!("{rest}/{to}px-{name}"));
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

/// Endings of host names that mean something only in the user's own network.
const LOCAL: &[&str] = &["local", "lan", "internal", "intranet", "home", "corp", "private", "arpa", "test", "example", "invalid", "localhost", "onion"];
/// Private photos whose address is all it takes to see them, and hosts that turn the service away.
const KEPT: &[&str] = &["googleusercontent.com", "ggpht.com", "fbcdn.net", "cdninstagram.com", "wikimedia.org", "wsrv.nl", "weserv.nl"];

/// Address of the picture `url` at the compression service, or `None` when it
/// should not be told about it, or could not do anything with it.
pub fn compressed(url: &str, max: u32) -> Option<String> {
    let u = Url::parse(url).ok().filter(|u| u.scheme() == "https" && u.port().is_none() && u.username().is_empty() && u.password().is_none())?;
    let Some(url::Host::Domain(host)) = u.host() else { return None };
    let (_, end) = host.trim_end_matches('.').rsplit_once('.')?;
    if LOCAL.contains(&end) || KEPT.iter().any(|d| on(host, d)) || url.len() > 1500 { return None }
    // Something that lets its holder in, rather than a plain address.
    let secret = |k: &str| {
        let k = k.to_ascii_lowercase();
        ["token", "sig", "key", "session", "expire", "auth", "policy", "credential", "secret", "ticket", "jwt", "hash", "hmac"].iter().any(|w| k.contains(w))
            || matches!(&*k, "oh" | "oe" | "hm" | "ex" | "is" | "sid" | "st" | "e" | "s" | "code" | "pass" | "email" | "user" | "uid")
    };
    if u.query_pairs().any(|(k, _)| secret(&k)) || u.path().contains("/s--") { return None }
    let kind = u.path().rsplit_once('.').map(|(_, k)| k.to_ascii_lowercase()).unwrap_or_default();
    // Vectors are small already and stay sharp.
    if matches!(&*kind, "svg" | "svgz" | "ico" | "cur") { return None }
    let mut out = Url::parse("https://wsrv.nl/").ok()?;
    let mut plain = u.clone();
    plain.set_fragment(None);
    {
        let mut q = out.query_pairs_mut();
        q.append_pair("url", plain.as_str());
        // Sheets of icons are cut by pixels, so what they come as keeps its size.
        if !matches!(&*kind, "png" | "gif") { q.append_pair("w", &max.to_string()).append_key_only("we"); }
        if kind == "gif" { q.append_pair("n", "-1"); }
        q.append_pair("q", if max < 640 { "20" } else { "55" }).append_pair("output", "webp");
    }
    Some(out.into())
}

/// Second, since 1970, until which the service is left alone.
static REST: AtomicU64 = AtomicU64::new(0);
/// Failures in a row that were not about one picture.
static MISSES: AtomicU64 = AtomicU64::new(0);
/// Hosts whose pictures the service could not get, and how often.
static REFUSED: Mutex<Option<HashMap<String, u8>>> = Mutex::new(None);

fn now() -> u64 { SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).unwrap_or_default().as_secs() }
fn rest(seconds: u64) { REST.store(now() + seconds, Relaxed); MISSES.store(0, Relaxed); }

/// The picture made small by the service. It is told the address and nothing
/// else: no cookies, no page it is on.
pub async fn light(url: &str, max: u32, cache: &Path) -> io::Result<(Vec<u8>, Vec<u8>)> {
    let small = compressed(url, max).ok_or(io::ErrorKind::Unsupported)?;
    let file = cache.join(name(&small));
    if let Some(hit) = read_cached(&file) { return Ok(hit) }
    let host = Url::parse(url).ok().and_then(|u| u.host_str().map(str::to_owned)).unwrap_or_default();
    let refused = || REFUSED.lock().unwrap().as_ref().and_then(|r| r.get(&host).copied()).unwrap_or(0);
    if now() < REST.load(Relaxed) || refused() >= 3 { return Err(io::ErrorKind::ConnectionRefused.into()) }

    let miss = |e: reqwest::Error| {
        if MISSES.fetch_add(1, Relaxed) >= 4 { rest(120) }
        io::Error::other(e)
    };
    let r = net::http().get(&small).header(h::USER_AGENT, "Mozilla/5.0").header(h::ACCEPT, "image/webp,*/*").timeout(Duration::from_secs(6)).send().await.map_err(miss)?;
    let status = r.status().as_u16();
    let mime = r.headers().get(h::CONTENT_TYPE).and_then(|v| v.to_str().ok()).unwrap_or_default().to_owned();
    if status == 429 { rest(3600) }
    if status >= 500 && MISSES.fetch_add(1, Relaxed) >= 4 { rest(120) }
    if status != 200 || !mime.starts_with("image/") {
        if (400..500).contains(&status) && status != 429 { *REFUSED.lock().unwrap().get_or_insert_default().entry(host).or_default() += 1; }
        return Err(io::Error::other("not a usable image"));
    }
    let was = r.headers().get("x-upstream-response-length").and_then(|v| v.to_str().ok()?.parse::<u64>().ok());
    let body = r.bytes().await.map_err(miss)?.to_vec();
    MISSES.store(0, Relaxed);
    let head = |was| serde_json::to_vec(&ImageHead {
        mime: mime.split(';').next().unwrap_or_default().trim().to_owned(), was,
        headers: vec![("access-control-allow-origin".into(), "*".into()), ("cache-control".into(), "max-age=604800".into())],
    });
    let _ = write_cached(&file, &head(None)?, &body);
    Ok((head(was)?, body))
}

const SAMPLE: u64 = 6;
static FETCHED: AtomicU64 = AtomicU64::new(0);
static SAVED: AtomicU64 = AtomicU64::new(0);

/// Estimated bytes saved since the last call.
pub fn take_saved() -> u64 { SAVED.swap(0, Relaxed) }

#[derive(Serialize)]
pub struct ImageHead {
    pub mime: String,
    pub headers: Vec<(String, String)>,
    /// Bytes of the original, when known. Left out of the cache: what comes from there saves nothing more.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub was: Option<u64>,
}

fn name(url: &str) -> String { Sha256::digest(url.as_bytes()).iter().take(16).map(|b| format!("{b:02x}")).collect() }

/// Returns `(head, body)` of the smaller image. Any error means "let WebView
/// load the original instead".
///
/// `original` is what the page asked for, if `url` replaces it. Its size is
/// only known to its server, so one in [`SAMPLE`] is asked for.
pub async fn fetch(url: &str, original: Option<&str>, headers: &[(String, String)], cache: &Path) -> io::Result<(Vec<u8>, Vec<u8>)> {
    let file = cache.join(name(url));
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
        was: None,
        headers: keep.into_iter().map(|k| (k.to_string(), get(k))).filter(|(_, v)| !v.is_empty()).collect(),
    })?;
    let body = r.bytes().await.map_err(io::Error::other)?.to_vec();
    if store { let _ = write_cached(&file, &head, &body); }
    if let Some(original) = original && FETCHED.fetch_add(1, Relaxed) % SAMPLE == 0 {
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
    fn lowest() {
        is("https://i.ytimg.com/vi/abc/hq720.jpg?sqp=x&rs=y", 480, Some("https://i.ytimg.com/vi/abc/mqdefault.jpg"));
        is("https://i.ytimg.com/vi/abc/hqdefault.jpg", 480, None);
        is("https://i.ytimg.com/vi/abc/hq720.jpg", 1080, None);
        is("https://upload.wikimedia.org/wikipedia/commons/thumb/3/3a/C.jpg/960px-C.jpg", 480, Some("https://upload.wikimedia.org/wikipedia/commons/thumb/3/3a/C.jpg/500px-C.jpg"));
        is("https://ichef.bbci.co.uk/ace/standard/976/x/a.jpg", 480, Some("https://ichef.bbci.co.uk/ace/standard/480/x/a.jpg"));
    }

    #[test]
    fn service() {
        assert_eq!(compressed("https://a.com.my/b c.jpg?v=2#x", 480).unwrap(), "https://wsrv.nl/?url=https%3A%2F%2Fa.com.my%2Fb%2520c.jpg%3Fv%3D2&w=480&we&q=20&output=webp");
        assert_eq!(compressed("https://a.com/i.PNG", 1080).unwrap(), "https://wsrv.nl/?url=https%3A%2F%2Fa.com%2Fi.PNG&q=55&output=webp");
        assert!(compressed("https://a.com/i.gif", 480).unwrap().contains("n=-1"));
        for no in [
            "http://a.com/a.jpg", "https://10.0.0.5/a.jpg", "https://[::1]/a.jpg", "https://server/a.jpg", "https://erp.local/a.jpg", "https://a.com:8443/a.jpg",
            "https://me:pw@a.com/a.jpg", "https://a.com/a.jpg?X-Amz-Signature=1", "https://a.com/a.jpg?access_token=1", "https://a.com/a.jpg?oh=1&oe=2",
            "https://lh3.googleusercontent.com/abc=w1600", "https://a.com/logo.svg", "https://a.com/favicon.ico", "data:image/png;base64,AA", "https://wsrv.nl/?url=a.com/a.jpg",
        ] { assert_eq!(compressed(no, 480), None, "{no}") }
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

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
    sync::{Arc, LazyLock, Mutex, atomic::{AtomicU64, AtomicUsize, Ordering::Relaxed}},
    time::{Duration, Instant, SystemTime},
};

use reqwest::header as h;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tokio::{sync::{Semaphore, oneshot}, time::timeout};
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
        // A little narrower is made anew, and may well be bigger.
        path_number(url, "width=", &['/', ','], max + max / 4)?;
        let small = path_number(url, "width=", &['/', ','], max)?;
        return Some(if max < 640 { path_number(&small, "quality=", &['/', ','], 50).unwrap_or(small) } else { small });
    }
    if let Some(rest) = u.path().strip_prefix("/tr:") {
        // ImageKit: `tr:w-auto,h-auto,q-80`, where nobody has told it how wide the screen is.
        let options = rest.split('/').next()?;
        let number = |p: &str| options.split(',').find_map(|o| o.strip_prefix(p)?.parse::<u64>().ok());
        if options.contains(':') || number("w-").is_none() && (number("h-").is_some() || !options.split(',').any(|o| o == "w-auto")) { return None }
        let was = number("w-").unwrap_or(u64::MAX);
        if was <= max as u64 { return None }
        let small: Vec<_> = options.split(',').map(|o| match o.split_once('-') {
            // As wide as asked for, but never made wider than it is.
            Some(("w", "auto")) if !options.split(',').any(|o| o.starts_with("c-") || o.starts_with("cm-")) => format!("w-{max},c-at_max"),
            Some(("w", _)) => format!("w-{max}"),
            Some(("h", h)) if h.parse::<u64>().is_ok() => format!("h-{}", (number("h-").unwrap_or(1) * max as u64 / was).max(1)),
            _ => o.to_owned(),
        }).collect();
        return Some(url.replacen(&format!("/tr:{options}"), &format!("/tr:{}", small.join(",")), 1));
    }
    if on(host, "jwpsrv.com") && u.path().starts_with("/thumbnails/") {
        // The still of a news video, in the few widths there are.
        let (rest, name) = url.rsplit_once('-')?;
        let (n, kind) = name.split_once('.')?;
        let to = [320, 480, 640, 720].into_iter().rfind(|w| *w <= max)?;
        return (n.parse::<u32>().ok()? > to).then(|| format!("{rest}-{to}.{kind}"));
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

/// A picture a page asks for, and what the user allows to be done about it.
#[derive(Deserialize)]
pub struct Ask {
    pub url: String,
    pub max: u32,
    /// Sent along when its own server is asked.
    pub headers: Vec<(String, String)>,
    /// The user agreed to the service.
    pub service: bool,
    /// The page is one of private pictures, or one the user signed in to.
    pub private: bool,
    /// Names of the cookies that go with it, and whether scripts are kept from them, where the engine can tell.
    pub cookies: Vec<(String, Option<bool>)>,
}

/// Why a picture that the service could have made small came in full.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Kept { Nothing = 0, NotAllowed = 1, Private = 2, Cookie = 3, Failed = 4 }

impl Ask {
    /// Does the picture's host know the user?
    fn known(&self) -> bool { self.cookies.iter().any(|(name, hidden)| personal(name, *hidden)) }

    /// Why the service is not asked. `Failed` when it may be: that is then the only reason left.
    fn kept(&self) -> Kept {
        if compressed(&self.url, self.max).is_none() { Kept::Nothing }
        else if !self.service { Kept::NotAllowed }
        else if self.private { Kept::Private }
        else if self.known() { Kept::Cookie }
        else { Kept::Failed }
    }
}

/// A head as JSON, and the picture.
pub type Picture = (Vec<u8>, Vec<u8>);

/// What the engine can be told at once about a picture it asks for.
pub enum Answer {
    Ready(Picture),
    /// The engine gets it itself.
    Full(Kept),
    /// It is on its way: [`wait`] has it. Whether any page may read it: such a
    /// picture is one that everybody gets.
    Later(u64, bool),
    /// The same, but the engine has enough of those to wait for.
    Crowded(u64),
}

/// Pictures the engine is promised at once. It keeps a thread waiting for each,
/// and has six to eight for all it reads this way, scripts included.
const AT_ONCE: usize = 4;
/// How long a question may take to answer when there are that many already.
const PATIENCE: Duration = Duration::from_secs(3);
/// One that nobody came for, because the page was left.
const LEFT: Duration = Duration::from_secs(60);
type Made = Option<(Picture, Kept)>;
static COMING: Mutex<Vec<(u64, Instant, oneshot::Receiver<Made>)>> = Mutex::new(Vec::new());
static NEXT: AtomicU64 = AtomicU64::new(1);
static WAITING: AtomicUsize = AtomicUsize::new(0);
/// Pictures only the engine itself can get.
static LOST: Mutex<Vec<String>> = Mutex::new(Vec::new());

/// One of the places of [`AT_ONCE`].
struct Place;
impl Place {
    fn take() -> Option<Place> { WAITING.try_update(Relaxed, Relaxed, |n| (n < AT_ONCE).then_some(n + 1)).ok().map(|_| Place) }
}
impl Drop for Place { fn drop(&mut self) { WAITING.fetch_sub(1, Relaxed); } }

/// What to do about a picture. Hardly ever waits: older engines ask one
/// question at a time, so that every script would wait as well.
pub async fn answer(ask: Ask, cache: &Path) -> Answer {
    match begin(ask, cache) {
        Answer::Crowded(id) => match timeout(PATIENCE, wait(id)).await {
            Ok(Some((small, Kept::Nothing))) => Answer::Ready(small),
            _ => Answer::Full(Kept::Failed),
        },
        a => a,
    }
}

fn begin(ask: Ask, cache: &Path) -> Answer {
    let kept = ask.kept();
    let service = compressed(&ask.url, ask.max).filter(|_| kept == Kept::Failed);
    let own = shrink(&ask.url, ask.max);
    for small in service.iter().chain(&own) {
        let key = name(small);
        if let Some(hit) = read_cached(&cache.join(&key)) {
            return Answer::Ready(with_size(hit, &key));
        }
    }
    if own.is_none() && (service.is_none() || resting(&ask.url)) { return Answer::Full(kept) }
    let open = service.is_some();
    // Its server would have to allow the page to read it, and that is not known yet.
    let asks = !open && ask.headers.iter().any(|(k, _)| k.eq_ignore_ascii_case("origin"));
    if asks || LOST.lock().unwrap().contains(&ask.url) { return Answer::Full(if kept == Kept::Nothing { Kept::Failed } else { kept }) }
    let (url, cache) = (ask.url.clone(), cache.to_owned());
    let place = Place::take();
    let placed = place.is_some();
    let made = async move {
        let _place = place;
        match picture(&ask, &cache).await {
            Ok(small) => Some((small, Kept::Nothing)),
            // A host that knows the user may want to hear who asks. Only the engine can say so.
            // And one that is not promised yet, the engine can still get itself.
            Err(_) if ask.private || ask.known() || !placed => None,
            Err(why) => whole(&ask).await.ok().map(|p| (p, why)),
        }
    };
    let id = promise(url, made);
    if placed { Answer::Later(id, open) } else { Answer::Crowded(id) }
}

/// Sizes of the originals of what the service made, until the engine has it.
static UNSEEN: LazyLock<Mutex<HashMap<String, u64>>> = LazyLock::new(Default::default);
fn with_size((head, body): Picture, key: &str) -> Picture {
    let Some(was) = UNSEEN.lock().unwrap().remove(key) else { return (head, body) };
    let head = match serde_json::from_slice::<serde_json::Value>(&head) {
        Ok(mut h) => { h["was"] = was.into(); h.to_string().into_bytes() }
        Err(_) => head,
    };
    (head, body)
}

/// Has the service make all of these at once. They are what a page has asked
/// the engine for, and the engine will come for them a few at a time.
pub fn ahead(asks: Vec<Ask>, cache: &Path) {
    static MANY: Semaphore = Semaphore::const_new(24);
    for ask in asks {
        if ask.kept() != Kept::Failed || resting(&ask.url) { continue }
        let Some(key) = compressed(&ask.url, ask.max).map(|small| name(&small)) else { continue };
        if is_fresh(&cache.join(&key)) { continue }
        let cache = cache.to_owned();
        net::rt().spawn(async move {
            let _turn = MANY.acquire().await;
            let _ = light(&ask.url, ask.max, &cache).await;
        });
    }
}

/// Has it made meanwhile, for [`wait`].
fn promise(url: String, making: impl Future<Output = Made> + Send + 'static) -> u64 {
    let (tell, made) = oneshot::channel();
    let id = NEXT.fetch_add(1, Relaxed);
    {
        let mut coming = COMING.lock().unwrap();
        coming.retain(|(_, since, _)| since.elapsed() < LEFT);
        coming.push((id, Instant::now(), made));
    }
    net::rt().spawn(async move {
        let made = making.await;
        if made.is_none() {
            let mut lost = LOST.lock().unwrap();
            if lost.len() >= 200 { lost.remove(0); }
            lost.push(url);
        }
        let _ = tell.send(made);
    });
    id
}

/// The picture promised by [`begin`], and why it came in full if it did.
/// Nothing when it could not be had: the engine then asks again, for itself.
pub async fn wait(id: u64) -> Made {
    let made = {
        let mut coming = COMING.lock().unwrap();
        let i = coming.iter().position(|c| c.0 == id)?;
        coming.swap_remove(i).2
    };
    made.await.ok().flatten()
}

/// Was this one promised, and then not to be had?
pub fn lost(url: &str) -> bool { LOST.lock().unwrap().iter().any(|l| l == url) }

/// The picture as its own server has it.
async fn whole(ask: &Ask) -> io::Result<Picture> {
    let mut r = net::http().get(&ask.url);
    for (k, v) in &ask.headers { r = r.header(k, v) }
    let r = r.timeout(Duration::from_secs(20)).send().await.map_err(io::Error::other)?;
    let get = |n: h::HeaderName| r.headers().get(n).and_then(|v| v.to_str().ok()).unwrap_or_default().to_owned();
    let mime = get(h::CONTENT_TYPE);
    // What the engine can tell by looking. It is told of a picture before anyone knows its kind, and takes drawings only at their word.
    let seen = ["jpeg", "jpg", "png", "gif", "webp", "avif", "bmp"].iter().any(|k| mime.strip_prefix("image/").is_some_and(|m| m.split(';').next() == Some(*k)));
    if !r.status().is_success() || !seen { return Err(io::Error::other("not a picture")) }
    let head = serde_json::to_vec(&ImageHead { mime: mime.split(';').next().unwrap_or_default().trim().to_owned(), headers: Vec::new() })?;
    Ok((head, r.bytes().await.map_err(io::Error::other)?.to_vec()))
}

/// The picture made as small as it may be, or why it is not. Kotlin gives what
/// only it knows; everything is decided here.
pub async fn picture(ask: &Ask, cache: &Path) -> Result<Picture, Kept> {
    let mut kept = ask.kept();
    if kept == Kept::Failed && let Ok((key, small)) = light(&ask.url, ask.max, cache).await { return Ok(with_size(small, &key)) }
    // Its own server may have a smaller one, whoever the user is there.
    let Some(small) = shrink(&ask.url, ask.max) else { return Err(kept) };
    if kept == Kept::Nothing { kept = Kept::Failed }
    fetch(&small, Some(&ask.url), &ask.headers, cache).await.map_err(|_| kept)
}

/// Cookies that count visits or spread the load, by how their names begin.
const COUNTING: &[&str] = &[
    "_ga", "_gid", "_gat", "_gcl", "_fbp", "_fbc", "_dc_gtm", "__cf", "_cfuvid", "cf_clearance", "__gads", "__gpi", "__eoi", "_clck", "_clsk", "_hj", "_scor", "_cb",
    "_chartbeat", "_ttp", "_tt_", "ttcsid", "_twpid", "_twsid", "__utm", "_pk_", "cto_", "_pin_unauth", "_uet", "panoramaId", "OptanonConsent", "OptanonAlertBoxClosed",
    "FCCDCF", "FCNEC", "_scid", "optimizely", "AWSALB", "AWSELB", "ak_bmsc", "bm_s", "_abck", "incap_ses", "visid_incap", "_cc_id", "bitmovin_analytics", "compass_uid",
];

/// May this cookie be what a signed-in user is known by? A site keeps scripts
/// from those; where the engine does not tell, every unknown one may be.
fn personal(name: &str, hidden: Option<bool>) -> bool {
    if COUNTING.iter().any(|c| name.starts_with(c)) { return false }
    if hidden != Some(false) { return true }
    let name = name.to_ascii_lowercase();
    ["sess", "auth", "token", "login", "logged", "signin", "signed", "jwt", "remember", "passw", "member", "account", "ident"].iter().any(|w| name.contains(w))
        || name.ends_with("sid")
        || name.split(|c: char| !c.is_ascii_alphanumeric()).any(|w| matches!(w, "user" | "userid" | "username" | "usr" | "uid" | "sso"))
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

fn host_of(url: &str) -> String { Url::parse(url).ok().and_then(|u| u.host_str().map(str::to_owned)).unwrap_or_default() }

/// Is the service left alone, or at least with pictures from this host?
fn resting(url: &str) -> bool {
    now() < REST.load(Relaxed) || REFUSED.lock().unwrap().as_ref().and_then(|r| r.get(&host_of(url)).copied()).unwrap_or(0) >= 3
}

/// The picture made small by the service. It is told the address and nothing
/// else: no cookies, no page it is on.
pub async fn light(url: &str, max: u32, cache: &Path) -> io::Result<(String, Picture)> {
    let small = compressed(url, max).ok_or(io::ErrorKind::Unsupported)?;
    let key = name(&small);
    let file = cache.join(&key);
    if let Some(hit) = read_cached(&file) { return Ok((key, hit)) }
    // Once, however many ask.
    static MAKING: LazyLock<Mutex<HashMap<String, Arc<tokio::sync::Mutex<()>>>>> = LazyLock::new(Default::default);
    let one = MAKING.lock().unwrap().entry(key.clone()).or_default().clone();
    let Ok(_turn) = one.try_lock() else {
        let _ = one.lock().await;
        return read_cached(&file).map(|hit| (key, hit)).ok_or(io::ErrorKind::NotFound.into());
    };
    struct Done<'a>(&'a str);
    impl Drop for Done<'_> { fn drop(&mut self) { MAKING.lock().unwrap().remove(self.0); } }
    let _done = Done(&key);
    let host = host_of(url);
    if resting(url) { return Err(io::ErrorKind::ConnectionRefused.into()) }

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
    let head = serde_json::to_vec(&ImageHead {
        mime: mime.split(';').next().unwrap_or_default().trim().to_owned(),
        headers: vec![("access-control-allow-origin".into(), "*".into()), ("cache-control".into(), "max-age=604800".into())],
    })?;
    if let Some(was) = was {
        let mut unseen = UNSEEN.lock().unwrap();
        if unseen.len() >= 500 { unseen.clear(); }
        unseen.insert(key.clone(), was);
    }
    let _ = write_cached(&file, &head, &body);
    drop(_done);
    Ok((key, (head, body)))
}

const SAMPLE: u64 = 6;
static FETCHED: AtomicU64 = AtomicU64::new(0);
static SAVED: AtomicU64 = AtomicU64::new(0);

/// Estimated bytes saved since the last call.
pub fn take_saved() -> u64 { SAVED.swap(0, Relaxed) }

/// The app may also find `was` in it: bytes of the original, where known, told once.
#[derive(Serialize)]
pub struct ImageHead {
    pub mime: String,
    pub headers: Vec<(String, String)>,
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

fn is_fresh(file: &Path) -> bool {
    fs::metadata(file).and_then(|m| m.modified()).is_ok_and(|t| SystemTime::now().duration_since(t).unwrap_or_default() <= FRESH)
}

fn read_cached(file: &Path) -> Option<Picture> {
    if !is_fresh(file) { return None }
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
    fn resizers_of_news_sites() {
        is("https://assets-jpcust.jwpsrv.com/thumbnails/3g1tq65d-720.jpg", 480, Some("https://assets-jpcust.jwpsrv.com/thumbnails/3g1tq65d-480.jpg"));
        is("https://cdn.jwpsrv.com/thumbnails/3g1tq65d-1920.jpg", 1080, Some("https://cdn.jwpsrv.com/thumbnails/3g1tq65d-720.jpg"));
        is("https://cdn.jwpsrv.com/thumbnails/3g1tq65d-320.jpg", 480, None);
        is("https://r.my/tr:w-auto,h-auto,q-80,f-webp/https://m.my/a-b.jpg", 480, Some("https://r.my/tr:w-480,c-at_max,h-auto,q-80,f-webp/https://m.my/a-b.jpg"));
        is("https://r.my/tr:w-1200,h-600/a.jpg", 480, Some("https://r.my/tr:w-480,h-240/a.jpg"));
        for same in ["https://r.my/tr:w-300/a.jpg", "https://r.my/tr:h-600,w-auto/a.jpg", "https://r.my/tr:q-80/a.jpg", "https://r.my/tr:w-900:rt-90/a.jpg"] { is(same, 480, None) }
        is("https://f.my/cdn-cgi/image/width=1200,quality=85/https://m.my/a.jpg", 1080, None);
        is("https://f.my/cdn-cgi/image/width=1200,quality=85,dpr=1/https://m.my/a.jpg", 480, Some("https://f.my/cdn-cgi/image/width=480,quality=50,dpr=1/https://m.my/a.jpg"));
    }

    #[test]
    fn whose_cookies() {
        // As found on news sites, none of them signed in to.
        for name in ["g_state", "AWSALB", "device", "subscriber_cookies_set_one", "bitmovin_analytics_uuid", "_pubcid"] { assert!(!personal(name, Some(false)), "{name}") }
        for name in ["PHPSESSID", "the_star_session", ".ASPXAUTH", "c_user", "connect.sid", "communicationToken", "wordpress_logged_in_1f", "user_id"] { assert!(personal(name, Some(false)), "{name}") }
        // Kept from scripts, or nobody can say.
        assert!(personal("SPC_EC", Some(true)) && personal("device", None) && !personal("_ga_X1", None) && !personal("__cf_bm", Some(true)));
    }

    #[tokio::test]
    async fn why_it_came_in_full() {
        let why = async |url: &str, service, private, cookie: Option<&str>| {
            let ask = Ask { url: url.into(), max: 480, headers: vec![], service, private, cookies: cookie.map(|c| (c.to_owned(), Some(true))).into_iter().collect() };
            picture(&ask, Path::new("/nowhere")).await.unwrap_err()
        };
        let url = "https://a.com/a.jpg";
        assert_eq!(why(url, false, true, Some("x")).await, Kept::NotAllowed);
        assert_eq!(why(url, true, true, None).await, Kept::Private);
        assert_eq!(why(url, true, false, Some("x")).await, Kept::Cookie);
        assert_eq!(why("https://10.0.0.5/a.jpg", false, false, None).await, Kept::Nothing);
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

    #[tokio::test]
    async fn a_page_does_not_wait() {
        let gif = || Some(((b"{}".to_vec(), b"GIF".to_vec()), Kept::Nothing));
        let slow = |i: usize, made: Made| promise(format!("https://a.com/{i}"), async move { tokio::time::sleep(Duration::from_millis(300)).await; made });
        let start = Instant::now();
        let ids: Vec<_> = (0..AT_ONCE).map(|i| slow(i, gif().filter(|_| i != 0))).collect();
        assert!(start.elapsed() < Duration::from_millis(100));
        for (i, id) in ids.iter().enumerate() { assert_eq!(wait(*id).await.is_some(), i != 0) }
        // On their way together, not one after the other.
        assert!(start.elapsed() < Duration::from_millis(900));
        assert!(wait(ids[1]).await.is_none());
        assert!(lost("https://a.com/0") && !lost("https://a.com/1"));

        // More would keep the engine from reading anything else.
        let places: Vec<_> = (0..AT_ONCE).map_while(|_| Place::take()).collect();
        assert!(places.len() == AT_ONCE && Place::take().is_none());
        drop(places);
        assert!(Place::take().is_some());

        // One that is lost is left to the engine from then on, as is one nobody could make smaller.
        let ask = |url: &str, origin: bool| Ask { url: url.into(), max: 480, headers: origin.then(|| ("Origin".into(), "https://b.com".into())).into_iter().collect(), service: false, private: false, cookies: vec![] };
        let why = |a| match begin(a, Path::new("/nowhere")) { Answer::Full(why) => why, _ => panic!() };
        assert_eq!(why(ask("https://a.com/a.jpg", false)), Kept::NotAllowed);
        assert_eq!(why(ask("https://a.com/cdn-cgi/image/width=2000/a.jpg", true)), Kept::NotAllowed);
    }

    #[tokio::test]
    async fn drawings_are_left_to_the_engine() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let server = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let at = server.local_addr().unwrap();
        tokio::spawn(async move {
            for kind in ["image/png", "image/svg+xml", "text/html"] {
                let (mut s, _) = server.accept().await.unwrap();
                let _ = s.read(&mut [0; 2048]).await;
                let _ = s.write_all(format!("HTTP/1.1 200 OK\r\ncontent-type: {kind}\r\ncontent-length: 1\r\nconnection: close\r\n\r\nx").as_bytes()).await;
            }
        });
        let ask = Ask { url: format!("http://{at}/logo"), max: 480, headers: vec![], service: true, private: false, cookies: vec![] };
        assert_eq!([whole(&ask).await.is_ok(), whole(&ask).await.is_ok(), whole(&ask).await.is_ok()], [true, false, false]);
    }

    #[test]
    fn cache_round_trip() {
        let dir = std::env::temp_dir().join(format!("nazo-saver-{}", std::process::id()));
        write_cached(&dir.join("k"), b"head", b"body").unwrap();
        assert_eq!(read_cached(&dir.join("k")).unwrap(), (b"head".to_vec(), b"body".to_vec()));

        // One the service made ahead still tells what it saved, once.
        let ask = || Ask { url: "https://awal.com/a.jpg".into(), max: 480, headers: vec![], service: true, private: false, cookies: vec![] };
        let key = name(&compressed("https://awal.com/a.jpg", 480).unwrap());
        write_cached(&dir.join(&key), br#"{"mime":"image/webp","headers":[]}"#, b"body").unwrap();
        UNSEEN.lock().unwrap().insert(key, 100);
        let head = || match begin(ask(), &dir) { Answer::Ready((head, _)) => String::from_utf8(head).unwrap(), _ => panic!() };
        assert!(head().contains(r#""was":100"#) && !head().contains("was"));
        fs::remove_dir_all(dir).unwrap();
    }
}

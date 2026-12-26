//! The downloader against a deliberately unpleasant local server.

use std::{
    fs::{self, File, OpenOptions},
    path::PathBuf,
    sync::{Arc, atomic::{AtomicI64, AtomicUsize, Ordering::SeqCst}},
    time::{Duration, Instant},
};

use nazocore::download::{self, Params, Phase, Status};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream}, time::sleep};

#[derive(Clone)]
struct Server {
    data: Arc<Vec<u8>>,
    ranges: bool,
    /// Bytes per second for each connection.
    throttle: Option<usize>,
    /// Connections beyond this get a 503.
    max_connections: usize,
    /// Hang up after this many body bytes.
    drop_after: Option<usize>,
    send_length: bool,
    etag: &'static str,
    /// Non-zero: hang up on everyone.
    outage: Arc<AtomicUsize>,
    /// Extra milliseconds for every 16 KB.
    brake: Arc<AtomicUsize>,
    /// This connection, counted from 1, crawls or goes silent.
    crawls: Option<usize>,
    silent: Option<usize>,
    count: Arc<AtomicUsize>,
    /// Every request head seen.
    heads: Arc<std::sync::Mutex<Vec<String>>>,
    /// Answers 403 after this many requests.
    good_for: usize,
    open: Arc<AtomicUsize>,
    peak: Arc<AtomicUsize>,
}

impl Server {
    fn new(len: usize) -> Self {
        let mut x = 0x9E3779B97F4A7C15u64;
        let data = (0..len).map(|_| { x ^= x << 13; x ^= x >> 7; x ^= x << 17; x as u8 }).collect();
        Server {
            data: Arc::new(data), ranges: true, throttle: None, max_connections: 64, drop_after: None,
            send_length: true, etag: "\"v1\"", outage: Arc::default(), brake: Arc::default(), crawls: None, silent: None,
            count: Arc::default(), heads: Arc::default(), good_for: usize::MAX, open: Arc::default(), peak: Arc::default(),
        }
    }

    async fn start(&self) -> String {
        let l = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = l.local_addr().unwrap();
        let s = self.clone();
        tokio::spawn(async move {
            while let Ok((c, _)) = l.accept().await {
                let s = s.clone();
                tokio::spawn(async move {
                    let n = s.open.fetch_add(1, SeqCst) + 1;
                    s.peak.fetch_max(n, SeqCst);
                    let _ = s.serve(c, n).await;
                    s.open.fetch_sub(1, SeqCst);
                });
            }
        });
        format!("http://{addr}/file.bin")
    }

    async fn serve(&self, mut c: TcpStream, n: usize) -> std::io::Result<()> {
        let number = self.count.fetch_add(1, SeqCst) + 1;
        let throttle = if self.crawls == Some(number) { Some(30 * 1024) } else { self.throttle };
        loop {
            let mut head = Vec::new();
            while !head.ends_with(b"\r\n\r\n") {
                if c.read_buf(&mut head).await? == 0 { return Ok(()) }
            }
            let head = String::from_utf8(head).unwrap().to_lowercase();
            if self.outage.load(SeqCst) != 0 { return Ok(()) }
            let asked = { let mut h = self.heads.lock().unwrap(); h.push(head.clone()); h.len() };
            if asked > self.good_for { c.write_all(b"HTTP/1.1 403 Expired\r\nContent-Length: 0\r\n\r\n").await?; continue }
            if n > self.max_connections {
                return c.write_all(b"HTTP/1.1 503 Busy\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").await;
            }
            let field = |k: &str| head.lines().find_map(|l| l.strip_prefix(k)).map(str::trim);
            let total = self.data.len();
            let same = field("if-range:").is_none_or(|v| v == self.etag);
            let range = field("range: bytes=").filter(|_| self.ranges && same).map(|r| {
                let (a, b) = r.split_once('-').unwrap();
                (a.parse::<usize>().unwrap(), b.parse::<usize>().map_or(total, |b| (b + 1).min(total)))
            });
            let (from, to) = range.unwrap_or((0, total));
            let mut h = if range.is_some() {
                format!("HTTP/1.1 206 Partial\r\nContent-Range: bytes {from}-{}/{total}\r\n", to - 1)
            } else { "HTTP/1.1 200 OK\r\n".into() };
            h += &format!("ETag: {}\r\n", self.etag);
            if self.send_length { h += &format!("Content-Length: {}\r\n\r\n", to - from) } else { h += "Connection: close\r\n\r\n" }
            c.write_all(h.as_bytes()).await?;
            let mut start = Instant::now();
            for (i, chunk) in self.data[from..to].chunks(16 * 1024).enumerate() {
                let brake = Duration::from_millis(self.brake.load(SeqCst) as u64);
                if !brake.is_zero() { sleep(brake).await; start += brake }
                if self.outage.load(SeqCst) != 0 { return Ok(()) }
                if self.drop_after.is_some_and(|d| i * 16 * 1024 >= d) { return Ok(()) }

                if self.silent == Some(number) && i >= 40 { sleep(Duration::from_secs(600)).await }
                c.write_all(chunk).await?;
                if let Some(rate) = throttle {
                    let due = Duration::from_secs_f64(((i + 1) * 16 * 1024) as f64 / rate as f64);
                    sleep(due.saturating_sub(start.elapsed())).await;
                }
            }
            if !self.send_length { return Ok(()) }
        }
    }
}

struct Case { patience: u64, id: i64, path: PathBuf, state: PathBuf }

impl Case {
    fn new() -> Self { Self::patient(60) }

    fn patient(patience: u64) -> Self {
        static NEXT: AtomicI64 = AtomicI64::new(1);
        let id = NEXT.fetch_add(1, SeqCst);
        let base = std::env::temp_dir().join(format!("nazo-dl-{}-{id}", std::process::id()));
        Case { patience, id, path: base.with_extension("bin"), state: base.with_extension("json") }
    }

    fn begin(&self, url: &str, connections: usize) {
        let file: File = OpenOptions::new().create(true).truncate(false).read(true).write(true).open(&self.path).unwrap();
        let p = Params { url: url.into(), headers: Default::default(), connections, state: self.state.clone(), patience: self.patience };
        download::start(self.id, p, file);
    }

    async fn end(&self) -> Status { self.until(|s| matches!(s.phase, Phase::Done | Phase::Failed | Phase::Paused)).await }

    async fn until(&self, f: impl Fn(&Status) -> bool) -> Status {
        for _ in 0..1200 {
            let s = download::status(self.id).unwrap();
            if f(&s) { return s }
            sleep(Duration::from_millis(25)).await;
        }
        panic!("timed out: {:?}", download::status(self.id));
    }

    fn matches(&self, data: &[u8]) -> bool { fs::read(&self.path).unwrap() == data }
}

impl Drop for Case {
    fn drop(&mut self) {
        download::remove(self.id);
        let _ = fs::remove_file(&self.path);
    }
}

const MB: usize = 1024 * 1024;

#[tokio::test(flavor = "multi_thread")]
async fn sixteen_connections_beat_one() {
    let s = Server { throttle: Some(2 * MB), ..Server::new(64 * MB) };
    let url = s.start().await;
    let c = Case::new();
    let t = Instant::now();
    c.begin(&url, 16);
    let end = c.end().await;
    println!("64 MB in {:?}: normal {} KB/s, boosted {} KB/s", t.elapsed(), end.normal / 1024, end.boosted / 1024);
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(c.matches(&s.data));
    assert_eq!(s.peak.load(SeqCst), 16);
    // A single connection is capped at 2 MB/s, so "normal" must say so...
    assert!((end.normal as f64 / (2 * MB) as f64 - 1.0).abs() < 0.15, "normal {}", end.normal);
    // ...and sixteen of them must get close to sixteen times that.
    assert!(end.boosted > 24 * MB as u64, "boosted {}", end.boosted);
    assert!(!c.state.exists());
}

/// The speed shown for one connection follows the network as it changes.
#[tokio::test(flavor = "multi_thread")]
async fn base_speed_is_live() {
    let s = Server { throttle: Some(MB), ..Server::new(64 * MB) };
    let c = Case::new();
    c.begin(&s.start().await, 4);
    let first = c.until(|s| s.phase == Phase::Measuring && s.speed > 0).await;
    assert_eq!(first.base, first.speed, "nothing to add yet");
    c.until(|s| s.connections == 4).await;
    sleep(Duration::from_millis(3000)).await;
    let fast = download::status(c.id).unwrap();
    assert!(fast.speed as f64 > 3.0 * fast.base as f64, "{} of {}", fast.base, fast.speed);
    s.brake.store(48, SeqCst);
    sleep(Duration::from_millis(3000)).await;
    let slow = download::status(c.id).unwrap();
    assert!(slow.base * 2 < fast.base, "{} then {}", fast.base, slow.base);
    assert!(slow.speed > slow.base);
}

#[tokio::test(flavor = "multi_thread")]
async fn survives_dropped_connections() {
    let s = Server { drop_after: Some(3 * MB), ..Server::new(40 * MB) };
    let c = Case::new();
    c.begin(&s.start().await, 8);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(end.retries > 0);
    assert!(c.matches(&s.data));
}

#[tokio::test(flavor = "multi_thread")]
async fn respects_a_connection_limit() {
    let s = Server { max_connections: 4, throttle: Some(4 * MB), ..Server::new(40 * MB) };
    let c = Case::new();
    c.begin(&s.start().await, 16);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(c.matches(&s.data));
}

#[tokio::test(flavor = "multi_thread")]
async fn falls_back_without_ranges() {
    for send_length in [true, false] {
        let s = Server { ranges: false, send_length, ..Server::new(5 * MB + 123) };
        let c = Case::new();
        c.begin(&s.start().await, 16);
        let end = c.end().await;
        assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
        assert!(!end.resumable);
        assert_eq!(end.done, s.data.len() as u64);
        assert!(c.matches(&s.data));
        assert_eq!(s.peak.load(SeqCst), 1);
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn pause_and_resume() {
    let s = Server { throttle: Some(2 * MB), ..Server::new(24 * MB) };
    let url = s.start().await;
    let c = Case::new();
    c.begin(&url, 4);
    c.until(|s| s.done > 6 * MB as u64).await;
    download::pause(c.id);
    let paused = c.end().await;
    assert_eq!(paused.phase, Phase::Paused);
    assert!(paused.done < s.data.len() as u64);
    assert!(c.state.exists());

    c.begin(&url, 16);
    let first = download::status(c.id).unwrap();
    assert!(first.done >= paused.done, "resume must not start from zero");
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(c.matches(&s.data));
}

#[tokio::test(flavor = "multi_thread")]
async fn changed_file_restarts_cleanly() {
    let old = Server { throttle: Some(4 * MB), ..Server::new(16 * MB) };
    let c = Case::new();
    c.begin(&old.start().await, 4);
    c.until(|s| s.done > 5 * MB as u64).await;
    download::pause(c.id);
    c.end().await;

    let mut new = Server { etag: "\"v2\"", ..Server::new(9 * MB) };
    Arc::make_mut(&mut new.data).iter_mut().for_each(|b| *b = !*b);
    c.begin(&new.start().await, 4);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(c.matches(&new.data), "old and new content were mixed");
}

/// The server disappears for a few seconds in the middle, as when a phone
/// changes from Wi-Fi to mobile data.
#[tokio::test(flavor = "multi_thread")]
async fn rides_out_an_outage() {
    let mut s = Server { throttle: Some(2 * MB), ..Server::new(24 * MB) };
    let down = Arc::new(AtomicUsize::new(0));
    s.outage = down.clone();
    let c = Case::new();
    c.begin(&s.start().await, 8);
    c.until(|s| s.done > 6 * MB as u64).await;
    down.store(1, SeqCst);
    sleep(Duration::from_secs(4)).await;
    down.store(0, SeqCst);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(end.retries > 0);
    assert!(c.matches(&s.data));
}

/// Gives up after its patience, keeps its progress, and resumes later.
#[tokio::test(flavor = "multi_thread")]
async fn long_outage_fails_but_keeps_progress() {
    let s = Server { throttle: Some(2 * MB), ..Server::new(24 * MB) };
    let url = s.start().await;
    let c = Case::patient(2);
    c.begin(&url, 8);
    c.until(|s| s.done > 6 * MB as u64).await;
    s.outage.store(1, SeqCst);
    let failed = c.end().await;
    assert_eq!(failed.phase, Phase::Failed);
    assert!(failed.transient && c.state.exists());
    s.outage.store(0, SeqCst);
    c.begin(&url, 8);
    assert!(download::status(c.id).unwrap().done >= failed.done);
    assert_eq!(c.end().await.phase, Phase::Done);
    assert!(c.matches(&s.data));
}

/// The app is killed: nobody calls pause, only the periodic save remains.
#[tokio::test(flavor = "multi_thread")]
async fn progress_is_saved_periodically() {
    let s = Server { throttle: Some(MB), ..Server::new(12 * MB) };
    let url = s.start().await;
    let c = Case::new();
    c.begin(&url, 2);
    // Saved every two seconds, so at most about 4 MB of this may be missing.
    c.until(|s| s.done > 7 * MB as u64).await;
    let (path, state) = (c.path.with_extension("copy"), c.state.with_extension("copy.json"));
    fs::copy(&c.state, &state).unwrap();
    fs::copy(&c.path, &path).unwrap();
    let after = Case { path, state, ..Case::new() };
    after.begin(&url, 8);
    assert!(download::status(after.id).unwrap().done > 2 * MB as u64);
    assert_eq!(after.end().await.phase, Phase::Done);
    assert!(after.matches(&s.data));
}

#[tokio::test(flavor = "multi_thread")]
async fn nudge_reconnects_without_losing_data() {
    let s = Server { throttle: Some(2 * MB), ..Server::new(32 * MB) };
    let c = Case::new();
    c.begin(&s.start().await, 8);
    c.until(|s| s.done > 6 * MB as u64).await;
    download::nudge();
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(end.retries > 0 && c.matches(&s.data));
}

#[tokio::test(flavor = "multi_thread")]
async fn restarts_when_the_server_cannot_resume() {
    let s = Server { ranges: false, throttle: Some(4 * MB), ..Server::new(4 * MB) };
    let c = Case::new();
    c.begin(&s.start().await, 16);
    c.until(|s| s.done > MB as u64).await;
    s.outage.store(1, SeqCst);
    sleep(Duration::from_millis(700)).await;
    s.outage.store(0, SeqCst);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(c.matches(&s.data));
}

#[tokio::test(flavor = "multi_thread")]
async fn tiny_and_empty_files() {
    for len in [0, 1, 1000] {
        let s = Server { ranges: len > 0, ..Server::new(len) };
        let c = Case::new();
        c.begin(&s.start().await, 16);
        let end = c.end().await;
        assert_eq!(end.phase, Phase::Done, "{len}: {:?}", end.error);
        assert!(c.matches(&s.data));
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn reports_a_dead_server() {
    let c = Case::patient(1);
    c.begin("http://127.0.0.1:1/x", 4);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Failed);
    assert!(end.transient);
    assert!(end.error.is_some());
}

/// The end of a download must not hang on its worst connection.
#[tokio::test(flavor = "multi_thread")]
async fn a_bad_connection_is_not_waited_for() {
    for (crawls, silent) in [(Some(3), None), (None, Some(3)), (Some(1), None)] {
        let s = Server { throttle: Some(2 * MB), crawls, silent, ..Server::new(24 * MB) };
        let url = s.start().await;
        let c = Case::new();
        let t = Instant::now();
        c.begin(&url, 6);
        let end = c.end().await;
        assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
        assert!(c.matches(&s.data));
        assert_eq!(end.segments.iter().map(|s| s[2] - s[0]).sum::<u64>(), 24 * MB as u64);
        assert!(t.elapsed() < Duration::from_secs(9), "{crawls:?} {silent:?} took {:?}", t.elapsed());
    }
}

/// When every connection is slow, none is dropped for it.
#[tokio::test(flavor = "multi_thread")]
async fn slow_for_all_is_left_alone() {
    let s = Server { throttle: Some(96 * 1024), ..Server::new(3 * MB) };
    let url = s.start().await;
    let c = Case::new();
    let t = Instant::now();
    c.begin(&url, 4);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done);
    assert!(c.matches(&s.data));
    assert!(s.count.load(SeqCst) < 12, "{} connections", s.count.load(SeqCst));
    assert!(t.elapsed() < Duration::from_secs(13), "{:?}", t.elapsed());
    // What one connection does is told as it is, though measured for less long.
    let true_speed = 96. * 1024.;
    assert!((end.normal as f64 / true_speed - 1.).abs() < 0.3, "{}", end.normal);
}

/// Sent on once, not for every connection; asked again when that address runs
/// out; and what is for the first host stays with it.
#[tokio::test(flavor = "multi_thread")]
async fn a_redirect_is_followed_once() {
    let s = Server { throttle: Some(2 * MB), good_for: 9, ..Server::new(24 * MB) };
    let there = s.start().await;
    let l = TcpListener::bind("127.0.0.2:0").await.unwrap();
    let from = l.local_addr().unwrap();
    let sent = Arc::new(AtomicUsize::new(0));
    tokio::spawn({
        let (sent, heads) = (sent.clone(), s.heads.clone());
        async move {
            while let Ok((mut c, _)) = l.accept().await {
                let mut b = [0; 4096];
                while let Ok(n) = c.read(&mut b).await && n > 0 {
                    assert!(String::from_utf8_lossy(&b[..n]).to_lowercase().contains("cookie: a=1"));
                    // A new address is good again.
                    if sent.fetch_add(1, SeqCst) > 0 { heads.lock().unwrap().clear() }
                    let _ = c.write_all(format!("HTTP/1.1 302 Found\r\nLocation: {there}\r\nContent-Length: 0\r\n\r\n").as_bytes()).await;
                }
            }
        }
    });
    let c = Case::new();
    let file = OpenOptions::new().create(true).truncate(false).read(true).write(true).open(&c.path).unwrap();
    let headers = [("Cookie", "a=1"), ("User-Agent", "x")].map(|(k, v)| (k.to_owned(), v.to_owned())).into();
    download::start(c.id, Params { url: format!("http://{from}/file"), headers, connections: 12, state: c.state.clone(), patience: 60 }, file);
    let end = c.end().await;
    assert_eq!(end.phase, Phase::Done, "{:?}", end.error);
    assert!(c.matches(&s.data));
    assert!((2..8).contains(&sent.load(SeqCst)), "{}", sent.load(SeqCst));
    let heads = s.heads.lock().unwrap();
    assert!(heads.iter().all(|h| !h.contains("cookie") && h.contains("user-agent: x")));
}

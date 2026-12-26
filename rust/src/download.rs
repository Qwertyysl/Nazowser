//! Segmented downloader.
//!
//! One connection starts alone and its speed is measured: that is the
//! "normal" speed. Then up to `connections` are opened, and the "boosted"
//! speed is the measured total of all of them. Neither number is estimated.
//!
//! Work is split dynamically: a free connection always takes over half of the
//! largest unfinished segment, so all connections stay busy until the end. One
//! that lags far behind the others has the rest of its segment taken away, or
//! the last few percent would wait for it.

use std::{
    collections::HashMap,
    fs::{self, File},
    io,
    os::unix::fs::FileExt,
    path::{Path, PathBuf},
    sync::{
        Arc, LazyLock, Mutex,
        atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering::Relaxed},
    },
    time::{Duration, Instant},
};

use bytes::BytesMut;
use reqwest::{Response, StatusCode, header as h};
use serde::{Deserialize, Serialize};
use tokio::{sync::Notify, time::{sleep, timeout}};

use crate::net;

const FLUSH: usize = 256 * 1024;
/// Never split a segment into pieces smaller than this.
const MIN_SPLIT: u64 = 512 * 1024;
/// The same where that would take long.
const MIN_SPLIT_SLOW: u64 = 64 * 1024;
const LONG: f64 = 2.;
/// A connection gets this long to show what it can do.
const TRIAL: Duration = Duration::from_secs(4);
/// Silence of one connection while others receive.
const SILENCE: Duration = Duration::from_secs(6);
/// The first connection is measured until its speed is steady, or this long.
const WARMUP: Duration = Duration::from_millis(300);
const LOOK: Duration = Duration::from_millis(200);
const BASELINE: Duration = Duration::from_millis(1500);
const TICK: Duration = Duration::from_millis(250);
const WINDOW: usize = 8;
/// Whole-file restarts for servers that cannot resume.
const RESTARTS: u32 = 3;

#[derive(Clone, Debug, Deserialize)]
pub struct Params {
    pub url: String,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default = "sixteen")]
    pub connections: usize,
    /// Where progress is kept so the download survives a restart.
    pub state: PathBuf,
    /// Keep retrying this many seconds without receiving anything.
    #[serde(default = "two_minutes")]
    pub patience: u64,
}
fn sixteen() -> usize { 16 }
fn two_minutes() -> u64 { 120 }

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Phase { Connecting, Measuring, Running, Paused, Done, Failed }

/// `[start, end)`; bytes up to `pos` are on disk.
#[derive(Clone, Copy, Debug, Serialize, Deserialize)]
struct Segment {
    start: u64,
    pos: u64,
    end: u64,
    #[serde(skip)]
    busy: bool,
    /// Bytes received for it in this session.
    #[serde(skip)]
    got: u64,
    #[serde(skip)]
    since: Option<Instant>,
    /// How often its bytes were taken from a connection that lagged.
    #[serde(skip)]
    taken: u32,
}

impl Segment {
    fn new(start: u64, end: u64) -> Self { Segment { start, pos: start, end, busy: true, got: 0, since: Some(Instant::now()), taken: 0 } }
}

/// What a free connection could do.
enum Pick { Free(usize), Split(usize), Take(usize) }

#[derive(Serialize, Deserialize)]
struct Saved {
    total: u64,
    validator: Option<String>,
    segments: Vec<Segment>,
    #[serde(default)]
    normal: u64,
}

#[derive(Debug, Serialize)]
pub struct Status {
    pub phase: Phase,
    pub total: Option<u64>,
    pub done: u64,
    /// Bytes per second right now, all connections together.
    pub speed: u64,
    /// The part of `speed` one connection would give without the others.
    pub base: u64,
    /// Measured speed of a single connection, 0 until known.
    pub normal: u64,
    /// Best measured speed with several connections, 0 until known.
    pub boosted: u64,
    pub connections: usize,
    /// Connections that failed and were tried again.
    pub retries: usize,
    pub resumable: bool,
    pub segments: Vec<[u64; 3]>,
    pub error: Option<String>,
    /// The failure was the connection's fault, so trying again later may work.
    pub transient: bool,
}

struct Meter {
    samples: Vec<(Instant, u64)>,
    /// `Segment::got` of every segment, at the times of `samples`.
    lanes: Vec<Vec<u64>>,
    /// The most one connection did among the others.
    best: u64,
    normal: u64,
    boosted: u64,
}

impl Meter {
    /// Bytes per second of each segment lately; `None` for one too new to tell.
    fn rates(&self) -> Vec<Option<f64>> {
        let (Some(a), Some(b)) = (self.lanes.first(), self.lanes.last()) else { return vec![] };
        let secs = (self.samples[self.samples.len() - 1].0 - self.samples[0].0).as_secs_f64();
        b.iter().enumerate().map(|(i, n)| a.get(i).filter(|_| secs >= 1.).map(|a| (n - a) as f64 / secs)).collect()
    }

    /// What one connection alone would give right now. The fastest one shows
    /// it when the server limits each connection; when the line itself is the
    /// limit they only share it, which the speed measured at the start tells.
    fn base(&self, speed: u64) -> u64 {
        let (Some(a), Some(b)) = (self.lanes.first(), self.lanes.last()) else { return speed };
        let secs = (self.samples[self.samples.len() - 1].0 - self.samples[0].0).as_secs_f64();
        if secs < 0.1 { return speed }
        let fastest = b.iter().enumerate().map(|(i, n)| n - a.get(i).unwrap_or(&0)).max().unwrap_or(0) as f64 / secs;
        let share = if self.boosted > 0 { speed as f64 * self.normal as f64 / self.boosted as f64 } else { 0. };
        (fastest.max(share) as u64).min(speed)
    }
}

pub struct Job {
    params: Params,
    file: Arc<File>,
    phase: Mutex<Phase>,
    error: Mutex<Option<String>>,
    segments: Mutex<Vec<Segment>>,
    /// `u64::MAX` while the server has not told us.
    total: AtomicU64,
    resumable: AtomicBool,
    validator: Mutex<Option<String>>,
    /// Where the address led, so that not every connection is sent around.
    direct: Mutex<Option<reqwest::Url>>,
    /// Bytes received in this session, for the speed meter only.
    received: AtomicU64,
    active: AtomicUsize,
    /// Lowered when the server refuses more connections.
    limit: AtomicUsize,
    retries: AtomicUsize,
    transient: AtomicBool,
    /// When data last arrived.
    alive: Mutex<Instant>,
    stop: AtomicBool,
    wake: Notify,
    meter: Mutex<Meter>,
}

static JOBS: LazyLock<Mutex<HashMap<i64, Arc<Job>>>> = LazyLock::new(Default::default);

enum Fail {
    /// Worth another attempt on a fresh connection.
    Retry(String),
    /// The server will not serve this many connections.
    Refused(String),
    Fatal(String),
}

impl From<reqwest::Error> for Fail {
    fn from(e: reqwest::Error) -> Self {
        let mut msg = e.to_string();
        let mut src = std::error::Error::source(&e);
        while let Some(s) = src { msg = s.to_string(); src = s.source(); }
        Fail::Retry(msg)
    }
}

pub fn start(id: i64, params: Params, file: File) {
    let saved = fs::read(&params.state).ok().and_then(|b| serde_json::from_slice::<Saved>(&b).ok());
    let job = Arc::new(Job {
        file: Arc::new(file),
        phase: Mutex::new(Phase::Connecting),
        error: Mutex::default(),
        total: AtomicU64::new(saved.as_ref().map_or(u64::MAX, |s| s.total)),
        resumable: AtomicBool::new(saved.is_some()),
        validator: Mutex::new(saved.as_ref().and_then(|s| s.validator.clone())),
        direct: Mutex::default(),
        meter: Mutex::new(Meter { samples: vec![], lanes: vec![], best: 0, normal: saved.as_ref().map_or(0, |s| s.normal), boosted: 0 }),
        segments: Mutex::new(saved.map(|s| s.segments).unwrap_or_default()),
        received: AtomicU64::new(0),
        active: AtomicUsize::new(0),
        limit: AtomicUsize::new(params.connections.clamp(1, 16)),
        retries: AtomicUsize::new(0),
        transient: AtomicBool::new(false),
        alive: Mutex::new(Instant::now()),
        stop: AtomicBool::new(false),
        wake: Notify::new(),
        params,
    });
    if let Some(old) = JOBS.lock().unwrap().insert(id, job.clone()) { old.halt() }
    net::rt().spawn(job.run());
}

/// Stops the transfer but keeps what is needed to resume.
pub fn pause(id: i64) {
    if let Some(j) = JOBS.lock().unwrap().get(&id) { j.halt() }
}

/// The network changed: drop dead sockets and retry now instead of waiting
/// for timeouts.
pub fn nudge() {
    for j in JOBS.lock().unwrap().values() {
        // Without range support a new connection would mean starting over.
        if j.resumable.load(Relaxed) { j.wake.notify_waiters() }
    }
}

/// Forgets a job; the caller owns the file and deletes it if needed.
pub fn remove(id: i64) {
    if let Some(j) = JOBS.lock().unwrap().remove(&id) {
        j.halt();
        let _ = fs::remove_file(&j.params.state);
    }
}

pub fn status(id: i64) -> Option<Status> { JOBS.lock().unwrap().get(&id).map(|j| j.status()) }

impl Job {
    fn halt(&self) {
        self.stop.store(true, Relaxed);
        self.wake.notify_waiters();
    }

    /// Nothing has arrived for longer than we are willing to wait.
    fn exhausted(&self) -> bool {
        self.transient.store(true, Relaxed);
        let out = self.alive.lock().unwrap().elapsed().as_secs() >= self.params.patience;
        if !out { self.transient.store(false, Relaxed) }
        out
    }

    fn stopped(&self) -> bool { self.stop.load(Relaxed) }

    fn known_total(&self) -> Option<u64> { Some(self.total.load(Relaxed)).filter(|t| *t != u64::MAX) }

    fn done(&self) -> u64 { self.segments.lock().unwrap().iter().map(|s| s.pos - s.start).sum() }

    fn status(&self) -> Status {
        let m = self.meter.lock().unwrap();
        let phase = *self.phase.lock().unwrap();
        let live = matches!(phase, Phase::Measuring | Phase::Running);
        let speed = if live { rate(&m.samples) } else { 0 };
        Status {
            phase,
            total: self.known_total(),
            done: self.done(),
            speed,
            base: m.base(speed),
            normal: m.normal,
            boosted: m.boosted,
            connections: if live { self.active.load(Relaxed) } else { 0 },
            retries: self.retries.load(Relaxed),
            resumable: self.resumable.load(Relaxed),
            segments: self.segments.lock().unwrap().iter().filter(|s| s.end != u64::MAX)
                .map(|s| [s.start, s.pos, s.end]).collect(),
            error: self.error.lock().unwrap().clone(),
            transient: self.transient.load(Relaxed),
        }
    }

    fn save(&self) {
        let (Some(total), true) = (self.known_total(), self.resumable.load(Relaxed)) else { return };
        // Before the segments are locked: `status` takes the two in this order.
        let normal = self.meter.lock().unwrap().normal;
        let saved = Saved {
            total,
            validator: self.validator.lock().unwrap().clone(),
            segments: self.segments.lock().unwrap().clone(),
            normal,
        };
        if let Ok(json) = serde_json::to_vec(&saved) { let _ = write_atomic(&self.params.state, &json); }
    }

    fn finish(&self, phase: Phase, error: Option<String>) {
        *self.error.lock().unwrap() = error;
        *self.phase.lock().unwrap() = phase;
    }

    async fn run(self: Arc<Self>) {
        let result = self.clone().transfer().await;
        let _ = tokio::task::spawn_blocking({ let f = self.file.clone(); move || f.sync_all() }).await;
        self.save();
        match result {
            _ if self.stopped() => self.finish(Phase::Paused, None),
            Ok(()) => { let _ = fs::remove_file(&self.params.state); self.finish(Phase::Done, None) }
            Err(e) => self.finish(Phase::Failed, Some(e)),
        }
    }

    async fn transfer(self: Arc<Self>) -> Result<(), String> {
        let first = self.open_first().await?;
        if self.stopped() { return Ok(()) }
        *self.phase.lock().unwrap() = Phase::Measuring;

        let ticker = tokio::spawn(self.clone().measure());
        let result = if self.resumable.load(Relaxed) { self.clone().segmented(first).await }
            else { self.sequential(first).await };
        ticker.abort();
        result?;

        if !self.stopped() && let Some(total) = self.known_total() {
            let done = self.done();
            if done != total { return Err(format!("incomplete: {done} of {total} bytes")) }
        }
        Ok(())
    }

    /// Opens the first connection, which also tells us size and range support.
    /// Returns the response together with the segment it feeds.
    async fn open_first(&self) -> Result<(Response, usize), String> {
        let mut failures = 0;
        loop {
            if self.stopped() { return Err("stopped".into()) }
            match self.try_first().await {
                Ok(r) => return Ok(r),
                Err(Fail::Fatal(e)) => return Err(e),
                Err(Fail::Retry(e) | Fail::Refused(e)) => {
                    failures += 1;
                    if self.exhausted() { return Err(e) }
                    self.pause_for(failures).await;
                }
            }
        }
    }

    async fn try_first(&self) -> Result<(Response, usize), Fail> {
        let resume = self.segments.lock().unwrap().iter().position(|s| s.pos < s.end);
        let (index, from) = match resume {
            Some(i) => (i, self.segments.lock().unwrap()[i].pos),
            None => (0, 0),
        };
        let r = self.request(from, None).await?;
        match r.status() {
            StatusCode::PARTIAL_CONTENT => {
                let (start, total) = content_range(&r).ok_or_else(|| Fail::Fatal("bad Content-Range".into()))?;
                if start != from { return Err(Fail::Fatal("server sent the wrong range".into())) }
                if self.known_total().is_some_and(|t| t != total) {
                    // The file changed on the server: start over.
                    self.forget();
                    return Err(Fail::Retry("file changed on the server".into()));
                }
                if resume.is_none() {
                    self.total.store(total, Relaxed);
                    self.resumable.store(true, Relaxed);
                    *self.validator.lock().unwrap() = validator(&r);
                    *self.segments.lock().unwrap() = vec![Segment::new(0, total)];
                    let _ = self.file.set_len(total);
                } else {
                    let mut segs = self.segments.lock().unwrap();
                    segs[index].busy = true;
                    segs[index].since = Some(Instant::now());
                }
                *self.direct.lock().unwrap() = Some(r.url().clone());
                Ok((r, index))
            }
            // Range ignored, or `If-Range` says the file changed.
            s if s.is_success() => {
                self.forget();
                let len = r.content_length();
                self.total.store(len.unwrap_or(u64::MAX), Relaxed);
                *self.segments.lock().unwrap() = vec![Segment::new(0, len.unwrap_or(u64::MAX))];
                let _ = self.file.set_len(0);
                Ok((r, 0))
            }
            // An empty file has no byte 0 to ask for.
            StatusCode::RANGE_NOT_SATISFIABLE if from == 0 && r.headers().get(h::CONTENT_RANGE).is_some_and(|v| v == "bytes */0") => {
                self.total.store(0, Relaxed);
                *self.segments.lock().unwrap() = vec![Segment::new(0, 0)];
                Ok((r, 0))
            }
            s if s.is_server_error() || s == StatusCode::TOO_MANY_REQUESTS => Err(Fail::Retry(format!("server answered {s}"))),
            s => Err(Fail::Fatal(format!("server answered {s}"))),
        }
    }

    fn forget(&self) {
        self.segments.lock().unwrap().clear();
        self.total.store(u64::MAX, Relaxed);
        self.resumable.store(false, Relaxed);
        *self.validator.lock().unwrap() = None;
        *self.direct.lock().unwrap() = None;
        self.meter.lock().unwrap().normal = 0;
        let _ = fs::remove_file(&self.params.state);
    }

    async fn request(&self, from: u64, to: Option<u64>) -> Result<Response, Fail> {
        let direct = self.direct.lock().unwrap().clone();
        // What is meant for the first host is not for another one.
        let away = direct.as_ref().is_some_and(|d| reqwest::Url::parse(&self.params.url).is_ok_and(|u| u.origin() != d.origin()));
        let mut r = match direct { Some(u) => net::download_client().get(u), None => net::download_client().get(&self.params.url) };
        for (k, v) in &self.params.headers {
            if away && ["cookie", "authorization"].iter().any(|s| k.eq_ignore_ascii_case(s)) { continue }
            r = r.header(k, v);
        }
        r = r.header(h::ACCEPT_ENCODING, "identity").header(h::RANGE, match to {
            Some(to) => format!("bytes={from}-{}", to - 1),
            None => format!("bytes={from}-"),
        });
        if let Some(v) = &*self.validator.lock().unwrap() { r = r.header(h::IF_RANGE, v) }
        tokio::select! {
            r = r.send() => Ok(r?),
            _ = self.wake.notified() => Err(Fail::Retry("stopped".into())),
        }
    }

    /// No range support: a failure means starting over.
    async fn sequential(&self, mut first: (Response, usize)) -> Result<(), String> {
        for attempt in 1.. {
            let r = self.single(first).await.and_then(|()| match self.known_total() {
                Some(t) if !self.stopped() && self.done() != t => Err("connection closed early".into()),
                _ => Ok(()),
            });
            match r {
                Err(e) if attempt > RESTARTS => { self.transient.store(true, Relaxed); return Err(e) }
                Err(_) if !self.stopped() => self.pause_for(attempt).await,
                r => return r,
            }
            first = self.open_first().await?;
        }
        unreachable!()
    }

    async fn single(&self, (response, _): (Response, usize)) -> Result<(), String> {
        self.active.store(1, Relaxed);
        let r = self.receive(response, 0).await;
        self.active.store(0, Relaxed);
        match r {
            Ok(()) => {
                let mut s = self.segments.lock().unwrap();
                if s[0].end == u64::MAX {
                    s[0].end = s[0].pos;
                    self.total.store(s[0].pos, Relaxed);
                }
                Ok(())
            }
            Err(Fail::Retry(e) | Fail::Refused(e) | Fail::Fatal(e)) => Err(e),
        }
    }

    async fn segmented(self: Arc<Self>, first: (Response, usize)) -> Result<(), String> {
        let mut workers = tokio::task::JoinSet::new();
        workers.spawn(self.clone().worker(Some(first)));

        // Let the first connection run alone so "normal" is a real number: until
        // two looks in a row agree. One that still gains speed is looked at longer.
        let measured = async {
            // Known from before the pause.
            if self.meter.lock().unwrap().normal > 0 { return }
            let began = Instant::now();
            sleep(WARMUP).await;
            let mut looks: Vec<(Instant, u64)> = vec![(Instant::now(), self.received.load(Relaxed))];
            loop {
                sleep(LOOK).await;
                looks.push((Instant::now(), self.received.load(Relaxed)));
                let n = looks.len();
                let steady = n > 2 && {
                    let (a, b) = (rate(&looks[n - 3..n - 1]) as f64, rate(&looks[n - 2..]) as f64);
                    a > 0. && (a - b).abs() < 0.15 * a
                };
                if steady || began.elapsed() >= BASELINE {
                    let from = if steady { n - 3 } else { 1 };
                    self.meter.lock().unwrap().normal = rate(&looks[from..]);
                    return;
                }
            }
        };
        let mut last = Ok(());
        tokio::select! {
            _ = measured => {}
            r = workers.join_next() => {
                // Finished before the measurement did; too small to boost.
                if let Some(Ok(r)) = r { last = r }
            }
        }
        *self.phase.lock().unwrap() = Phase::Running;

        let mut lost = 0u32;
        loop {
            while !self.stopped() && !self.transient.load(Relaxed) && workers.len() < self.limit.load(Relaxed) && self.has_work() {
                workers.spawn(self.clone().worker(None));
            }
            let ended = tokio::select! {
                r = workers.join_next() => r,
                // Meanwhile one may have fallen behind.
                () = sleep(TICK * 2), if workers.len() < self.limit.load(Relaxed) => continue,
            };
            match ended {
                Some(Ok(Ok(()))) => {}
                Some(Ok(Err(e))) => {
                    lost += 1;
                    last = Err(e);
                    // A worker only gives up when its error is permanent or
                    // our patience has run out; the others may be fine.
                    if workers.is_empty() && (lost > 16 || self.transient.load(Relaxed)) { return last }
                    self.pause_for(1).await;
                }
                Some(Err(e)) => return Err(e.to_string()),
                None => break,
            }
        }
        if self.stopped() || !self.has_work() { Ok(()) } else { last }
    }

    fn has_work(&self) -> bool {
        let (rates, best) = self.pace();
        pick(&self.segments.lock().unwrap(), &rates, best).is_some()
    }

    fn pace(&self) -> (Vec<Option<f64>>, u64) {
        let m = self.meter.lock().unwrap();
        (m.rates(), m.best)
    }

    /// Takes an abandoned segment, what a lagging connection still has to
    /// fetch, or half of the largest busy segment.
    fn claim(&self) -> Option<usize> {
        let (rates, best) = self.pace();
        let mut segs = self.segments.lock().unwrap();
        let (i, from, taken) = match pick(&segs, &rates, best)? {
            Pick::Free(i) => {
                segs[i].busy = true;
                segs[i].since = Some(Instant::now());
                return Some(i);
            }
            Pick::Split(i) => (i, segs[i].end - (segs[i].end - segs[i].pos) / 2, 0),
            Pick::Take(i) => (i, segs[i].pos, segs[i].taken + 1),
        };
        let end = segs[i].end;
        // Its connection notices, see `watch`.
        segs[i].end = from;
        segs.push(Segment { taken, ..Segment::new(from, end) });
        Some(segs.len() - 1)
    }

    /// Returns when connection `index` should no longer be waited for.
    async fn watch(&self, index: usize) -> Result<(), Fail> {
        let mut got = (0, Instant::now());
        loop {
            sleep(TICK).await;
            if !self.resumable.load(Relaxed) { continue }
            let s = self.segments.lock().unwrap()[index];
            if s.pos >= s.end { return Ok(()) }
            if s.got != got.0 { got = (s.got, Instant::now()) }
            if got.1.elapsed() > SILENCE && self.alive.lock().unwrap().elapsed() < SILENCE / 3 {
                return Err(Fail::Retry("the connection went silent".into()));
            }
        }
    }

    async fn worker(self: Arc<Self>, mut first: Option<(Response, usize)>) -> Result<(), String> {
        self.active.fetch_add(1, Relaxed);
        let r = self.work(&mut first).await;
        self.active.fetch_sub(1, Relaxed);
        r
    }

    async fn work(&self, first: &mut Option<(Response, usize)>) -> Result<(), String> {
        let mut current = first.take().map(|(r, i)| (Some(r), i));
        loop {
            let (mut response, index) = match current.take() {
                Some(c) => c,
                None => match self.claim() { Some(i) => (None, i), None => return Ok(()) },
            };
            let mut failures = 0;
            loop {
                if self.stopped() { self.release(index); return Ok(()) }
                let before = self.segments.lock().unwrap()[index].pos;
                let r = async {
                    match response.take() {
                        Some(r) => self.receive(r, index).await,
                        None => self.fetch(index).await,
                    }
                };
                let r = tokio::select! { r = r => r, r = self.watch(index) => r };
                let seg = self.segments.lock().unwrap()[index];
                match r {
                    Ok(()) if seg.pos >= seg.end => break,
                    Ok(()) => failures += 1, // closed early
                    Err(Fail::Refused(_)) if self.active.load(Relaxed) > 1 => {
                        // Give the segment back and carry on with fewer.
                        let n = self.active.load(Relaxed) - 1;
                        self.limit.fetch_min(n.max(1), Relaxed);
                        self.release(index);
                        return Ok(());
                    }
                    Err(Fail::Fatal(e)) => { self.release(index); return Err(e) }
                    Err(Fail::Retry(e) | Fail::Refused(e)) => {
                        failures += 1;
                        if self.exhausted() { self.release(index); return Err(e) }
                    }
                }
                if seg.pos > before { failures = failures.min(1) }
                self.pause_for(failures).await;
            }
        }
    }

    fn release(&self, index: usize) { self.segments.lock().unwrap()[index].busy = false }

    /// Exponential backoff that a pause can interrupt.
    async fn pause_for(&self, failures: u32) {
        if self.stopped() { return }
        self.retries.fetch_add(1, Relaxed);
        let _ = timeout(Duration::from_millis(250 << failures.min(4)), self.wake.notified()).await;
    }

    async fn fetch(&self, index: usize) -> Result<(), Fail> {
        let Segment { pos, end, .. } = self.segments.lock().unwrap()[index];
        let r = self.request(pos, Some(end)).await.inspect_err(|_| *self.direct.lock().unwrap() = None)?;
        // Such addresses are often good for some minutes only; ask for a new one.
        if !matches!(r.status(), StatusCode::PARTIAL_CONTENT | StatusCode::TOO_MANY_REQUESTS | StatusCode::SERVICE_UNAVAILABLE)
            && self.direct.lock().unwrap().take().is_some_and(|d| d.as_str() != self.params.url)
        {
            return Err(Fail::Retry(format!("server answered {}", r.status())));
        }
        match r.status() {
            StatusCode::PARTIAL_CONTENT => match content_range(&r) {
                Some((start, total)) if start == pos && Some(total) == self.known_total() => {
                    *self.direct.lock().unwrap() = Some(r.url().clone());
                    self.receive(r, index).await
                }
                _ => Err(Fail::Fatal("server sent the wrong range".into())),
            },
            // A full answer means the file changed; mixing versions would corrupt it.
            StatusCode::OK => Err(Fail::Fatal("file changed on the server".into())),
            s @ (StatusCode::TOO_MANY_REQUESTS | StatusCode::SERVICE_UNAVAILABLE | StatusCode::FORBIDDEN) =>
                Err(Fail::Refused(format!("server answered {s}"))),
            s if s.is_server_error() => Err(Fail::Retry(format!("server answered {s}"))),
            s => Err(Fail::Fatal(format!("server answered {s}"))),
        }
    }

    /// Streams a response into a segment until its (possibly shrinking) end.
    async fn receive(&self, mut r: Response, index: usize) -> Result<(), Fail> {
        let mut buf = BytesMut::with_capacity(FLUSH);
        loop {
            let chunk = tokio::select! {
                c = r.chunk() => c,
                _ = self.wake.notified() => Ok(None),
            };
            let (ended, err) = match chunk {
                Ok(Some(c)) => {
                    self.received.fetch_add(c.len() as u64, Relaxed);
                    self.segments.lock().unwrap()[index].got += c.len() as u64;
                    *self.alive.lock().unwrap() = Instant::now();
                    buf.extend_from_slice(&c);
                    (false, None)
                }
                Ok(None) => (true, None),
                Err(e) => (true, Some(Fail::from(e))),
            };
            if buf.len() >= FLUSH || (ended && !buf.is_empty()) || self.reaches_end(index, buf.len()) {
                if self.flush(&mut buf, index).await? { return Ok(()) }
            }
            if let Some(e) = err { return Err(e) }
            if ended || self.stopped() {
                self.flush(&mut buf, index).await?;
                return Ok(());
            }
        }
    }

    fn reaches_end(&self, index: usize, buffered: usize) -> bool {
        let s = self.segments.lock().unwrap()[index];
        s.end - s.pos <= buffered as u64
    }

    /// Writes the buffer; returns true once the segment is complete.
    async fn flush(&self, buf: &mut BytesMut, index: usize) -> Result<bool, Fail> {
        let (pos, room) = {
            let s = self.segments.lock().unwrap()[index];
            (s.pos, s.end - s.pos)
        };
        let n = room.min(buf.len() as u64) as usize;
        let data = buf.split_to(n).freeze();
        buf.clear();
        let file = self.file.clone();
        tokio::task::spawn_blocking(move || file.write_all_at(&data, pos)).await
            .map_err(|e| Fail::Fatal(e.to_string()))?
            .map_err(|e| Fail::Fatal(format!("cannot write file: {e}")))?;
        let mut segs = self.segments.lock().unwrap();
        // The tail may have been handed to another connection meanwhile. Both
        // write identical bytes there; count them only once.
        let s = &mut segs[index];
        s.pos = (pos + n as u64).min(s.end);
        Ok(s.pos >= s.end)
    }

    async fn measure(self: Arc<Self>) {
        let mut ticks = 0u32;
        for tick in 1u32.. {
            {
                let lanes = self.segments.lock().unwrap().iter().map(|s| s.got).collect();
                let mut m = self.meter.lock().unwrap();
                m.samples.push((Instant::now(), self.received.load(Relaxed)));
                m.lanes.push(lanes);
                if m.samples.len() > WINDOW + 1 { m.samples.remove(0); m.lanes.remove(0); }
                // Only samples taken entirely with several connections count,
                // and at least a second of them.
                if *self.phase.lock().unwrap() == Phase::Running && self.active.load(Relaxed) > 1 {
                    ticks += 1;
                    if ticks > 4 {
                        let from = m.samples.len().saturating_sub(ticks as usize);
                        m.boosted = m.boosted.max(rate(&m.samples[from..]));
                        let best = m.rates().into_iter().flatten().fold(0., f64::max) as u64;
                        m.best = m.best.max(best);
                        // One measured before a pause may be of another network.
                        // Alone, a connection is no slower than among others.
                        m.normal = m.normal.max(best).min(m.boosted.max(best));
                    }
                }
            }
            if tick % 8 == 0 { self.save() }
            sleep(TICK).await;
        }
    }
}

fn pick(segs: &[Segment], rates: &[Option<f64>], best: u64) -> Option<Pick> {
    if let Some(i) = segs.iter().position(|s| !s.busy && s.pos < s.end) { return Some(Pick::Free(i)) }
    let left = |s: &Segment| s.end - s.pos;
    let slow = |i: usize| rates.get(i).copied().flatten().filter(|r| left(&segs[i]) as f64 > r * LONG);
    // Longer each time, as it may be the line after all.
    let lags = |i: usize| segs[i].since.is_some_and(|t| t.elapsed() > TRIAL * (1 << segs[i].taken.min(5))) && slow(i).is_some_and(|r| r * 4. < best as f64);
    if let Some(i) = (0..segs.len()).filter(|i| left(&segs[*i]) > 0 && lags(*i)).max_by_key(|i| left(&segs[*i])) { return Some(Pick::Take(i)) }
    let i = (0..segs.len()).max_by_key(|i| left(&segs[*i]))?;
    (left(&segs[i]) >= 2 * if slow(i).is_some() { MIN_SPLIT_SLOW } else { MIN_SPLIT }).then_some(Pick::Split(i))
}

fn rate(samples: &[(Instant, u64)]) -> u64 {
    let (Some(a), Some(b)) = (samples.first(), samples.last()) else { return 0 };
    let secs = (b.0 - a.0).as_secs_f64();
    if secs < 0.1 { 0 } else { ((b.1 - a.1) as f64 / secs) as u64 }
}

/// `bytes 0-99/1234` -> `(0, 1234)`
fn content_range(r: &Response) -> Option<(u64, u64)> { parse_range(r.headers().get(h::CONTENT_RANGE)?.to_str().ok()?) }

fn parse_range(v: &str) -> Option<(u64, u64)> {
    let (range, total) = v.strip_prefix("bytes ")?.split_once('/')?;
    Some((range.split_once('-')?.0.trim().parse().ok()?, total.trim().parse().ok()?))
}

/// A strong ETag, else Last-Modified. Weak ETags are not valid in If-Range.
fn validator(r: &Response) -> Option<String> {
    let get = |n: h::HeaderName| Some(r.headers().get(n)?.to_str().ok()?.to_owned());
    get(h::ETAG).filter(|e| !e.starts_with("W/")).or_else(|| get(h::LAST_MODIFIED))
}

fn write_atomic(path: &Path, data: &[u8]) -> io::Result<()> {
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, data)?;
    fs::rename(tmp, path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_shared_line_gives_the_booster_no_credit() {
        let t = Instant::now();
        let m = Meter { samples: vec![(t, 0), (t + Duration::from_secs(1), 400)], lanes: vec![vec![0; 4], vec![100; 4]], best: 0, normal: 390, boosted: 400 };
        assert_eq!(m.base(400), 390);
        // Each connection is held to 100, so three quarters are extra.
        assert_eq!(Meter { normal: 100, ..m }.base(400), 100);
    }

    #[test]
    fn ranges() {
        assert_eq!(parse_range("bytes 5-9/10"), Some((5, 10)));
        assert_eq!(parse_range("bytes 5-9/*"), None);
    }
}

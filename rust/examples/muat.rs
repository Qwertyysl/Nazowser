//! How long downloads take from a server on this machine that behaves like
//! one far away: `cargo run --profile host --example muat`
//!
//! A connection takes 180 ms to be ready (three round trips of 60 ms), an
//! answer 60 ms, and each connection is held to a speed of its own.

use std::{fs::{self, OpenOptions}, sync::{Arc, atomic::{AtomicUsize, Ordering::SeqCst}}, time::{Duration, Instant}};

use nazocore::{download::{self, Params, Phase}, net};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream}, time::{sleep, sleep_until}};

const MB: usize = 1024 * 1024;
const TRIP: Duration = Duration::from_millis(60);

#[derive(Clone, Default)]
struct Far {
    size: usize,
    /// Bytes per second of one connection.
    rate: usize,
    /// The connection with this number is held to 40 KB a second.
    slow: Option<usize>,
    /// This one goes silent after a megabyte.
    dead: Option<usize>,
    /// The address leads to another host.
    moved: bool,
    count: Arc<AtomicUsize>,
}

impl Far {
    async fn start(self) -> String {
        let l = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let at = l.local_addr().unwrap();
        let (moved, count) = (self.moved, self.count.clone());
        tokio::spawn(async move {
            while let Ok((c, _)) = l.accept().await {
                let (far, n) = (self.clone(), self.count.fetch_add(1, SeqCst) + 1);
                tokio::spawn(async move { let _ = far.serve(c, n).await; });
            }
        });
        if !moved { return format!("http://{at}/file") }
        let l = TcpListener::bind("127.0.0.2:0").await.unwrap();
        let from = l.local_addr().unwrap();
        tokio::spawn(async move {
            while let Ok((mut c, _)) = l.accept().await {
                count.fetch_add(1, SeqCst);
                tokio::spawn(async move {
                    sleep(TRIP * 3).await;
                    let mut b = [0; 4096];
                    while c.read(&mut b).await.is_ok_and(|n| n > 0) {
                        sleep(TRIP).await;
                        let _ = c.write_all(format!("HTTP/1.1 302 Found\r\nLocation: http://{at}/file\r\nContent-Length: 0\r\n\r\n").as_bytes()).await;
                    }
                });
            }
        });
        format!("http://{from}/file")
    }

    async fn serve(self, mut c: TcpStream, n: usize) -> std::io::Result<()> {
        let _ = socket2::SockRef::from(&c).set_send_buffer_size(256 * 1024);
        sleep(TRIP * 3).await;
        let rate = if self.slow == Some(n) { 40 * 1024 } else { self.rate };
        let block = vec![7u8; 16 * 1024];
        loop {
            let mut head = Vec::new();
            while !head.ends_with(b"\r\n\r\n") { if c.read_buf(&mut head).await? == 0 { return Ok(()) } }
            sleep(TRIP).await;
            let head = String::from_utf8(head).unwrap().to_lowercase();
            let (from, to) = head.split_once("range: bytes=").unwrap().1.split_once("\r\n").unwrap().0.split_once('-').unwrap();
            let from: usize = from.parse().unwrap();
            let to = to.parse().map_or(self.size, |t: usize| t + 1);
            c.write_all(format!("HTTP/1.1 206 Partial\r\nContent-Range: bytes {from}-{}/{}\r\nETag: \"a\"\r\nContent-Length: {}\r\n\r\n", to - 1, self.size, to - from).as_bytes()).await?;
            let (start, mut sent) = (tokio::time::Instant::now(), 0);
            while sent < to - from {
                if self.dead == Some(n) && sent >= MB { sleep(Duration::from_secs(600)).await }
                let k = block.len().min(to - from - sent);
                c.write_all(&block[..k]).await?;
                sent += k;
                sleep_until(start + Duration::from_secs_f64(sent as f64 / rate as f64)).await;
            }
        }
    }
}

async fn finish(id: i64) -> download::Status {
    loop {
        let s = download::status(id).unwrap();
        if matches!(s.phase, Phase::Done | Phase::Failed | Phase::Paused) { return s }
        sleep(Duration::from_millis(5)).await;
    }
}

async fn run(id: i64, name: &str, far: Far, resume: bool) -> String {
    let (count, size, rate) = (far.count.clone(), far.size, far.rate);
    let url = far.start().await;
    let base = std::env::temp_dir().join(format!("nazo-muat-{}-{id}", std::process::id()));
    let begin = || {
        let file = OpenOptions::new().create(true).truncate(false).read(true).write(true).open(&base).unwrap();
        download::start(id, Params { url: url.clone(), headers: Default::default(), connections: 16, state: base.with_extension("json"), patience: 60 }, file);
    };
    let mut t = Instant::now();
    begin();
    if resume {
        while download::status(id).unwrap().done < size as u64 / 2 { sleep(Duration::from_millis(5)).await }
        download::pause(id);
        finish(id).await;
        count.store(0, SeqCst);
        t = Instant::now();
        begin();
    }
    let s = finish(id).await;
    let took = t.elapsed().as_secs_f64();
    assert_eq!(s.phase, Phase::Done, "{:?}", s.error);
    let data = fs::read(&base).unwrap();
    assert!(data.len() == size && data.iter().all(|b| *b == 7), "{name}: wrong bytes");
    let _ = fs::remove_file(&base);
    format!("{name:<44} {took:6.2} s  {:3} connections  one alone {:.2} of {:.2} MB/s", count.load(SeqCst), s.normal as f64 / MB as f64, rate as f64 / MB as f64)
}

fn main() {
    let far = |mb: usize, rate: f64| Far { size: mb * MB, rate: (rate * MB as f64) as usize, ..Default::default() };
    let cases = [
        ("small: 10 MB, 1 MB/s each", far(10, 1.), false),
        ("middling: 64 MB, 2 MB/s each", far(64, 2.), false),
        ("large: 400 MB, 4 MB/s each", far(400, 4.), false),
        ("64 MB, one connection crawls", Far { slow: Some(5), ..far(64, 2.) }, false),
        ("64 MB, one connection goes silent", Far { dead: Some(5), ..far(64, 2.) }, false),
        ("64 MB behind a redirect", Far { moved: true, ..far(64, 2.) }, false),
        ("the second half of 64 MB, after a pause", far(64, 2.), true),
    ];
    net::rt().block_on(async {
        // Side by side; they mostly wait.
        let all: Vec<_> = cases.into_iter().enumerate().map(|(i, (name, far, resume))| tokio::spawn(run(i as i64, name, far, resume))).collect();
        for a in all { println!("{}", a.await.unwrap()) }
    });
}

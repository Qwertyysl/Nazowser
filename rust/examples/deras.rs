//! How much this machine can move, as fast as it goes: through the proxy, and
//! as an encrypted download. `cargo run --release --example deras`

use std::{fs::OpenOptions, sync::Arc, time::{Duration, Instant}};

use nazocore::{download::{self, Params, Phase}, net, proxy};
use rustls::pki_types::{PrivateKeyDer, pem::PemObject};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream}, time::sleep};

const SIZE: usize = 1 << 30;

/// Processor seconds of the threads that do the app's part.
fn busy() -> f64 {
    std::fs::read_dir("/proc/self/task").unwrap().flatten().filter_map(|t| {
        let stat = std::fs::read_to_string(t.path().join("stat")).ok()?;
        let (name, rest) = stat.rsplit_once(')')?;
        let f: Vec<&str> = rest.split_whitespace().collect();
        name.ends_with("(nazo-io").then(|| (f[11].parse::<f64>().unwrap() + f[12].parse::<f64>().unwrap()) / 100.)
    }).sum()
}

fn main() {
    // The server lives on threads of its own, so that they are not counted.
    let far = tokio::runtime::Builder::new_multi_thread().worker_threads(2).thread_name("server").enable_all().build().unwrap();
    let cert = rcgen::generate_simple_self_signed(["localhost".to_owned()]).unwrap();
    let ca = std::env::temp_dir().join(format!("nazo-deras-{}.pem", std::process::id()));
    std::fs::write(&ca, cert.cert.pem()).unwrap();
    // SAFETY: no other thread reads the environment yet.
    unsafe { std::env::set_var("NAZO_DEV_CA", &ca) };
    let key = PrivateKeyDer::from_pem_slice(cert.signing_key.serialize_pem().as_bytes()).unwrap();
    #[allow(deprecated)]
    let config = rustls::ServerConfig::builder_with_provider(Arc::new(rustls::crypto::ring::default_provider()))
        .with_safe_default_protocol_versions().unwrap().with_no_client_auth().with_single_cert(vec![cert.cert.der().clone()], key).unwrap();
    let tls = tokio_rustls::TlsAcceptor::from(Arc::new(config));
    let (plain, secure) = far.block_on(async { (TcpListener::bind("127.0.0.1:0").await.unwrap(), TcpListener::bind("127.0.0.1:0").await.unwrap()) });
    let (p, q) = (plain.local_addr().unwrap().port(), secure.local_addr().unwrap().port());
    far.spawn(async move {
        while let Ok((mut c, _)) = plain.accept().await {
            tokio::spawn(async move { let b = vec![7u8; 1 << 20]; for _ in 0..SIZE >> 20 { if c.write_all(&b).await.is_err() { return } } });
        }
    });
    far.spawn(async move {
        while let Ok((c, _)) = secure.accept().await {
            let tls = tls.clone();
            tokio::spawn(async move {
                let Ok(mut c) = tls.accept(c).await else { return };
                let b = vec![7u8; 1 << 20];
                loop {
                    let mut head = Vec::new();
                    while !head.ends_with(b"\r\n\r\n") { if !c.read_buf(&mut head).await.is_ok_and(|n| n > 0) { return } }
                    let head = String::from_utf8(head).unwrap().to_lowercase();
                    let (from, to) = head.split_once("range: bytes=").unwrap().1.split_once("\r\n").unwrap().0.split_once('-').unwrap();
                    let from: usize = from.parse().unwrap();
                    let to = to.parse().map_or(SIZE, |t: usize| t + 1);
                    let _ = c.write_all(format!("HTTP/1.1 206 P\r\nContent-Range: bytes {from}-{}/{SIZE}\r\nContent-Length: {}\r\n\r\n", to - 1, to - from).as_bytes()).await;
                    let mut left = to - from;
                    while left > 0 { let k = left.min(b.len()); if c.write_all(&b[..k]).await.is_err() { return } left -= k }
                }
            });
        }
    });

    for _ in 0..3 {
        let (cpu, t) = (busy(), Instant::now());
        let port = net::rt().block_on(proxy::start()).unwrap();
        far.block_on(async {
            let mut c = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
            c.write_all(format!("CONNECT 127.0.0.1:{p} HTTP/1.1\r\n\r\n").as_bytes()).await.unwrap();
            let (mut b, mut got) = (vec![0; 1 << 20], 0);
            while got < SIZE { got += c.read(&mut b).await.unwrap() }
        });
        println!("proxy     {:5.0} MB/s, {:.2} processor seconds a GB", 1024. / t.elapsed().as_secs_f64(), busy() - cpu);
    }
    let path = std::path::Path::new("/dev/shm").join(format!("nazo-deras-{}", std::process::id()));
    for id in 0..3 {
        let (cpu, t) = (busy(), Instant::now());
        let file = OpenOptions::new().create(true).truncate(true).read(true).write(true).open(&path).unwrap();
        download::start(id, Params { url: format!("https://localhost:{q}/f"), headers: Default::default(), connections: 4, state: path.with_extension("json"), patience: 9 }, file);
        net::rt().block_on(async { while !matches!(download::status(id).unwrap().phase, Phase::Done | Phase::Failed) { sleep(Duration::from_millis(5)).await } });
        let s = download::status(id).unwrap();
        assert_eq!(s.phase, Phase::Done, "{:?}", s.error);
        println!("download  {:5.0} MB/s, {:.2} processor seconds a GB", 1024. / t.elapsed().as_secs_f64(), busy() - cpu);
    }
    let _ = std::fs::remove_file(path);
    let _ = std::fs::remove_file(ca);
}

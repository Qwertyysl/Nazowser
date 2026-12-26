//! Encrypted DNS and the loopback proxy.
//!
//! The offline tests run a TLS DNS server on localhost with a throwaway
//! certificate. The ones marked `ignore` talk to real servers.

use std::{net::{IpAddr, Ipv4Addr, SocketAddr}, sync::Arc};

use nazocore::{dns::{self, Kind, Server}, proxy};
use rustls::pki_types::{PrivateKeyDer, pem::PemObject};
use tokio::{
    io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt},
    net::{TcpListener, TcpStream},
    sync::Mutex,
};
use tokio_rustls::TlsAcceptor;

const LOCAL: IpAddr = IpAddr::V4(Ipv4Addr::LOCALHOST);
/// The selected server is global, so tests that change it take turns.
static TURN: Mutex<()> = Mutex::const_new(());

fn acceptor() -> TlsAcceptor {
    let cert = rcgen::generate_simple_self_signed(["dns.test".to_owned()]).unwrap();
    let ca = std::env::temp_dir().join(format!("nazo-ca-{}.pem", std::process::id()));
    std::fs::write(&ca, cert.cert.pem()).unwrap();
    // SAFETY: every caller holds TURN and nothing else reads the environment concurrently.
    unsafe { std::env::set_var("NAZO_DEV_CA", ca) };
    let key = PrivateKeyDer::from_pem_slice(cert.signing_key.serialize_pem().as_bytes()).unwrap();
    #[allow(deprecated)]
    let config = rustls::ServerConfig::builder_with_provider(Arc::new(rustls::crypto::ring::default_provider()))
        .with_safe_default_protocol_versions().unwrap().with_no_client_auth()
        .with_single_cert(vec![cert.cert.der().clone()], key).unwrap();
    TlsAcceptor::from(Arc::new(config))
}

/// Answers A queries with 127.0.0.1, "blocked.*" with 0.0.0.0, AAAA with nothing.
async fn answer(mut s: impl AsyncRead + AsyncWrite + Unpin) -> std::io::Result<()> {
    loop {
        let mut q = vec![0; s.read_u16().await? as usize];
        s.read_exact(&mut q).await?;
        let mut end = 12;
        while q[end] != 0 { end += q[end] as usize + 1 }
        end += 5;
        let is_a = q[end - 3] == 1;
        let ip = if q[13..].starts_with(b"blocked") { [0; 4] } else { [127, 0, 0, 1] };
        let mut r = q[..2].to_vec();
        r.extend([0x81, 0x80, 0, 1, 0, is_a as u8, 0, 0, 0, 0]);
        r.extend(&q[12..end]);
        if is_a { r.extend([0xc0, 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4]); r.extend(ip) }
        s.write_u16(r.len() as u16).await?;
        s.write_all(&r).await?;
        s.flush().await?;
    }
}

async fn dot_server() -> Server {
    let (l, tls) = (TcpListener::bind((LOCAL, 0)).await.unwrap(), acceptor());
    let port = l.local_addr().unwrap().port();
    tokio::spawn(async move {
        while let Ok((c, _)) = l.accept().await {
            let tls = tls.clone();
            tokio::spawn(async move { answer(tls.accept(c).await?).await });
        }
    });
    Server { kind: Kind::Dot, host: "dns.test".into(), path: None, port: Some(port), ips: vec![LOCAL] }
}

#[tokio::test(flavor = "multi_thread")]
async fn dns_over_tls_and_proxy() {
    let _turn = TURN.lock().await;
    dns::set(Some(dot_server().await)).await.unwrap();
    assert_eq!(dns::lookup("anything.example").await.unwrap(), [LOCAL]);
    // A filtering resolver's 0.0.0.0 must not turn into a connection to us.
    assert!(dns::lookup("blocked.example").await.is_err());

    // A web server that only our resolver can find.
    let web = TcpListener::bind((LOCAL, 0)).await.unwrap();
    let port = web.local_addr().unwrap().port();
    tokio::spawn(async move {
        while let Ok((mut c, _)) = web.accept().await {
            tokio::spawn(async move {
                let mut head = Vec::new();
                while !head.ends_with(b"\r\n\r\n") { if c.read_buf(&mut head).await.unwrap() == 0 { return } }
                let body = String::from_utf8(head).unwrap();
                let _ = c.write_all(format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\n\r\n{body}", body.len()).as_bytes()).await;
            });
        }
    });
    let at = SocketAddr::new(LOCAL, tokio::task::spawn_blocking(|| nazocore::net::rt().block_on(proxy::start())).await.unwrap().unwrap());
    let ask = |request: String| async move {
        let mut c = TcpStream::connect(at).await.unwrap();
        c.write_all(request.as_bytes()).await.unwrap();
        let mut out = String::new();
        let _ = tokio::time::timeout(std::time::Duration::from_secs(5), c.read_to_string(&mut out)).await;
        out
    };
    let tunnelled = ask(format!("CONNECT site.example:{port} HTTP/1.1\r\n\r\nGET /secure HTTP/1.1\r\nHost: site.example\r\nConnection: close\r\n\r\n")).await;
    assert!(tunnelled.starts_with("HTTP/1.1 200 OK\r\n\r\nHTTP/1.1 200 OK"), "{tunnelled}");
    assert!(tunnelled.contains("GET /secure"));

    let plain = ask(format!("GET http://site.example:{port}/a?b=c HTTP/1.1\r\nHost: site.example\r\nProxy-Connection: keep-alive\r\n\r\n")).await;
    assert!(plain.contains("GET /a?b=c HTTP/1.1"), "{plain}");
    assert!(!plain.contains("Proxy-Connection"), "{plain}");

    let refused = ask("CONNECT blocked.example:443 HTTP/1.1\r\n\r\n".into()).await;
    assert!(refused.starts_with("HTTP/1.1 502"), "{refused}");
    proxy::stop();
    dns::set(None).await.unwrap();
}

#[tokio::test]
async fn unreachable_server_never_falls_back() {
    let _turn = TURN.lock().await;
    let bad = Server { kind: Kind::Doh, host: "no-such-host.invalid".into(), path: None, port: None, ips: vec![] };
    assert!(dns::set(Some(bad)).await.is_err());
    assert!(dns::lookup("localhost.example").await.is_err());
    dns::set(None).await.unwrap();
}

/// `NAZO_TUNNEL=host:port` names an HTTP proxy for machines without direct
/// access; `NAZO_REAL_CA` its CA. Run with `--ignored`.
#[tokio::test(flavor = "multi_thread")]
#[ignore = "needs the internet"]
async fn real_doh_servers() {
    let _turn = TURN.lock().await;
    if let Ok(ca) = std::env::var("NAZO_REAL_CA") { unsafe { std::env::set_var("NAZO_DEV_CA", ca) } }
    let list: Vec<serde_json::Value> = serde_json::from_str(include_str!("../../app/src/main/assets/dns.json")).unwrap();
    let mut probes = tokio::task::JoinSet::new();
    for entry in list {
        let mut server: Server = serde_json::from_value(entry.clone()).unwrap();
        if server.kind != Kind::Doh { continue }
        if let Ok(via) = std::env::var("NAZO_TUNNEL") {
            let l = TcpListener::bind((LOCAL, 0)).await.unwrap();
            server.port = Some(l.local_addr().unwrap().port());
            server.ips = vec![LOCAL];
            let host = server.host.clone();
            tokio::spawn(async move {
                while let Ok((mut c, _)) = l.accept().await {
                    let (via, host) = (via.clone(), host.clone());
                    tokio::spawn(async move {
                        let mut up = TcpStream::connect(via).await.unwrap();
                        up.write_all(format!("CONNECT {host}:443 HTTP/1.1\r\nHost: {host}:443\r\n\r\n").as_bytes()).await.unwrap();
                        let mut head = vec![];
                        while !head.ends_with(b"\r\n\r\n") { head.push(up.read_u8().await.unwrap()) }
                        let _ = tokio::io::copy_bidirectional(&mut c, &mut up).await;
                    });
                }
            });
        }
        probes.spawn(async move {
            let mut r = dns::probe(&server.host, &server).await;
            for _ in 0..2 { r = dns::probe(&server.host, &server).await }
            (server.host, r)
        });
    }
    let mut failed = vec![];
    for (host, r) in probes.join_all().await {
        println!("{host:36} {r:?}");
        if r.is_err() { failed.push(host) }
    }
    dns::end_probes();
    assert!(failed.is_empty(), "{failed:?}");
}

/// A name server whose answers last no time, and that can go silent.
#[tokio::test(flavor = "multi_thread")]
async fn known_addresses_serve_while_new_ones_are_fetched() {
    use std::{sync::atomic::{AtomicU8, AtomicUsize, Ordering::SeqCst}, time::{Duration, Instant}};
    let _turn = TURN.lock().await;
    static LAST: AtomicU8 = AtomicU8::new(1);
    static ASKED: AtomicUsize = AtomicUsize::new(0);
    let s = tokio::net::UdpSocket::bind((LOCAL, 0)).await.unwrap();
    let port = s.local_addr().unwrap().port();
    tokio::spawn(async move {
        let mut b = [0; 512];
        while let Ok((n, who)) = s.recv_from(&mut b).await {
            let q = &b[..n];
            let end = 12 + q[12..].iter().position(|b| *b == 0).unwrap() + 5;
            let a = q[end - 3] == 1;
            ASKED.fetch_add(a as usize, SeqCst);
            tokio::time::sleep(Duration::from_millis(100)).await;
            let mut r = q[..2].to_vec();
            r.extend([0x81, 0x80, 0, 1, 0, a as u8, 0, 0, 0, 0]);
            r.extend(&q[12..end]);
            if a { r.extend([0xc0, 12, 0, 1, 0, 1, 0, 0, 0, 0, 0, 4, 127, 0, 0, LAST.load(SeqCst)]) }
            let _ = s.send_to(&r, who).await;
        }
    });
    let ip = |last| IpAddr::V4(Ipv4Addr::new(127, 0, 0, last));
    dns::set(Some(Server { kind: Kind::Udp, host: String::new(), path: None, port: Some(port), ips: vec![LOCAL] })).await.unwrap();
    assert_eq!(dns::lookup("old.example").await.unwrap(), [ip(1)]);

    // The site has moved: the old address at once, the new one next time.
    LAST.store(2, SeqCst);
    let t = Instant::now();
    assert_eq!(dns::lookup("old.example").await.unwrap(), [ip(1)]);
    assert!(t.elapsed() < Duration::from_millis(50), "{:?}", t.elapsed());
    tokio::time::sleep(Duration::from_millis(400)).await;
    assert_eq!(dns::lookup("old.example").await.unwrap(), [ip(2)]);
    tokio::time::sleep(Duration::from_millis(400)).await;

    // A dead address is asked for anew within the same connection.
    let web = TcpListener::bind((ip(3), 0)).await.unwrap();
    LAST.store(3, SeqCst);
    let mut c = TcpStream::connect((LOCAL, proxy::start().await.unwrap())).await.unwrap();
    c.write_all(format!("CONNECT old.example:{} HTTP/1.1\r\n\r\n", web.local_addr().unwrap().port()).as_bytes()).await.unwrap();
    let mut b = [0; 12];
    c.read_exact(&mut b).await.unwrap();
    assert_eq!(&b, b"HTTP/1.1 200");

    // Another server's answers do not count for this one.
    let before = ASKED.load(SeqCst);
    dns::set(Some(Server { kind: Kind::Udp, host: String::new(), path: None, port: Some(port), ips: vec![LOCAL] })).await.unwrap();
    assert_eq!(dns::lookup("old.example").await.unwrap(), [ip(3)]);
    assert!(ASKED.load(SeqCst) > before);
    proxy::stop();
    dns::set(None).await.unwrap();
}

/// Connected before it is asked for: used once, and not when it has died.
#[tokio::test(flavor = "multi_thread")]
async fn warm_connections() {
    let _turn = TURN.lock().await;
    let web = TcpListener::bind((LOCAL, 0)).await.unwrap();
    let port = web.local_addr().unwrap().port();
    let proxy = proxy::start().await.unwrap();
    let ask = async || {
        let mut c = TcpStream::connect((LOCAL, proxy)).await.unwrap();
        c.write_all(format!("CONNECT 127.0.0.1:{port} HTTP/1.1\r\n\r\n").as_bytes()).await.unwrap();
        let mut b = [0; 19];
        c.read_exact(&mut b).await.unwrap();
        c
    };
    tokio::spawn(proxy::warm("127.0.0.1".into(), port));
    let (mut early, _) = web.accept().await.unwrap();
    tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    let mut c = ask().await;
    c.write_all(b"halo").await.unwrap();
    let mut b = [0; 4];
    early.read_exact(&mut b).await.unwrap();
    assert_eq!(&b, b"halo");

    tokio::spawn(proxy::warm("127.0.0.1".into(), port));
    drop(web.accept().await.unwrap());
    tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    let _c = ask().await;
    web.accept().await.unwrap();
    proxy::stop();
}

//! How long the loopback proxy takes to reach a site, with a name server on
//! this machine that answers as slowly as a phone's: A after 40 ms, AAAA after
//! 120 ms, both good for one second. IPv6 leads nowhere, as at most homes.

use std::{net::{IpAddr, Ipv4Addr, SocketAddr}, time::{Duration, Instant}};

use nazocore::{dns::{self, Kind, Server}, net, proxy};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream, UdpSocket}, time::sleep};

const LOCAL: IpAddr = IpAddr::V4(Ipv4Addr::LOCALHOST);

async fn names() -> SocketAddr {
    let s = std::sync::Arc::new(UdpSocket::bind((LOCAL, 0)).await.unwrap());
    let at = s.local_addr().unwrap();
    tokio::spawn(async move {
        let mut q = [0; 512];
        while let Ok((n, who)) = s.recv_from(&mut q).await {
            let (q, s) = (q[..n].to_vec(), s.clone());
            tokio::spawn(async move {
                let mut end = 12;
                while q[end] != 0 { end += q[end] as usize + 1 }
                end += 5;
                let four = q[end - 3] == 1;
                sleep(Duration::from_millis(if four { 40 } else { 120 })).await;
                let mut r = q[..2].to_vec();
                r.extend([0x81, 0x80, 0, 1, 0, 1, 0, 0, 0, 0]);
                r.extend(&q[12..end]);
                r.extend([0xc0, 12, 0, if four { 1 } else { 28 }, 0, 1, 0, 0, 0, 1, 0, if four { 4 } else { 16 }]);
                if four { r.extend([127, 0, 0, 1]) } else { r.extend([0x20, 1, 0x0d, 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]) }
                let _ = s.send_to(&r, who).await;
            });
        }
    });
    at
}

async fn visit(proxy: u16, host: &str, port: u16) -> f64 {
    let t = Instant::now();
    let mut s = TcpStream::connect((LOCAL, proxy)).await.unwrap();
    s.write_all(format!("CONNECT {host}:{port} HTTP/1.1\r\n\r\n").as_bytes()).await.unwrap();
    let mut b = [0; 12];
    s.read_exact(&mut b).await.unwrap();
    assert_eq!(&b, b"HTTP/1.1 200");
    t.elapsed().as_secs_f64() * 1e3
}

async fn secure() -> Server {
    use rustls::pki_types::{PrivateKeyDer, pem::PemObject};
    let cert = rcgen::generate_simple_self_signed(["dns.test".to_owned()]).unwrap();
    let ca = std::env::temp_dir().join(format!("nazo-sambung-{}.pem", std::process::id()));
    std::fs::write(&ca, cert.cert.pem()).unwrap();
    // SAFETY: nothing else reads the environment at this moment.
    unsafe { std::env::set_var("NAZO_DEV_CA", ca) };
    let key = PrivateKeyDer::from_pem_slice(cert.signing_key.serialize_pem().as_bytes()).unwrap();
    #[allow(deprecated)]
    let config = rustls::ServerConfig::builder_with_provider(std::sync::Arc::new(rustls::crypto::ring::default_provider()))
        .with_safe_default_protocol_versions().unwrap().with_no_client_auth().with_single_cert(vec![cert.cert.der().clone()], key).unwrap();
    let tls = tokio_rustls::TlsAcceptor::from(std::sync::Arc::new(config));
    let l = TcpListener::bind((LOCAL, 0)).await.unwrap();
    let port = l.local_addr().unwrap().port();
    tokio::spawn(async move {
        while let Ok((c, _)) = l.accept().await {
            let tls = tls.clone();
            tokio::spawn(async move {
                sleep(Duration::from_millis(180)).await;
                let mut s = tls.accept(c).await?;
                loop {
                    let mut q = vec![0; s.read_u16().await? as usize];
                    s.read_exact(&mut q).await?;
                    sleep(Duration::from_millis(60)).await;
                    let mut end = 12;
                    while q[end] != 0 { end += q[end] as usize + 1 }
                    end += 5;
                    let a = q[end - 3] == 1;
                    let mut r = q[..2].to_vec();
                    r.extend([0x81, 0x80, 0, 1, 0, a as u8, 0, 0, 0, 0]);
                    r.extend(&q[12..end]);
                    if a { r.extend([0xc0, 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 127, 0, 0, 1]) }
                    s.write_u16(r.len() as u16).await?;
                    s.write_all(&r).await?;
                    s.flush().await?;
                }
                #[allow(unreachable_code)]
                std::io::Result::Ok(())
            });
        }
    });
    Server { kind: Kind::Dot, host: "dns.test".into(), path: None, port: Some(port), ips: vec![LOCAL] }
}

fn middle(mut v: Vec<f64>) -> f64 { v.sort_by(f64::total_cmp); v[v.len() / 2] }

fn main() {
    net::rt().block_on(async {
        let at = names().await;
        dns::set(Some(Server { kind: Kind::Udp, host: String::new(), path: None, port: Some(at.port()), ips: vec![LOCAL] })).await.unwrap();
        let web = TcpListener::bind((LOCAL, 0)).await.unwrap();
        let port = web.local_addr().unwrap().port();
        tokio::spawn(async move { let mut open = Vec::new(); while let Ok((c, _)) = web.accept().await { open.push(c) } });
        let proxy = proxy::start().await.unwrap();
        let hosts: Vec<String> = (0..9).map(|i| format!("h{i}.example")).collect();
        for (round, wait) in [("first visit", 0), ("again at once", 0), ("again after the answer ran out", 1500)] {
            sleep(Duration::from_millis(wait)).await;
            let mut t = Vec::new();
            for h in &hosts {
                if round == "again at once" { visit(proxy, h, port).await; }
                t.push(visit(proxy, h, port).await);
            }
            println!("{round}: {:.1} ms", middle(t));
        }

        // Encrypted, from a server three round trips of 60 ms away.
        let mut t = Vec::new();
        for i in 0..3 {
            dns::set(Some(secure().await)).await.unwrap();
            sleep(Duration::from_millis(500)).await;
            t.push(visit(proxy, &format!("s{i}.example"), port).await);
        }
        println!("first site after DNS over TLS was chosen, or the network changed: {:.1} ms", middle(t));
    });
}

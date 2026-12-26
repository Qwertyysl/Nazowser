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
    });
}

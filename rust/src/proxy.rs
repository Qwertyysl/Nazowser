//! Loopback HTTP proxy that makes WebView use our resolver.
//!
//! WebView has no DNS API, but it can be told to use a proxy, and a proxied
//! browser leaves name resolution to the proxy. TLS stays end to end between
//! WebView and the site: for HTTPS we only ever see the host name.
//! It runs only while a custom DNS server is selected.

use std::{io, net::{Ipv4Addr, SocketAddr}, sync::Mutex, time::Duration};

use tokio::{
    io::{AsyncReadExt, AsyncWriteExt, copy_bidirectional_with_sizes},
    net::{TcpListener, TcpStream},
    task::{AbortHandle, JoinSet},
    time::{sleep, timeout},
};

use crate::{dns, net};

const MAX_HEAD: usize = 64 * 1024;
const BUF: usize = 32 * 1024;

static RUNNING: Mutex<Option<(u16, AbortHandle)>> = Mutex::new(None);

/// Starts the proxy if needed and returns its port.
pub async fn start() -> io::Result<u16> {
    if let Some((port, task)) = &*RUNNING.lock().unwrap()
        && !task.is_finished()
    {
        return Ok(*port);
    }
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await?;
    let port = listener.local_addr()?.port();
    let task = net::rt().spawn(async move {
        loop {
            match listener.accept().await {
                Ok((client, _)) => { tokio::spawn(serve(client)); }
                Err(_) => sleep(Duration::from_millis(50)).await,
            }
        }
    });
    if let Some((_, old)) = RUNNING.lock().unwrap().replace((port, task.abort_handle())) {
        old.abort();
    }
    Ok(port)
}

pub fn stop() {
    if let Some((_, task)) = RUNNING.lock().unwrap().take() {
        task.abort();
    }
}

async fn serve(mut client: TcpStream) {
    let _ = client.set_nodelay(true);
    if let Err(e) = tunnel(&mut client).await {
        let body = e.to_string();
        let _ = client.write_all(format!(
            "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
            body.len()
        ).as_bytes()).await;
    }
}

fn bad(msg: &str) -> io::Error { io::Error::new(io::ErrorKind::InvalidData, msg.to_owned()) }

async fn tunnel(client: &mut TcpStream) -> io::Result<()> {
    let mut buf = Vec::with_capacity(2048);
    let head_end = loop {
        if timeout(Duration::from_secs(30), client.read_buf(&mut buf)).await?? == 0 {
            return Err(io::ErrorKind::UnexpectedEof.into());
        }
        if let Some(i) = buf.windows(4).position(|w| w == b"\r\n\r\n") { break i + 4 }
        if buf.len() > MAX_HEAD { return Err(bad("request head too large")) }
    };
    let head = std::str::from_utf8(&buf[..head_end]).map_err(|_| bad("request head is not text"))?;
    let (line, headers) = head.split_once("\r\n").ok_or_else(|| bad("no request line"))?;
    let mut parts = line.split(' ');
    let (Some(method), Some(target), Some(version)) = (parts.next(), parts.next(), parts.next())
        else { return Err(bad("malformed request line")) };

    if method == "CONNECT" {
        let (host, port) = split_authority(target, 443)?;
        let mut server = connect(host, port).await?;
        client.write_all(b"HTTP/1.1 200 OK\r\n\r\n").await?;
        server.write_all(&buf[head_end..]).await?;
        return pump(client, &mut server).await;
    }

    // Plain http:// request in absolute form. One request per connection keeps
    // this simple; almost everything is HTTPS and goes through CONNECT.
    let rest = target.strip_prefix("http://").ok_or_else(|| bad("unsupported scheme"))?;
    let (authority, path) = match rest.find(['/', '?']) {
        Some(i) => rest.split_at(i),
        None => (rest, "/"),
    };
    let (host, port) = split_authority(authority, 80)?;
    let slash = if path.starts_with('/') { "" } else { "/" };
    let mut out = format!("{method} {slash}{path} {version}\r\n");
    let mut upgrade = false;
    for h in headers.split("\r\n").filter(|h| !h.is_empty()) {
        let name = h.split(':').next().unwrap_or_default();
        upgrade |= name.eq_ignore_ascii_case("upgrade");
        if !["proxy-connection", "proxy-authorization", "connection"].iter().any(|n| name.eq_ignore_ascii_case(n)) {
            out.push_str(h);
            out.push_str("\r\n");
        }
    }
    out.push_str(if upgrade { "Connection: Upgrade\r\n\r\n" } else { "Connection: close\r\n\r\n" });
    let mut server = connect(host, port).await?;
    server.write_all(out.as_bytes()).await?;
    server.write_all(&buf[head_end..]).await?;
    pump(client, &mut server).await
}

/// Once bytes have flowed, an error only means a side hung up; it must not
/// turn into a 502 in the middle of the stream.
async fn pump(a: &mut TcpStream, b: &mut TcpStream) -> io::Result<()> {
    let _ = copy_bidirectional_with_sizes(a, b, BUF, BUF).await;
    Ok(())
}

fn split_authority(a: &str, default: u16) -> io::Result<(&str, u16)> {
    if let Some(rest) = a.strip_prefix('[') {
        let (host, tail) = rest.split_once(']').ok_or_else(|| bad("bad IPv6 literal"))?;
        let port = match tail.strip_prefix(':') {
            Some(p) => p.parse().map_err(|_| bad("bad port"))?,
            None => default,
        };
        return Ok((host, port));
    }
    match a.rsplit_once(':') {
        Some((host, p)) => Ok((host, p.parse().map_err(|_| bad("bad port"))?)),
        None => Ok((a, default)),
    }
}

/// Happy Eyeballs (RFC 8305): stagger attempts, first success wins.
async fn connect(host: &str, port: u16) -> io::Result<TcpStream> {
    let ips = dns::lookup(host).await?;
    let mut tries = JoinSet::new();
    for (i, ip) in ips.into_iter().take(6).enumerate() {
        tries.spawn(async move {
            sleep(Duration::from_millis(250 * i as u64)).await;
            timeout(Duration::from_secs(10), TcpStream::connect(SocketAddr::new(ip, port))).await?
        });
    }
    let mut last = io::Error::new(io::ErrorKind::NotFound, "no address");
    while let Some(r) = tries.join_next().await {
        match r {
            Ok(Ok(s)) => { tune(&s); return Ok(s) }
            Ok(Err(e)) => last = e,
            Err(e) => last = io::Error::other(e),
        }
    }
    Err(last)
}

/// Chromium keeps idle connections for minutes and probes them, but through us
/// it only probes the loopback side. Mobile networks silently forget idle
/// connections, and a page sent into a forgotten one would stay blank. Probe
/// here, and give up on data nobody acknowledges.
fn tune(s: &TcpStream) {
    let _ = s.set_nodelay(true);
    let s = socket2::SockRef::from(s);
    let probe = socket2::TcpKeepalive::new().with_time(Duration::from_secs(45)).with_interval(Duration::from_secs(10)).with_retries(3);
    let _ = s.set_tcp_keepalive(&probe);
    let _ = s.set_tcp_user_timeout(Some(Duration::from_secs(30)));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn upstream_connections_are_probed() {
        let server = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
        let s = TcpStream::connect(server.local_addr().unwrap()).await.unwrap();
        tune(&s);
        let r = socket2::SockRef::from(&s);
        assert!(r.keepalive().unwrap());
        assert_eq!(r.tcp_keepalive_time().unwrap(), Duration::from_secs(45));
        assert_eq!(r.tcp_user_timeout().unwrap(), Some(Duration::from_secs(30)));
    }

    #[test]
    fn authorities() {
        assert_eq!(split_authority("a.com:8443", 443).unwrap(), ("a.com", 8443));
        assert_eq!(split_authority("a.com", 443).unwrap(), ("a.com", 443));
        assert_eq!(split_authority("[::1]:80", 443).unwrap(), ("::1", 80));
        assert!(split_authority("a.com:x", 443).is_err());
    }
}

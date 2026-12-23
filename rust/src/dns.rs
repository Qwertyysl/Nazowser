//! User-selectable DNS: DNS-over-HTTPS, DNS-over-TLS or plain UDP/TCP.
//!
//! When a custom server is active there is deliberately no silent fallback to
//! the system resolver: that would leak lookups the user asked to keep private.

use std::{
    collections::HashMap,
    io,
    net::IpAddr,
    sync::{Arc, LazyLock, Mutex},
    time::{Duration, Instant},
};

use arc_swap::ArcSwapOption;
use hickory_resolver::{
    TokioResolver,
    config::{ConnectionConfig, LookupIpStrategy, NameServerConfig, ResolveHosts, ResolverConfig},
    net::runtime::TokioRuntimeProvider,
    proto::rr::RecordType,
};
use serde::Deserialize;
use tokio::sync::OnceCell;

use crate::net;

#[derive(Clone, Copy, Debug, Deserialize, PartialEq)]
#[serde(rename_all = "lowercase")]
pub enum Kind { Doh, Dot, Udp }

#[derive(Clone, Debug, Deserialize)]
pub struct Server {
    pub kind: Kind,
    /// TLS server name; unused for plain DNS.
    #[serde(default)]
    pub host: String,
    #[serde(default)]
    pub path: Option<String>,
    #[serde(default)]
    pub port: Option<u16>,
    /// Bootstrap addresses. When empty, `host` is resolved once by the system.
    #[serde(default)]
    pub ips: Vec<IpAddr>,
}

/// The resolver is built when first needed, so choosing a server while offline
/// works as soon as there is a connection.
struct Active { server: Server, resolver: OnceCell<TokioResolver> }

impl Active {
    async fn resolver(&self) -> io::Result<&TokioResolver> {
        self.resolver.get_or_try_init(|| build(&self.server, 2048)).await
    }
}

static ACTIVE: ArcSwapOption<Active> = ArcSwapOption::const_empty();

async fn build(server: &Server, cache: u64) -> io::Result<TokioResolver> {
    let mut ips = server.ips.clone();
    if ips.is_empty() {
        ips = match server.host.parse::<IpAddr>() {
            Ok(ip) => vec![ip],
            Err(_) => system(&server.host).await?,
        };
    }
    if ips.is_empty() {
        return Err(io::Error::other("DNS server has no address"));
    }
    let host: Arc<str> = server.host.as_str().into();
    let servers = ips.into_iter().map(|ip| {
        let mut connections = match server.kind {
            Kind::Doh => vec![ConnectionConfig::https(host.clone(), server.path.as_deref().map(Into::into))],
            Kind::Dot => vec![ConnectionConfig::tls(host.clone())],
            Kind::Udp => vec![ConnectionConfig::udp(), ConnectionConfig::tcp()],
        };
        if let Some(port) = server.port {
            connections.iter_mut().for_each(|c| c.port = port);
        }
        NameServerConfig::new(ip, true, connections)
    }).collect();

    let mut b = TokioResolver::builder_with_config(
        ResolverConfig::from_parts(None, vec![], servers),
        TokioRuntimeProvider::default(),
    ).with_tls_config(net::tls_config());
    let o = b.options_mut();
    o.timeout = Duration::from_secs(4);
    o.attempts = 2;
    o.cache_size = cache;
    o.use_hosts_file = ResolveHosts::Never;
    o.ip_strategy = LookupIpStrategy::Ipv4AndIpv6;
    b.build().map_err(io::Error::other)
}

/// Selects a server, or goes back to the system resolver with `None`. The
/// server stays selected even if it cannot be reached yet: lookups then fail
/// rather than leak to the system resolver.
pub async fn set(server: Option<Server>) -> io::Result<()> {
    let active = server.map(|server| Arc::new(Active { server, resolver: OnceCell::new() }));
    ACTIVE.store(active.clone());
    match active {
        Some(a) => a.resolver().await.map(|_| ()),
        None => Ok(()),
    }
}

/// Drops pooled connections after a network change.
pub async fn reset() -> io::Result<()> {
    match ACTIVE.load_full() {
        Some(a) => set(Some(a.server.clone())).await,
        None => Ok(()),
    }
}

/// Connections kept open while the picker measures servers.
static PROBES: LazyLock<Mutex<HashMap<String, TokioResolver>>> = LazyLock::new(Default::default);

/// Milliseconds one lookup takes right now. The connection is set up on the
/// first call and reused, so this is what browsing feels, not the handshake.
pub async fn probe(key: &str, server: &Server) -> io::Result<f64> {
    let known = PROBES.lock().unwrap().get(key).cloned();
    let resolver = match known {
        Some(r) => r,
        None => {
            let r = build(server, 0).await?;
            r.lookup("example.com.", RecordType::A).await.map_err(io::Error::other)?;
            PROBES.lock().unwrap().insert(key.to_owned(), r.clone());
            r
        }
    };
    let start = Instant::now();
    match resolver.lookup("example.com.", RecordType::A).await {
        Ok(_) => Ok(start.elapsed().as_secs_f64() * 1000.0),
        Err(e) => {
            PROBES.lock().unwrap().remove(key);
            Err(io::Error::other(e))
        }
    }
}

pub fn end_probes() { PROBES.lock().unwrap().clear() }

async fn system(host: &str) -> io::Result<Vec<IpAddr>> {
    Ok(tokio::net::lookup_host((host, 0)).await?.map(|a| a.ip()).collect())
}

/// Names that only the local network can answer.
fn is_local(host: &str) -> bool {
    let h = host.trim_end_matches('.');
    !h.contains('.') || [".local", ".lan", ".home.arpa", ".internal"].iter().any(|s| h.ends_with(s))
}

pub async fn lookup(host: &str) -> io::Result<Vec<IpAddr>> {
    if let Ok(ip) = host.trim_matches(['[', ']']).parse() {
        return Ok(vec![ip]);
    }
    let active = ACTIVE.load_full();
    let Some(active) = active.filter(|_| !is_local(host)) else { return system(host).await };

    let fqdn = if host.ends_with('.') { host.to_owned() } else { format!("{host}.") };
    let found = active.resolver().await?.lookup_ip(fqdn).await.map_err(io::Error::other)?;
    // Filtering resolvers answer 0.0.0.0 or :: for blocked names. Connecting
    // to that would reach this device, so treat it as "no address".
    let ips: Vec<_> = found.iter().filter(|ip| !ip.is_unspecified()).collect();
    if ips.is_empty() {
        return Err(io::Error::new(io::ErrorKind::NotFound, format!("{host} has no address")));
    }
    Ok(interleave(ips))
}

/// v6, v4, v6, v4... so a broken family costs at most one attempt.
fn interleave(ips: Vec<IpAddr>) -> Vec<IpAddr> {
    let (v6, v4): (Vec<_>, Vec<_>) = ips.into_iter().partition(IpAddr::is_ipv6);
    let (mut v6, mut v4) = (v6.into_iter(), v4.into_iter());
    let mut out = Vec::new();
    loop {
        let (a, b) = (v6.next(), v4.next());
        if a.is_none() && b.is_none() { return out }
        out.extend(a);
        out.extend(b);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn local_names_use_the_system() {
        assert!(is_local("router"));
        assert!(is_local("nas.local"));
        assert!(!is_local("example.com"));
    }

    #[test]
    fn families_alternate() {
        let ips = ["1.1.1.1", "1.0.0.1", "::2"].map(|s| s.parse().unwrap()).to_vec();
        let got: Vec<_> = interleave(ips).iter().map(ToString::to_string).collect();
        assert_eq!(got, ["::2", "1.1.1.1", "1.0.0.1"]);
    }

    #[test]
    fn parses_settings() {
        let s: Server = serde_json::from_str(r#"{"kind":"dot","host":"dot.tiar.app"}"#).unwrap();
        assert_eq!((s.kind, s.host.as_str()), (Kind::Dot, "dot.tiar.app"));
    }
}

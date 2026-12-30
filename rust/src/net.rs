//! Shared runtime, TLS configuration and HTTP clients.

use std::{net::SocketAddr, sync::{Arc, OnceLock}, time::Duration};

use reqwest::{Client, dns::{Addrs, Name, Resolve, Resolving}, redirect};
use rustls::{ClientConfig, RootCertStore};
use tokio::runtime::{Builder, Runtime};

use crate::dns;

/// Two workers are plenty for I/O and keep the CPU mostly asleep.
pub fn rt() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        Builder::new_multi_thread()
            .worker_threads(2)
            .max_blocking_threads(32)
            .thread_name("nazo-io")
            .enable_all()
            .build()
            .expect("tokio runtime")
    })
}

// rustls discourages ring because it lacks post-quantum key exchange. It stays
// because the alternative (aws-lc) adds over a megabyte per ABI to the APK.
#[allow(deprecated)]
pub fn tls_config() -> ClientConfig {
    let mut roots = RootCertStore::empty();
    roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    #[cfg(not(target_os = "android"))]
    dev_roots(&mut roots);
    ClientConfig::builder_with_provider(Arc::new(rustls::crypto::ring::default_provider()))
        .with_safe_default_protocol_versions()
        .expect("ring supports the default TLS versions")
        .with_root_certificates(roots)
        .with_no_client_auth()
}

/// Host builds only: trust a development CA (local test servers, CI proxies).
#[cfg(not(target_os = "android"))]
fn dev_roots(roots: &mut RootCertStore) {
    use rustls::pki_types::{CertificateDer, pem::PemObject};
    if let Some(path) = std::env::var_os("NAZO_DEV_CA")
        && let Ok(certs) = CertificateDer::pem_file_iter(path)
    {
        roots.add_parsable_certificates(certs.flatten());
    }
}

struct CoreResolver;

impl Resolve for CoreResolver {
    fn resolve(&self, name: Name) -> Resolving {
        Box::pin(async move {
            let ips = dns::lookup(name.as_str()).await?;
            let addrs: Addrs = Box::new(ips.into_iter().map(|ip| SocketAddr::new(ip, 0)));
            Ok(addrs)
        })
    }
}

fn builder() -> reqwest::ClientBuilder {
    let b = Client::builder()
        .tls_backend_preconfigured(tls_config())
        .dns_resolver(CoreResolver)
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(30))
        .tcp_nodelay(true)
        .redirect(redirect::Policy::limited(10));
    #[cfg(not(target_os = "android"))]
    let b = match std::env::var("NAZO_DEV_PROXY").ok().and_then(|p| reqwest::Proxy::all(p).ok()) {
        Some(p) => b.proxy(p),
        None => b,
    };
    b
}

/// General purpose client: filter lists, SponsorBlock, resized images.
pub fn http() -> &'static Client {
    static C: OnceLock<Client> = OnceLock::new();
    C.get_or_init(|| {
        builder()
            .pool_idle_timeout(Duration::from_secs(30))
            .build()
            .expect("http client")
    })
}

/// Download client. HTTP/2 would multiplex every segment over a single TCP
/// connection, which defeats the point of splitting, so it is HTTP/1.1 only.
/// Compression is off because ranges must refer to the stored bytes.
pub fn download_client() -> &'static Client {
    static C: OnceLock<Client> = OnceLock::new();
    C.get_or_init(|| {
        builder()
            .http1_only()
            .no_gzip()
            .no_brotli()
            .pool_max_idle_per_host(16)
            .pool_idle_timeout(Duration::from_secs(15))
            .build()
            .expect("download client")
    })
}

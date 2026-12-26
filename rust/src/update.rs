//! Downloads filter lists.

use std::{fs, io, path::Path, time::Duration};

use futures_util::future::join_all;

use crate::net;

/// Fetches `(file name, url)` pairs into `dir`. A list that fails keeps its
/// previous copy; the names of failed lists are returned.
pub async fn fetch(dir: &Path, sources: &[(String, String)]) -> io::Result<Vec<String>> {
    fs::create_dir_all(dir)?;
    let results = join_all(sources.iter().map(|(name, url)| async move {
        let get = async {
            let r = net::http().get(url).timeout(Duration::from_secs(60)).send().await?.error_for_status()?;
            r.text().await
        };
        match get.await {
            // Guard against captive portals and error pages.
            Ok(t) if t.len() > 1000 && !t.trim_start().starts_with('<') => {
                let path = dir.join(format!("{name}.txt"));
                let tmp = path.with_extension("tmp");
                fs::write(&tmp, t).and_then(|_| fs::rename(tmp, path)).is_ok()
            }
            _ => false,
        }
    })).await;

    // Lists the user has switched off must not be compiled any more.
    for e in fs::read_dir(dir)?.flatten() {
        let path = e.path();
        let stem = path.file_stem().unwrap_or_default().to_string_lossy();
        if !sources.iter().any(|(n, _)| *n == stem) { let _ = fs::remove_file(&path); }
    }
    let failed: Vec<_> = sources.iter().zip(results).filter(|(_, ok)| !ok).map(|((n, _), _)| n.clone()).collect();
    if failed.len() == sources.len() { return Err(io::Error::other("no list could be downloaded")) }
    Ok(failed)
}

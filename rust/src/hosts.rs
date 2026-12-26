//! Lists of nothing but hosts, too long for the rule engine: kept as sorted
//! hashes, some 0.8 MB for a hundred thousand, and looked up in no time.

/// FNV-1a over a host read from its end, so that every parent domain is met
/// on the way.
#[derive(Clone, Copy)]
struct Hash(u64);

impl Hash {
    const START: Hash = Hash(0xcbf2_9ce4_8422_2325);
    fn push(&mut self, b: u8) { self.0 = (self.0 ^ u64::from(b.to_ascii_lowercase())).wrapping_mul(0x0100_0000_01b3) }
}

#[derive(Default)]
pub struct Hosts(Vec<u64>);

impl Hosts {
    /// One host to a line, bare or as `||host^`; other lines are passed over.
    pub fn parse<'a>(texts: impl IntoIterator<Item = &'a str>) -> Hosts {
        let mut all: Vec<u64> = texts.into_iter().flat_map(names).map(|host| {
            let mut h = Hash::START;
            host.bytes().rev().for_each(|b| h.push(b));
            h.0
        }).collect();
        all.sort_unstable();
        all.dedup();
        Hosts(all)
    }

    pub fn from_bytes(bytes: &[u8]) -> Hosts {
        Hosts(bytes.chunks_exact(8).map(|c| u64::from_le_bytes(c.try_into().unwrap())).collect())
    }
    pub fn to_bytes(&self) -> Vec<u8> { self.0.iter().flat_map(|h| h.to_le_bytes()).collect() }

    pub fn len(&self) -> usize { self.0.len() }
    pub fn is_empty(&self) -> bool { self.0.is_empty() }

    /// Is `host`, or a domain it belongs to, on the list?
    pub fn contains(&self, host: &str) -> bool {
        if self.0.is_empty() { return false }
        let mut h = Hash::START;
        for b in host.bytes().rev() {
            if b == b'.' && self.0.binary_search(&h.0).is_ok() { return true }
            h.push(b);
        }
        self.0.binary_search(&h.0).is_ok()
    }
}

pub fn names(text: &str) -> impl Iterator<Item = &str> {
    text.lines().filter_map(|l| {
        let l = l.trim();
        let host = l.strip_prefix("||").map_or(Some(l), |l| l.strip_suffix('^'))?;
        let plain = |b: u8| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-' | b'_');
        (host.contains('.') && host.bytes().all(plain)).then_some(host)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hosts_and_what_is_under_them() {
        let text = "! ||comment.example^\n[Adblock Plus]\n||ads.example.com^\n||Track.example^\nbare.example.net\n||odd.example^$popup\n";
        let h = Hosts::parse([text]);
        assert_eq!(h.len(), 3);
        for h in [h.to_bytes()].map(|b| Hosts::from_bytes(&b)) {
            for yes in ["ads.example.com", "a.b.ads.example.com", "track.example", "x.track.example", "bare.example.net"] { assert!(h.contains(yes), "{yes}") }
            for no in ["example.com", "bads.example.com", "ads.example.com.my", "com", "", "example", "odd.example"] { assert!(!h.contains(no), "{no}") }
        }
        assert!(!Hosts::default().contains("ads.example.com"));
    }
}

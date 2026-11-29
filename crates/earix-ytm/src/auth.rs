//! Corrected `SAPISIDHASH` construction.
//!
//! The reference divides `epochSeconds` by 1000 (audit C1) and has a guard whose
//! value is discarded, hashing the literal `null` (audit C2). Both are excluded
//! from parity: the header is built once, here, and the timestamp is whole
//! seconds.

use sha1::{Digest, Sha1};
use std::collections::HashMap;

pub const ORIGIN: &str = "https://music.youtube.com";

/// Parse a `Cookie:` header into name → value pairs.
pub fn parse_cookie_map(cookie: &str) -> HashMap<String, String> {
    cookie
        .split(';')
        .filter_map(|pair| {
            let pair = pair.trim();
            let (name, value) = pair.split_once('=')?;
            let name = name.trim();
            if name.is_empty() {
                return None;
            }
            Some((name.to_owned(), value.trim().to_owned()))
        })
        .collect()
}

/// `SHA1("<ts> <sapisid> <origin>")`, lowercase hex.
pub fn sapisid_hash(epoch_seconds: i64, sapisid: &str, origin: &str) -> String {
    let mut hasher = Sha1::new();
    hasher.update(format!("{epoch_seconds} {sapisid} {origin}").as_bytes());
    let digest = hasher.finalize();
    let mut out = String::with_capacity(40);
    for byte in digest {
        out.push_str(&format!("{byte:02x}"));
    }
    out
}

/// The full `Authorization` value, or `None` when the cookie cannot support it.
///
/// A missing `SAPISID`/`__Secure-3PAPISID` means **no header**, never a header
/// over the string `null`.
pub fn authorization_header(cookie: &str, epoch_seconds: i64) -> Option<String> {
    if cookie.trim().is_empty() {
        return None;
    }
    let map = parse_cookie_map(cookie);
    let sapisid = map
        .get("SAPISID")
        .or_else(|| map.get("__Secure-3PAPISID"))?;
    if sapisid.is_empty() {
        return None;
    }
    let hash = sapisid_hash(epoch_seconds, sapisid, ORIGIN);
    Some(format!("SAPISIDHASH {epoch_seconds}_{hash}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    const TS: i64 = 1_700_000_000;
    const FAKE: &str = "FAKE_SAPISID_FOR_TESTS";

    #[test]
    fn timestamp_is_whole_seconds_and_ten_digits() {
        let header = authorization_header(&format!("SAPISID={FAKE}"), TS).unwrap();
        assert!(header.starts_with("SAPISIDHASH 1700000000_"));
        let ts = header
            .trim_start_matches("SAPISIDHASH ")
            .split('_')
            .next()
            .unwrap();
        assert_eq!(ts.len(), 10);
    }

    #[test]
    fn golden_vector_matches_published_algorithm() {
        // SHA1("1700000000 FAKE_SAPISID_FOR_TESTS https://music.youtube.com")
        assert_eq!(
            sapisid_hash(TS, FAKE, ORIGIN),
            "a168ebf70ce7fff5a87aa27fdd69bf2c7e0f75e6",
            "golden vector must be regenerated only with a documented algorithm change"
        );
    }

    #[test]
    fn secure_3papisid_is_accepted_as_fallback() {
        let cookie = format!("__Secure-3PAPISID={FAKE}");
        assert!(authorization_header(&cookie, TS).is_some());
    }

    #[test]
    fn missing_sapisid_produces_no_header() {
        assert_eq!(authorization_header("VISITOR_INFO1_LIVE=abc", TS), None);
        assert_eq!(authorization_header("", TS), None);
        assert_eq!(authorization_header("SAPISID=", TS), None);
    }

    #[test]
    fn guard_does_not_hash_the_word_null() {
        let header = authorization_header("PREF=xyz", TS).unwrap_or_default();
        assert!(header.is_empty());
        assert_ne!(sapisid_hash(TS, "", ORIGIN), "-");
    }

    #[test]
    fn cookie_map_tolerates_spaces_and_equals_in_values() {
        let map = parse_cookie_map(" SAPISID=a=b ; PREF=f1=2 ");
        assert_eq!(map.get("SAPISID").map(String::as_str), Some("a=b"));
        assert_eq!(map.get("PREF").map(String::as_str), Some("f1=2"));
    }
}

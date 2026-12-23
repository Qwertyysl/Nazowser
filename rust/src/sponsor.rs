//! SponsorBlock client.
//!
//! Uses the hash-prefix endpoint: the server only learns the first four hex
//! digits of the video's hash, never which video is being watched.

use std::{io, time::Duration};

use reqwest::StatusCode;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::net;

const API: &str = "https://sponsor.ajay.app/api/skipSegments/";

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Video { #[serde(rename = "videoID")] video_id: String, segments: Vec<Raw> }

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Raw { category: String, action_type: String, segment: [f64; 2] }

#[derive(Serialize, Debug, PartialEq)]
pub struct Skip { pub category: String, pub start: f64, pub end: f64 }

pub async fn segments(video: &str, categories: &[&str]) -> io::Result<Vec<Skip>> {
    if video.is_empty() || !video.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_') {
        return Err(io::ErrorKind::InvalidInput.into());
    }
    let prefix: String = Sha256::digest(video.as_bytes()).iter().take(2).map(|b| format!("{b:02x}")).collect();
    let url = url::Url::parse_with_params(&format!("{API}{prefix}"), [
        ("categories", serde_json::to_string(categories)?),
        ("actionTypes", r#"["skip"]"#.into()),
    ]).map_err(io::Error::other)?;
    let r = net::http().get(url).timeout(Duration::from_secs(10)).send().await.map_err(io::Error::other)?;
    // 404 simply means nobody has submitted segments.
    if r.status() == StatusCode::NOT_FOUND { return Ok(vec![]) }
    let body = r.error_for_status().map_err(io::Error::other)?.bytes().await.map_err(io::Error::other)?;
    Ok(pick(serde_json::from_slice(&body)?, video))
}

fn pick(videos: Vec<Video>, id: &str) -> Vec<Skip> {
    let mut out: Vec<Skip> = videos.into_iter().filter(|v| v.video_id == id).flat_map(|v| v.segments)
        .filter(|s| s.action_type == "skip" && s.segment[1] > s.segment[0])
        .map(|s| Skip { category: s.category, start: s.segment[0], end: s.segment[1] })
        .collect();
    out.sort_by(|a, b| a.start.total_cmp(&b.start));
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_our_video() {
        let v = serde_json::from_str(r#"[
            {"videoID":"other","segments":[{"category":"intro","actionType":"skip","segment":[0,5]}]},
            {"videoID":"mine","segments":[
                {"category":"sponsor","actionType":"skip","segment":[60,90.5]},
                {"category":"intro","actionType":"skip","segment":[0,5]},
                {"category":"sponsor","actionType":"mute","segment":[7,8]}]}]"#).unwrap();
        let got: Vec<_> = pick(v, "mine").into_iter().map(|s| (s.category, s.start, s.end)).collect();
        assert_eq!(got, [("intro".into(), 0.0, 5.0), ("sponsor".into(), 60.0, 90.5)]);
    }
}

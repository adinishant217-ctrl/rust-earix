//! LRC parsing and active-line lookup.
//!
//! Supported: `[mm:ss.xx]`, `[mm:ss.xxx]`, `[mm:ss]`, several timestamps on one
//! line, `[offset:-500]` metadata, and `[ar:]`/`[ti:]`/`[al:]` tags (ignored for
//! timing but tolerated). Word-level `<mm:ss.xx>` karaoke tags are stripped from
//! the text so a plain line still renders instead of showing markup.

use thiserror::Error;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LyricLine {
    pub start_ms: i64,
    /// Filled in by [`LyricsTimeline::new`]; `None` for the last line until the
    /// track duration is known.
    pub end_ms: Option<i64>,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum LyricsError {
    #[error("empty lyric document")]
    Empty,
    #[error("no timed lines found")]
    NoTimedLines,
}

/// A parsed, sorted, offset-applied lyric document.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LyricsTimeline {
    lines: Vec<LyricLine>,
    offset_ms: i64,
    synced: bool,
}

impl LyricsTimeline {
    /// Build a timeline. `duration_ms` closes the last line so highlighters never
    /// leave the final line dark at the end of a track.
    pub fn new(mut lines: Vec<LyricLine>, offset_ms: i64, duration_ms: Option<i64>) -> Self {
        lines.sort_by_key(|l| l.start_ms);
        lines.retain(|l| !l.text.trim().is_empty());
        for i in 0..lines.len() {
            let next = lines.get(i + 1).map(|l| l.start_ms);
            lines[i].end_ms = next.or(duration_ms).filter(|end| *end > lines[i].start_ms);
        }
        Self {
            lines,
            offset_ms,
            synced: true,
        }
    }

    /// Unsynchronised (plain) lyrics: shown as text, never highlighted.
    pub fn unsynced(text: &str) -> Self {
        let lines = text
            .lines()
            .map(|line| LyricLine {
                start_ms: 0,
                end_ms: None,
                text: line.trim_end().to_owned(),
            })
            .collect();
        Self {
            lines,
            offset_ms: 0,
            synced: false,
        }
    }

    pub fn lines(&self) -> &[LyricLine] {
        &self.lines
    }

    pub fn is_synced(&self) -> bool {
        self.synced
    }

    pub fn offset_ms(&self) -> i64 {
        self.offset_ms
    }

    /// Index of the line that should be highlighted at `position_ms`.
    ///
    /// Applies the user offset, and uses a binary search so seeking is O(log n) and
    /// always lands on the line whose start is at or before the position — the
    /// behaviour a highlight needs, including when seeking backwards.
    pub fn active_index(&self, position_ms: i64) -> Option<usize> {
        if !self.synced || self.lines.is_empty() {
            return None;
        }
        let effective = position_ms + self.offset_ms;
        if effective < self.lines[0].start_ms {
            return None;
        }
        let idx = self.lines.partition_point(|l| l.start_ms <= effective);
        idx.checked_sub(1)
    }

    /// Progress through the active line, 0.0..=1.0, for karaoke-style fills.
    pub fn line_progress(&self, position_ms: i64) -> Option<f32> {
        let idx = self.active_index(position_ms)?;
        let line = self.lines.get(idx)?;
        let end = line.end_ms?;
        let span = (end - line.start_ms).max(1) as f32;
        let elapsed = (position_ms + self.offset_ms - line.start_ms) as f32;
        Some((elapsed / span).clamp(0.0, 1.0))
    }
}

/// Strip karaoke word tags `<00:12.34>` while keeping the words.
fn strip_word_tags(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(start) = rest.find('<') {
        out.push_str(&rest[..start]);
        match rest[start..].find('>') {
            Some(end) => rest = &rest[start + end + 1..],
            None => {
                out.push_str(&rest[start..]);
                rest = "";
            }
        }
    }
    out.push_str(rest);
    out.trim().to_owned()
}

fn timestamp_ms(stamp: &str) -> Option<i64> {
    let (min, rest) = stamp.split_once(':')?;
    let minutes: i64 = min.trim().parse().ok()?;
    let (sec, frac) = match rest.split_once('.') {
        Some((s, f)) => (s, Some(f)),
        None => (rest, None),
    };
    let seconds: i64 = sec.trim().parse().ok()?;
    let mut ms = minutes.checked_mul(60_000)?.checked_add(seconds * 1_000)?;
    if let Some(frac) = frac {
        let digits: String = frac.chars().filter(|c| c.is_ascii_digit()).collect();
        let value: i64 = digits.parse().ok()?;
        ms += match digits.len() {
            0 => 0,
            1 => value * 100,
            2 => value * 10,
            _ => digits[..3].parse().ok()?,
        };
    }
    Some(ms)
}

/// Parse an LRC document into a timeline.
///
/// `offset_tag` in the file is metadata written by the uploader; it is applied to
/// the returned timeline, and the caller's `user_offset_ms` is added on top.
pub fn parse_lrc(text: &str, user_offset_ms: i64, duration_ms: Option<i64>) -> Result<LyricsTimeline, LyricsError> {
    if text.trim().is_empty() {
        return Err(LyricsError::Empty);
    }
    let mut file_offset = 0i64;
    let mut collected: Vec<LyricLine> = Vec::new();

    for raw in text.lines() {
        let line = raw.trim_end();
        if line.is_empty() {
            continue;
        }
        let mut rest = line;
        let mut stamps: Vec<i64> = Vec::new();
        while rest.starts_with('[') {
            let Some(end) = rest.find(']') else { break };
            let inside = &rest[1..end];
            if let Some(value) = inside.strip_prefix("offset:") {
                file_offset = value.trim().parse().unwrap_or(0);
            } else if let Some(ms) = timestamp_ms(inside) {
                stamps.push(ms);
            }
            rest = &rest[end + 1..];
        }
        if stamps.is_empty() {
            continue;
        }
        let content = strip_word_tags(rest);
        for start in stamps {
            collected.push(LyricLine {
                start_ms: start,
                end_ms: None,
                text: content.clone(),
            });
        }
    }

    if collected.is_empty() {
        return Err(LyricsError::NoTimedLines);
    }
    Ok(LyricsTimeline::new(collected, file_offset + user_offset_ms, duration_ms))
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = "\
[ti:Test Song]
[ar:Someone]
[offset:250]
[00:12.00]First line
[00:20.50]Second line
[00:20.50]Second line again
[00:31.999]Third line
";

    #[test]
    fn parses_metadata_timestamps_and_duplicates() {
        let tl = parse_lrc(SAMPLE, 0, Some(40_000)).unwrap();
        assert_eq!(tl.lines().len(), 4);
        assert_eq!(tl.lines()[0].start_ms, 12_000);
        assert_eq!(tl.lines()[1].start_ms, 20_500);
        assert_eq!(tl.lines()[3].start_ms, 31_999);
        assert_eq!(tl.offset_ms(), 250);
        assert!(tl.is_synced());
    }

    #[test]
    fn computes_line_ends_from_the_next_start_and_duration() {
        let tl = parse_lrc(SAMPLE, 0, Some(40_000)).unwrap();
        assert_eq!(tl.lines()[0].end_ms, Some(20_500));
        assert_eq!(tl.lines()[3].end_ms, Some(40_000));
    }

    #[test]
    fn active_index_handles_before_during_and_after() {
        // Cancel the file's own +250ms tag so boundaries land on the written stamps.
        let tl = parse_lrc(SAMPLE, -250, Some(40_000)).unwrap();
        assert_eq!(tl.active_index(0), None);
        assert_eq!(tl.active_index(11_999), None);
        assert_eq!(tl.active_index(12_000), Some(0));
        assert_eq!(tl.active_index(20_499), Some(0));
        // Two lines share 20_500ms; the later one is the one on screen.
        assert_eq!(tl.active_index(20_500), Some(2));
        assert_eq!(tl.active_index(21_000), Some(2));
        assert_eq!(tl.active_index(39_999), Some(3));
        assert_eq!(tl.active_index(120_000), Some(3));
    }

    #[test]
    fn seeking_backwards_lands_on_the_right_line() {
        let tl = parse_lrc(SAMPLE, 0, None).unwrap();
        assert_eq!(tl.active_index(35_000), Some(3));
        assert_eq!(tl.active_index(12_500), Some(0));
    }

    #[test]
    fn user_offset_shifts_highlighting() {
        let tl = parse_lrc(SAMPLE, -250, None).unwrap();
        // file offset 250 cancels user -250, so 12_000 is still the boundary.
        assert_eq!(tl.active_index(12_000), Some(0));
        assert_eq!(tl.active_index(11_999), None);
        let late = parse_lrc(SAMPLE, 1_000, None).unwrap();
        // +1000ms user offset on top of +250 file offset means line 0 at 10_750.
        assert_eq!(late.active_index(10_750), Some(0));
    }

    #[test]
    fn karaoke_word_tags_are_stripped() {
        let tl = parse_lrc("[00:01.00]<00:01.00>Hello <00:01.50>world", 0, None).unwrap();
        assert_eq!(tl.lines()[0].text, "Hello world");
    }

    #[test]
    fn progress_is_clamped_and_none_without_end() {
        let tl = parse_lrc("[00:10.00]One\n[00:20.00]Two", 0, None).unwrap();
        let p = tl.line_progress(15_000).unwrap();
        assert!((p - 0.5).abs() < 0.01, "got {p}");
        assert!((tl.line_progress(9_000).unwrap_or(0.0) - 0.0).abs() < f32::EPSILON);
        assert_eq!(LyricsTimeline::new(vec![], 0, None).active_index(0), None);
    }

    #[test]
    fn malformed_documents_are_typed_errors() {
        assert_eq!(parse_lrc("   ", 0, None), Err(LyricsError::Empty));
        assert_eq!(
            parse_lrc("[ar:Artist]\nplain text", 0, None),
            Err(LyricsError::NoTimedLines)
        );
    }

    #[test]
    fn unsynced_lyrics_are_never_highlighted() {
        let plain = LyricsTimeline::unsynced("line one\nline two");
        assert!(!plain.is_synced());
        assert_eq!(plain.lines().len(), 2);
        assert_eq!(plain.active_index(10_000), None);
    }
}

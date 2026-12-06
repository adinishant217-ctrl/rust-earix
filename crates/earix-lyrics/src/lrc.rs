//! LRC parsing and active-line lookup.
//!
//! Supported: `[mm:ss.xx]`, `[mm:ss.xxx]`, `[mm:ss]`, several timestamps on one
//! line, `[offset:-500]` metadata, and `[ar:]`/`[ti:]`/`[al:]` tags (ignored for
//! timing but tolerated). Word-level `<mm:ss.xx>` karaoke tags are stripped from
//! the text so a plain line still renders instead of showing markup.

use thiserror::Error;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LyricWord {
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LyricLine {
    pub start_ms: i64,
    /// Filled in by [`LyricsTimeline::new`]; `None` for the last line until the
    /// track duration is known.
    pub end_ms: Option<i64>,
    pub text: String,
    /// Word-level timings when the source carried them (rich sync / TTML).
    /// Empty for plain LRC lines; the UI then falls back to line-level timing.
    pub words: Vec<LyricWord>,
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
            // Close each word's end from the next word's start, or the line's end.
            let line_end = lines[i].end_ms;
            for w in 0..lines[i].words.len() {
                let next_w = lines[i].words.get(w + 1).map(|x| x.start_ms);
                lines[i].words[w].end_ms = next_w
                    .or(line_end)
                    .filter(|end| *end > lines[i].words[w].start_ms);
            }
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
                words: Vec::new(),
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

    /// Index of the word within the active line that should be highlighted.
    pub fn active_word_index(&self, position_ms: i64) -> Option<usize> {
        let line_idx = self.active_index(position_ms)?;
        let line = self.lines.get(line_idx)?;
        if line.words.is_empty() {
            return None;
        }
        let effective = position_ms + self.offset_ms;
        // partition_point over words by start_ms
        let idx = line.words.partition_point(|w| w.start_ms <= effective);
        idx.checked_sub(1)
    }
}

/// Parse karaoke word tags `<00:12.34>word` into (plain text, words).
fn parse_word_tags(text: &str) -> (String, Vec<LyricWord>) {
    let mut out = String::with_capacity(text.len());
    let mut words: Vec<LyricWord> = Vec::new();
    let mut rest = text;
    // We need to track current word text between tags.
    // Approach: iterate char by char? Simpler: find tags sequentially.
    let mut pending_text = String::new();
    while let Some(start) = rest.find('<') {
        // text before tag belongs to previous word (or line) if any pending
        pending_text.push_str(&rest[..start]);
        match rest[start..].find('>') {
            Some(end) => {
                let tag = &rest[start + 1..start + end];
                if let Some(ms) = timestamp_ms(tag) {
                    // flush pending text as a word? We'll attach to next tag's word instead.
                    // Store pending as part of previous word text already appended to out.
                    // Actually build word entries when we encounter next tag.
                    // Push the pending text to out (plain).
                    out.push_str(pending_text.trim());
                    if !pending_text.trim().is_empty() && !out.ends_with(' ') {
                        // ensure space separation handled below
                    }
                    pending_text.clear();
                    // Find the word text until next tag or end
                    let after = &rest[start + end + 1..];
                    // word text is until next '<' or end
                    let word_end = after.find('<').unwrap_or(after.len());
                    let word_text = after[..word_end].trim().to_owned();
                    if !word_text.is_empty() {
                        words.push(LyricWord {
                            start_ms: ms,
                            end_ms: None,
                            text: word_text.clone(),
                        });
                    }
                    out.push_str(&word_text);
                    out.push(' ');
                    rest = &after[word_end..];
                } else {
                    // not a timestamp tag; keep literally
                    pending_text.push_str(&rest[start..start + end + 1]);
                    rest = &rest[start + end + 1..];
                }
            }
            None => {
                pending_text.push_str(&rest[start..]);
                rest = "";
            }
        }
    }
    pending_text.push_str(rest);
    if !pending_text.trim().is_empty() {
        out.push_str(pending_text.trim());
    }
    // If no word tags found, words empty and out should be the original stripped? Ensure out not empty.
    if words.is_empty() {
        // fallback: strip tags like before
        let mut fallback = String::with_capacity(text.len());
        let mut r = text;
        while let Some(s) = r.find('<') {
            fallback.push_str(&r[..s]);
            match r[s..].find('>') {
                Some(e) => r = &r[s + e + 1..],
                None => {
                    fallback.push_str(&r[s..]);
                    r = "";
                }
            }
        }
        fallback.push_str(r);
        return (fallback.trim().to_owned(), Vec::new());
    }
    (out.trim().to_owned(), words)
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
/// Parse a TTML document into a timeline.
pub fn parse_ttml(
    text: &str,
    user_offset_ms: i64,
    duration_ms: Option<i64>,
) -> Result<LyricsTimeline, LyricsError> {
    if text.trim().is_empty() {
        return Err(LyricsError::Empty);
    }
    // Find <p ...>...</p> blocks.
    let mut collected: Vec<LyricLine> = Vec::new();
    let mut search_from = 0;
    while let Some(p_start) = text[search_from..].find("<p") {
        let abs_p = search_from + p_start;
        let Some(p_end_tag) = text[abs_p..].find('>') else {
            break;
        };
        let tag_end = abs_p + p_end_tag;
        let tag = &text[abs_p..=tag_end];
        // begin/end
        let begin = extract_attr(tag, "begin");
        let end = extract_attr(tag, "end");
        let Some(begin_ms) = begin.as_deref().and_then(parse_ttml_time) else {
            search_from = tag_end + 1;
            continue;
        };
        let end_ms = end.as_deref().and_then(parse_ttml_time);
        // inner content until </p>
        let Some(close) = text[tag_end + 1..].find("</p>") else {
            break;
        };
        let inner = &text[tag_end + 1..tag_end + 1 + close];
        // spans
        let mut spans: Vec<(i64, i64, String)> = Vec::new();
        let mut s_from = 0;
        while let Some(sp) = inner[s_from..].find("<span") {
            let abs_s = s_from + sp;
            let Some(s_tag_end_rel) = inner[abs_s..].find('>') else {
                break;
            };
            let s_tag_end = abs_s + s_tag_end_rel;
            let s_tag = &inner[abs_s..=s_tag_end];
            let s_begin = extract_attr(s_tag, "begin");
            let s_end = extract_attr(s_tag, "end");
            let Some(sb) = s_begin.as_deref().and_then(parse_ttml_time) else {
                s_from = s_tag_end + 1;
                continue;
            };
            let se = s_end.as_deref().and_then(parse_ttml_time);
            let Some(s_close) = inner[s_tag_end + 1..].find("</span>") else {
                break;
            };
            let word = inner[s_tag_end + 1..s_tag_end + 1 + s_close]
                .trim()
                .to_owned();
            if !word.is_empty() {
                spans.push((sb, se.unwrap_or(end_ms.unwrap_or(begin_ms)), word));
            }
            s_from = s_tag_end + 1 + s_close + "</span>".len();
        }
        if !spans.is_empty() {
            let words: Vec<LyricWord> = spans
                .iter()
                .map(|(s, e, w)| LyricWord {
                    start_ms: *s,
                    end_ms: Some(*e),
                    text: w.clone(),
                })
                .collect();
            let text_content = words
                .iter()
                .map(|w| w.text.as_str())
                .collect::<Vec<_>>()
                .join(" ");
            collected.push(LyricLine {
                start_ms: begin_ms,
                end_ms,
                text: text_content,
                words,
            });
        } else {
            // plain text inside p
            let plain = strip_tags_simple(inner);
            if !plain.trim().is_empty() {
                collected.push(LyricLine {
                    start_ms: begin_ms,
                    end_ms,
                    text: plain.trim().to_owned(),
                    words: Vec::new(),
                });
            }
        }
        search_from = tag_end + 1 + close + "</p>".len();
    }
    if collected.is_empty() {
        return Err(LyricsError::NoTimedLines);
    }
    Ok(LyricsTimeline::new(collected, user_offset_ms, duration_ms))
}

fn extract_attr(tag: &str, name: &str) -> Option<String> {
    // find name="..."
    let needle = format!("{}=\"", name);
    let idx = tag.find(&needle)?;
    let start = idx + needle.len();
    let end = tag[start..].find('"')? + start;
    Some(tag[start..end].to_owned())
}

fn parse_ttml_time(time: &str) -> Option<i64> {
    let parts: Vec<&str> = time.split(':').collect();
    match parts.len() {
        3 => {
            let hours: i64 = parts[0].parse().ok()?;
            let minutes: i64 = parts[1].parse().ok()?;
            let (secs, millis) = split_sec(parts[2]);
            Some(hours * 3_600_000 + minutes * 60_000 + secs * 1000 + millis)
        }
        2 => {
            let minutes: i64 = parts[0].parse().ok()?;
            let (secs, millis) = split_sec(parts[1]);
            Some(minutes * 60_000 + secs * 1000 + millis)
        }
        1 => {
            let (secs, millis) = split_sec(parts[0]);
            Some(secs * 1000 + millis)
        }
        _ => None,
    }
}

fn split_sec(s: &str) -> (i64, i64) {
    let mut parts = s.split('.');
    let secs: i64 = parts.next().and_then(|x| x.parse().ok()).unwrap_or(0);
    let frac = parts.next().unwrap_or("");
    let millis = match frac.len() {
        0 => 0,
        1 => frac.parse::<i64>().unwrap_or(0) * 100,
        2 => frac.parse::<i64>().unwrap_or(0) * 10,
        _ => frac[..3].parse::<i64>().unwrap_or(0),
    };
    (secs, millis)
}

fn strip_tags_simple(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut in_tag = false;
    for c in s.chars() {
        if c == '<' {
            in_tag = true;
        } else if c == '>' {
            in_tag = false;
        } else if !in_tag {
            out.push(c);
        }
    }
    out
}

pub fn parse_lrc(
    text: &str,
    user_offset_ms: i64,
    duration_ms: Option<i64>,
) -> Result<LyricsTimeline, LyricsError> {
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
        let (content, words) = parse_word_tags(rest);
        // Word timestamps in source are absolute; keep as-is.
        for start in stamps {
            // If words exist, their starts are absolute; otherwise empty.
            let line_words = if words.is_empty() {
                Vec::new()
            } else {
                words.clone()
            };
            collected.push(LyricLine {
                start_ms: start,
                end_ms: None,
                text: content.clone(),
                words: line_words,
            });
        }
    }

    if collected.is_empty() {
        return Err(LyricsError::NoTimedLines);
    }
    Ok(LyricsTimeline::new(
        collected,
        file_offset + user_offset_ms,
        duration_ms,
    ))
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
    fn ttml_parses_timed_lines_and_words() {
        let doc = r#"<tt><body><div>
<p begin="00:00:10.000" end="00:00:12.000">
  <span begin="00:00:10.000" end="00:00:11.000">Hello</span>
  <span begin="00:00:11.000" end="00:00:12.000">world</span>
</p>
</div></body></tt>"#;
        let tl = parse_ttml(doc, 0, Some(20_000)).unwrap();
        assert!(tl.is_synced());
        assert_eq!(tl.lines().len(), 1);
        assert_eq!(tl.lines()[0].start_ms, 10_000);
        assert_eq!(tl.lines()[0].text, "Hello world");
        assert_eq!(tl.lines()[0].words.len(), 2);
        assert_eq!(tl.lines()[0].words[0].start_ms, 10_000);
        assert_eq!(tl.lines()[0].words[1].start_ms, 11_000);
    }

    #[test]
    fn ttml_plain_paragraph_has_no_words() {
        let doc = r#"<tt><body><div><p begin="00:00:05.000" end="00:00:07.000">Plain line</p></div></body></tt>"#;
        let tl = parse_ttml(doc, 0, None).unwrap();
        assert!(tl.is_synced());
        assert_eq!(tl.lines()[0].text, "Plain line");
        assert!(tl.lines()[0].words.is_empty());
    }

    #[test]
    fn ttml_empty_and_malformed_are_errors() {
        assert_eq!(parse_ttml("   ", 0, None), Err(LyricsError::Empty));
        assert_eq!(
            parse_ttml("<tt></tt>", 0, None),
            Err(LyricsError::NoTimedLines)
        );
    }

    #[test]
    fn word_level_lrc_parses_word_timestamps() {
        let tl = parse_lrc("[00:01.00]<00:01.00>Hello <00:01.50>world", 0, None).unwrap();
        assert_eq!(tl.lines()[0].text, "Hello world");
        assert_eq!(tl.lines()[0].words.len(), 2);
        assert_eq!(tl.lines()[0].words[0].text, "Hello");
        assert_eq!(tl.lines()[0].words[0].start_ms, 1_000);
        assert_eq!(tl.lines()[0].words[1].text, "world");
        assert_eq!(tl.lines()[0].words[1].start_ms, 1_500);
    }

    #[test]
    fn active_word_selection_tracks_position() {
        let tl = parse_lrc("[00:01.00]<00:01.00>Hello <00:01.50>world", 0, None).unwrap();
        assert_eq!(tl.active_word_index(900), None);
        assert_eq!(tl.active_word_index(1_000), Some(0));
        assert_eq!(tl.active_word_index(1_400), Some(0));
        assert_eq!(tl.active_word_index(1_500), Some(1));
        assert_eq!(tl.active_word_index(2_000), Some(1));
    }

    #[test]
    fn offset_handling_applies_to_word_timing() {
        // +500ms user offset advances highlighting by 500ms.
        let tl = parse_lrc("[00:01.00]<00:01.00>Hello <00:01.50>world", 500, None).unwrap();
        assert_eq!(tl.active_word_index(500), Some(0));
        assert_eq!(tl.active_word_index(1_000), Some(1));
    }

    #[test]
    fn empty_and_malformed_timing_data_are_rejected() {
        assert_eq!(parse_lrc("   ", 0, None), Err(LyricsError::Empty));
        assert_eq!(
            parse_lrc("[ar:Artist]\nno timestamps", 0, None),
            Err(LyricsError::NoTimedLines)
        );
        // A timestamp with no following text produces no retained lines.
        assert_eq!(parse_lrc("[00:01.00]", 0, None).unwrap().lines().len(), 0);
    }

    #[test]
    fn single_line_synced_lyric_counts_as_synced() {
        let tl = parse_lrc("[00:05.00]Only line", 0, Some(10_000)).unwrap();
        assert!(tl.is_synced());
        assert_eq!(tl.lines().len(), 1);
        assert_eq!(tl.active_index(5_000), Some(0));
        assert_eq!(tl.active_index(4_999), None);
    }

    #[test]
    fn unsynced_lyrics_are_never_highlighted() {
        let plain = LyricsTimeline::unsynced("line one\nline two");
        assert!(!plain.is_synced());
        assert_eq!(plain.lines().len(), 2);
        assert_eq!(plain.active_index(10_000), None);
    }
}

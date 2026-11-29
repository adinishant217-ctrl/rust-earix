//! Transition timing (audit C9, v1.1 §4.5).
//!
//! The reference disagreed with itself: Android fired at `STATE_ENDED`, desktop
//! polled at `duration + 3000 ms`. The agreed policy anchors the fade to the
//! outgoing track's remaining time and treats end-of-stream as a fallback.

/// Minimum remaining time before a fade may start, in milliseconds.
pub const MIN_DURATION_MS: u64 = 2_000;

/// Should the crossfade start now?
///
/// `None` duration (unknown/live) never starts a fade.
pub fn should_start_crossfade(
    position_ms: u64,
    duration_ms: Option<u64>,
    crossfade_ms: u64,
) -> bool {
    let Some(duration) = duration_ms else {
        return false;
    };
    if crossfade_ms == 0 || duration < MIN_DURATION_MS {
        return false;
    }
    let cue = duration.saturating_sub(crossfade_ms);
    position_ms >= cue
}

/// Progress 0..=1 of a fade that started at `cue_ms`.
pub fn fade_progress(position_ms: u64, duration_ms: u64, crossfade_ms: u64) -> f32 {
    if crossfade_ms == 0 || duration_ms <= crossfade_ms {
        return 1.0;
    }
    let cue = duration_ms - crossfade_ms;
    if position_ms <= cue {
        return 0.0;
    }
    (((position_ms - cue) as f64 / crossfade_ms as f64) as f32).clamp(0.0, 1.0)
}

/// Effective fade duration given a user setting and an AutoMix suggestion.
pub fn effective_duration_ms(configured_ms: u64, automix_ms: Option<u64>) -> u64 {
    automix_ms.unwrap_or(configured_ms).max(MIN_DURATION_MS)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn starts_at_duration_minus_fade() {
        assert!(!should_start_crossfade(54_999, Some(60_000), 5_000));
        assert!(should_start_crossfade(55_000, Some(60_000), 5_000));
        assert!(should_start_crossfade(57_000, Some(60_000), 5_000));
        assert!(should_start_crossfade(59_900, Some(60_000), 5_000));
    }

    #[test]
    fn unknown_duration_never_starts() {
        assert!(!should_start_crossfade(1_000_000, None, 5_000));
    }

    #[test]
    fn disabled_or_short_tracks_never_start() {
        assert!(!should_start_crossfade(10_000, Some(10_000), 0));
        assert!(!should_start_crossfade(1_000, Some(1_500), 5_000));
    }

    #[test]
    fn progress_is_zero_before_cue_and_one_after_end() {
        assert_eq!(fade_progress(50_000, 60_000, 5_000), 0.0);
        assert_eq!(fade_progress(55_000, 60_000, 5_000), 0.0);
        assert!((fade_progress(57_500, 60_000, 5_000) - 0.5).abs() < 1e-6);
        assert_eq!(fade_progress(60_000, 60_000, 5_000), 1.0);
        assert_eq!(fade_progress(90_000, 60_000, 5_000), 1.0);
    }

    #[test]
    fn automix_duration_wins_and_is_floor_clamped() {
        assert_eq!(effective_duration_ms(5_000, Some(8_000)), 8_000);
        assert_eq!(effective_duration_ms(5_000, None), 5_000);
        assert_eq!(effective_duration_ms(0, Some(500)), MIN_DURATION_MS);
    }
}

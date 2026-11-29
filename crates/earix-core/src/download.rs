//! Download state machine and filesystem reconciliation (v1.1 §4.14, C12).
//!
//! The reference derived state from a pair of Media3 downloads, so a video-only
//! completion reported "downloading" forever. Here each kind has its own state
//! and the item state is a function of the kinds.

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Kind {
    Audio,
    Video,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KindState {
    Queued,
    Preparing,
    Downloading,
    Verifying,
    Completed,
    Failed,
    Missing,
    Quarantined,
}

impl KindState {
    pub fn is_terminal(self) -> bool {
        matches!(
            self,
            Self::Completed | Self::Failed | Self::Missing | Self::Quarantined
        )
    }

    pub fn is_progress(self) -> bool {
        matches!(
            self,
            Self::Queued | Self::Preparing | Self::Downloading | Self::Verifying
        )
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ItemState {
    NotDownloaded,
    InProgress,
    Downloaded,
    Failed,
    Missing,
}

/// Combine per-kind states into the item's user-visible state.
pub fn combine(audio: Option<KindState>, video: Option<KindState>) -> ItemState {
    let states: Vec<KindState> = [audio, video].into_iter().flatten().collect();
    if states.is_empty() {
        return ItemState::NotDownloaded;
    }
    if states.contains(&KindState::Missing) {
        return ItemState::Missing;
    }
    if states.contains(&KindState::Failed) {
        // A failure only matters when nothing completed successfully.
        return if states.contains(&KindState::Completed) {
            ItemState::InProgress
        } else {
            ItemState::Failed
        };
    }
    if states.iter().all(|s| *s == KindState::Completed) {
        return ItemState::Downloaded;
    }
    ItemState::InProgress
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReconcileAction {
    /// Row and file agree.
    Keep,
    /// Row exists, file does not: reset to `Missing`, offer re-download.
    MarkMissing,
    /// File exists, no row: surface it, never delete it.
    Quarantine,
}

/// Decide what to do for one downloaded artefact.
pub fn reconcile(row_exists: bool, file_exists: bool) -> ReconcileAction {
    match (row_exists, file_exists) {
        (true, true) => ReconcileAction::Keep,
        (true, false) => ReconcileAction::MarkMissing,
        (false, true) => ReconcileAction::Quarantine,
        (false, false) => ReconcileAction::Keep,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn video_only_completion_is_downloaded() {
        assert_eq!(
            combine(Some(KindState::Completed), Some(KindState::Completed)),
            ItemState::Downloaded
        );
        assert_eq!(
            combine(None, Some(KindState::Completed)),
            ItemState::Downloaded
        );
        assert_eq!(
            combine(Some(KindState::Completed), None),
            ItemState::Downloaded
        );
    }

    #[test]
    fn in_flight_pair_is_in_progress() {
        assert_eq!(
            combine(Some(KindState::Downloading), Some(KindState::Preparing)),
            ItemState::InProgress
        );
        assert_eq!(
            combine(Some(KindState::Queued), None),
            ItemState::InProgress
        );
    }

    #[test]
    fn failure_without_success_is_failed() {
        assert_eq!(combine(Some(KindState::Failed), None), ItemState::Failed);
        assert_eq!(
            combine(Some(KindState::Failed), Some(KindState::Failed)),
            ItemState::Failed
        );
    }

    #[test]
    fn partial_failure_after_success_is_not_reported_as_complete_but_usable() {
        assert_eq!(
            combine(Some(KindState::Failed), Some(KindState::Completed)),
            ItemState::InProgress
        );
    }

    #[test]
    fn missing_wins_over_completed() {
        assert_eq!(
            combine(Some(KindState::Completed), Some(KindState::Missing)),
            ItemState::Missing
        );
    }

    #[test]
    fn no_kinds_is_not_downloaded() {
        assert_eq!(combine(None, None), ItemState::NotDownloaded);
    }

    #[test]
    fn reconciliation_never_deletes_a_file() {
        assert_eq!(reconcile(true, true), ReconcileAction::Keep);
        assert_eq!(reconcile(true, false), ReconcileAction::MarkMissing);
        assert_eq!(reconcile(false, true), ReconcileAction::Quarantine);
        assert_eq!(reconcile(false, false), ReconcileAction::Keep);
    }
}

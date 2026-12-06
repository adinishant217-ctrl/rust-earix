//! The playback queue.
//!
//! Contract (audit §5.2, v1.1 §5.2): every operation is one atomic mutation that
//! bumps [`Revision`]; there is no `add` that silently replaces, and shuffle is
//! an explicit order rather than a continuation string.
//!
//! Shuffle uses a deterministic xorshift seeded from the queue, so a restored
//! queue reproduces the same order without persisting a permutation per track.

use crate::error::CoreError;
use crate::ids::VideoId;
use crate::Revision;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Repeat {
    #[default]
    Off,
    All,
    One,
}

impl Repeat {
    pub fn parse(raw: &str) -> Result<Self, CoreError> {
        match raw {
            "off" => Ok(Self::Off),
            "all" => Ok(Self::All),
            "one" => Ok(Self::One),
            other => Err(CoreError::InvalidRepeat(other.to_owned())),
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Off => "off",
            Self::All => "all",
            Self::One => "one",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QueueItem {
    pub video_id: VideoId,
    pub title: String,
    pub artist: String,
    pub duration_ms: Option<u64>,
}

impl QueueItem {
    pub fn new(video_id: VideoId) -> Self {
        Self {
            video_id,
            title: String::new(),
            artist: String::new(),
            duration_ms: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Queue {
    items: Vec<QueueItem>,
    order: Vec<usize>,
    cursor: usize,
    repeat: Repeat,
    shuffle: bool,
    seed: u64,
    revision: Revision,
}

impl Queue {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn revision(&self) -> Revision {
        self.revision
    }

    pub fn items(&self) -> &[QueueItem] {
        &self.items
    }

    pub fn len(&self) -> usize {
        self.items.len()
    }

    pub fn is_empty(&self) -> bool {
        self.items.is_empty()
    }

    pub fn repeat(&self) -> Repeat {
        self.repeat
    }

    pub fn shuffle(&self) -> bool {
        self.shuffle
    }

    /// The index into [`Queue::items`] of the current track.
    pub fn current_index(&self) -> Option<usize> {
        self.order.get(self.cursor).copied()
    }

    pub fn current(&self) -> Option<&QueueItem> {
        self.current_index().and_then(|i| self.items.get(i))
    }

    /// The upcoming item in play order, if any.
    pub fn peek_next(&self) -> Option<usize> {
        self.order.get(self.cursor + 1).copied().or_else(|| {
            (self.repeat == Repeat::All && !self.order.is_empty()).then_some(self.order[0])
        })
    }

    /// Replace the whole queue and start at `start`.
    pub fn replace(&mut self, items: Vec<QueueItem>, start: usize) -> Result<(), CoreError> {
        if items.is_empty() {
            return Err(CoreError::QueueEmpty);
        }
        if start >= items.len() {
            return Err(CoreError::IndexOutOfBounds {
                index: start,
                len: items.len(),
            });
        }
        self.items = items;
        self.seed = self.seed.wrapping_add(0x9E37_79B9_7F4A_7C15);
        self.rebuild_order(start);
        self.revision = self.revision.next();
        Ok(())
    }

    pub fn append(&mut self, items: Vec<QueueItem>) -> Result<(), CoreError> {
        if items.is_empty() {
            return Ok(());
        }
        let was_empty = self.items.is_empty();
        let first_new = self.items.len();
        self.items.extend(items);
        if was_empty {
            self.cursor = 0;
        }
        self.rebuild_order_preserving_current(Some(first_new));
        self.revision = self.revision.next();
        Ok(())
    }

    pub fn insert_next(&mut self, item: QueueItem) -> Result<(), CoreError> {
        let at = self.current_index().map_or(self.items.len(), |i| i + 1);
        self.insert_at_index(at, vec![item])
    }

    pub fn insert_at(&mut self, index: usize, item: QueueItem) -> Result<(), CoreError> {
        self.insert_at_index(index, vec![item])
    }

    fn insert_at_index(&mut self, index: usize, items: Vec<QueueItem>) -> Result<(), CoreError> {
        if index > self.items.len() {
            return Err(CoreError::IndexOutOfBounds {
                index,
                len: self.items.len(),
            });
        }
        if items.is_empty() {
            return Ok(());
        }
        let current = self.current_index();
        let added = items.len();
        for (offset, item) in items.into_iter().enumerate() {
            self.items.insert(index + offset, item);
        }
        // Remap the existing order, keeping the current track current.
        let mut order: Vec<usize> = self
            .order
            .iter()
            .map(|&i| if i >= index { i + added } else { i })
            .collect();
        for k in 0..added {
            order.insert(index + k, index + k);
        }
        self.order = order;
        if let Some(c) = current {
            self.cursor = self.order.iter().position(|&i| i == c).unwrap_or(0);
        }
        self.revision = self.revision.next();
        Ok(())
    }

    pub fn remove_at(&mut self, index: usize) -> Result<Option<QueueItem>, CoreError> {
        if index >= self.items.len() {
            return Err(CoreError::IndexOutOfBounds {
                index,
                len: self.items.len(),
            });
        }
        let removed = self.items.remove(index);
        let was_current = self.current_index() == Some(index);
        self.order.retain(|&i| i != index);
        for i in self.order.iter_mut() {
            if *i > index {
                *i -= 1;
            }
        }
        if self.items.is_empty() {
            self.order.clear();
            self.cursor = 0;
        } else if was_current {
            self.cursor = self.cursor.min(self.order.len().saturating_sub(1));
        } else if let Some(c) = self.current_index() {
            self.cursor = self.order.iter().position(|&i| i == c).unwrap_or(0);
        }
        self.revision = self.revision.next();
        Ok(Some(removed))
    }

    pub fn remove_by_id(&mut self, video_id: &VideoId) -> Result<Option<QueueItem>, CoreError> {
        match self.items.iter().position(|i| &i.video_id == video_id) {
            Some(index) => self.remove_at(index),
            None => Err(CoreError::UnknownItem(video_id.to_string())),
        }
    }

    pub fn move_item(&mut self, from: usize, to: usize) -> Result<(), CoreError> {
        if from >= self.items.len() || to >= self.items.len() {
            return Err(CoreError::IndexOutOfBounds {
                index: from.max(to),
                len: self.items.len(),
            });
        }
        if from == to {
            return Ok(());
        }
        // Capture the current item's *position*, then remap it, so the item
        // follows the move rather than whichever track lands on the old index.
        let current_before = self.current_index();
        let item = self.items.remove(from);
        self.items.insert(to, item);
        let remap = |i: usize| -> usize {
            if i == from {
                to
            } else if from < to && i > from && i <= to {
                i - 1
            } else if to < from && i >= to && i < from {
                i + 1
            } else {
                i
            }
        };
        let new_current = current_before.map(remap);
        if self.shuffle {
            // Shuffle keeps its own order; only the indices shift.
            self.order = self.order.iter().map(|&i| remap(i)).collect();
            if let Some(c) = new_current {
                self.cursor = self.order.iter().position(|&i| i == c).unwrap_or(0);
            }
        } else {
            // Unshuffled, the list *is* the play order, so a move reorders playback.
            self.order = (0..self.items.len()).collect();
            if let Some(c) = new_current {
                self.cursor = c.min(self.order.len().saturating_sub(1));
            }
        }
        self.revision = self.revision.next();
        Ok(())
    }

    pub fn clear(&mut self) {
        self.items.clear();
        self.order.clear();
        self.cursor = 0;
        self.revision = self.revision.next();
    }

    /// Move to `index` in item order.
    pub fn play_at(&mut self, index: usize) -> Result<usize, CoreError> {
        if index >= self.items.len() {
            return Err(CoreError::IndexOutOfBounds {
                index,
                len: self.items.len(),
            });
        }
        self.cursor =
            self.order
                .iter()
                .position(|&i| i == index)
                .ok_or(CoreError::IndexOutOfBounds {
                    index,
                    len: self.items.len(),
                })?;
        self.revision = self.revision.next();
        Ok(index)
    }

    pub fn set_repeat(&mut self, repeat: Repeat) {
        self.repeat = repeat;
        self.revision = self.revision.next();
    }

    pub fn set_shuffle(&mut self, shuffle: bool) {
        if self.shuffle == shuffle {
            return;
        }
        self.shuffle = shuffle;
        let current = self.current_index().unwrap_or(0);
        self.rebuild_order(current);
        self.revision = self.revision.next();
    }

    /// Advance per repeat mode. Returns the new current item index.
    ///
    /// `Repeat::One` keeps the current item; `Off` at the end returns `None`
    /// without moving; `All` wraps.
    pub fn advance(&mut self) -> Option<usize> {
        if self.order.is_empty() {
            return None;
        }
        if self.repeat == Repeat::One {
            return self.current_index();
        }
        if self.cursor + 1 < self.order.len() {
            self.cursor += 1;
        } else if self.repeat == Repeat::All {
            self.cursor = 0;
        } else {
            return None;
        }
        self.revision = self.revision.next();
        self.current_index()
    }

    pub fn previous(&mut self) -> Option<usize> {
        if self.order.is_empty() {
            return None;
        }
        if self.cursor > 0 {
            self.cursor -= 1;
        } else if self.repeat == Repeat::All {
            self.cursor = self.order.len() - 1;
        } else {
            return None;
        }
        self.revision = self.revision.next();
        self.current_index()
    }

    fn rebuild_order(&mut self, start: usize) {
        let n = self.items.len();
        if n == 0 {
            self.order.clear();
            self.cursor = 0;
            return;
        }
        if self.shuffle {
            let mut rest: Vec<usize> = (0..n).filter(|&i| i != start).collect();
            deterministic_shuffle(&mut rest, self.seed.wrapping_add(n as u64));
            self.order = Vec::with_capacity(n);
            self.order.push(start);
            self.order.extend(rest);
            self.cursor = 0;
        } else {
            self.order = (0..n).collect();
            self.cursor = start;
        }
    }

    fn rebuild_order_preserving_current(&mut self, _first_new: Option<usize>) {
        let current = self
            .current_index()
            .or_else(|| self.items.len().checked_sub(1));
        if let Some(c) = current {
            if self.shuffle {
                let n = self.items.len();
                let mut rest: Vec<usize> = (0..n).filter(|&i| i != c).collect();
                deterministic_shuffle(&mut rest, self.seed.wrapping_add(n as u64));
                self.order = Vec::with_capacity(n);
                self.order.push(c);
                self.order.extend(rest);
                self.cursor = 0;
                return;
            }
            self.order = (0..self.items.len()).collect();
            self.cursor = c;
        }
    }
}

fn deterministic_shuffle(values: &mut [usize], seed: u64) {
    let mut state = seed | 1;
    for i in (1..values.len()).rev() {
        state ^= state << 13;
        state ^= state >> 7;
        state ^= state << 17;
        let j = (state % (i as u64 + 1)) as usize;
        values.swap(i, j);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn item(id: &str) -> QueueItem {
        QueueItem::new(VideoId::parse(id).unwrap())
    }

    fn queue(ids: &[&str]) -> Queue {
        let mut q = Queue::new();
        q.replace(ids.iter().map(|i| item(i)).collect(), 0).unwrap();
        q
    }

    #[test]
    fn replace_starts_at_requested_index() {
        let mut q = Queue::new();
        q.replace(
            vec![item("aaaaaaaa"), item("bbbbbbbb"), item("cccccccc")],
            1,
        )
        .unwrap();
        assert_eq!(q.current().unwrap().video_id.as_str(), "bbbbbbbb");
        assert_eq!(q.len(), 3);
    }

    #[test]
    fn replace_rejects_empty_and_out_of_range() {
        let mut q = Queue::new();
        assert_eq!(q.replace(vec![], 0), Err(CoreError::QueueEmpty));
        assert!(q.replace(vec![item("aaaaaaaa")], 5).is_err());
    }

    #[test]
    fn append_keeps_current_and_grows_queue() {
        let mut q = queue(&["aaaaaaaa"]);
        let rev = q.revision();
        q.append(vec![item("bbbbbbbb"), item("cccccccc")]).unwrap();
        assert_eq!(q.current().unwrap().video_id.as_str(), "aaaaaaaa");
        assert_eq!(q.len(), 3);
        assert!(q.revision() > rev);
    }

    #[test]
    fn insert_next_lands_after_current_in_play_order() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb"]);
        q.insert_next(item("cccccccc")).unwrap();
        let order: Vec<&str> = q
            .order
            .iter()
            .map(|&i| q.items[i].video_id.as_str())
            .collect();
        assert_eq!(order, vec!["aaaaaaaa", "cccccccc", "bbbbbbbb"]);
    }

    #[test]
    fn remove_current_advances_to_following_item() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb", "cccccccc"]);
        q.play_at(1).unwrap();
        q.remove_at(1).unwrap();
        assert_eq!(q.current().unwrap().video_id.as_str(), "cccccccc");
        assert_eq!(q.len(), 2);
    }

    #[test]
    fn remove_by_id_rejects_unknown() {
        let mut q = queue(&["aaaaaaaa"]);
        let unknown = VideoId::parse("zzzzzzzz").unwrap();
        assert_eq!(
            q.remove_by_id(&unknown),
            Err(CoreError::UnknownItem("zzzzzzzz".to_owned()))
        );
    }

    #[test]
    fn move_item_reorders_and_tracks_current() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb", "cccccccc"]);
        q.play_at(0).unwrap();
        q.move_item(0, 2).unwrap();
        assert_eq!(q.current().unwrap().video_id.as_str(), "aaaaaaaa");
        let order: Vec<&str> = q
            .order
            .iter()
            .map(|&i| q.items[i].video_id.as_str())
            .collect();
        assert_eq!(order, vec!["bbbbbbbb", "cccccccc", "aaaaaaaa"]);
    }

    #[test]
    fn repeat_off_stops_at_end() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb"]);
        assert_eq!(
            q.advance().map(|i| q.items[i].video_id.to_string()),
            Some("bbbbbbbb".into())
        );
        assert_eq!(q.advance(), None);
        assert_eq!(q.current().unwrap().video_id.as_str(), "bbbbbbbb");
    }

    #[test]
    fn repeat_all_wraps() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb"]);
        q.set_repeat(Repeat::All);
        q.advance();
        assert_eq!(
            q.advance().map(|i| q.items[i].video_id.to_string()),
            Some("aaaaaaaa".into())
        );
    }

    #[test]
    fn repeat_one_keeps_current() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb"]);
        q.set_repeat(Repeat::One);
        assert_eq!(
            q.advance().map(|i| q.items[i].video_id.to_string()),
            Some("aaaaaaaa".into())
        );
    }

    #[test]
    fn shuffle_is_deterministic_and_keeps_current() {
        let ids = ["aaaaaaaa", "bbbbbbbb", "cccccccc", "dddddddd", "eeeeeeee"];
        let mut a = queue(&ids);
        let mut b = queue(&ids);
        a.set_shuffle(true);
        b.set_shuffle(true);
        assert_eq!(a.order, b.order);
        b.play_at(2).unwrap();
        assert_eq!(b.current_index(), Some(2));
        let mut seen = b.order.clone();
        seen.sort_unstable();
        assert_eq!(seen, vec![0, 1, 2, 3, 4]);
    }

    #[test]
    fn play_at_follows_shuffle_order() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb", "cccccccc"]);
        q.set_shuffle(true);
        q.play_at(1).unwrap();
        assert_eq!(q.current_index(), Some(1));
        q.set_shuffle(false);
        assert_eq!(q.current_index(), Some(1));
    }

    #[test]
    fn replace_preserves_repeat_and_shuffle() {
        let mut q = queue(&["aaaaaaaa", "bbbbbbbb"]);
        q.set_repeat(Repeat::All);
        q.set_shuffle(true);
        q.replace(
            vec![item("cccccccc"), item("dddddddd"), item("eeeeeeee")],
            2,
        )
        .unwrap();
        assert_eq!(q.repeat(), Repeat::All);
        assert!(q.shuffle());
        assert_eq!(q.len(), 3);
        assert_eq!(q.current().unwrap().video_id.as_str(), "eeeeeeee");
    }

    #[test]
    fn append_after_replace_keeps_current_and_appended_items() {
        let mut q = queue(&["aaaaaaaa"]);
        q.replace(vec![item("bbbbbbbb"), item("cccccccc")], 1)
            .unwrap();
        q.append(vec![item("dddddddd")]).unwrap();
        assert_eq!(q.len(), 3);
        assert_eq!(q.current().unwrap().video_id.as_str(), "cccccccc");
        assert_eq!(q.items()[2].video_id.as_str(), "dddddddd");
    }

    #[test]
    fn clear_resets_everything() {
        let mut q = queue(&["aaaaaaaa"]);
        q.clear();
        assert!(q.is_empty());
        assert_eq!(q.current_index(), None);
        assert_eq!(q.advance(), None);
    }
}

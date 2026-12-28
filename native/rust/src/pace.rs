//! Watches how evenly frames arrive and says when a TV cannot keep up.

/// Frames per verdict, about two and a half seconds of movement.
pub const WINDOW: usize = 150;

#[derive(Debug, PartialEq, Clone, Copy)]
pub struct Report {
    /// Share of frames that came too late for the screen, 0 to 1.
    pub late: f32,
    /// Half of all frames were at least this quick, in seconds.
    pub median: f32,
    /// Nine of ten were.
    pub slow: f32,
}

pub struct Pace {
    frames: [f32; WINDOW],
    count: usize,
}

impl Pace {
    pub const fn new() -> Self {
        Pace { frames: [0.0; WINDOW], count: 0 }
    }

    pub fn reset(&mut self) {
        self.count = 0;
    }

    /// Adds one frame. `period` is how long the screen shows a picture: a TV set to 24 or 50 Hz is
    /// not slow, and one at 120 Hz that manages 60 is still smooth.
    pub fn push(&mut self, seconds: f32, period: f32) -> Option<Report> {
        self.frames[self.count] = seconds;
        self.count += 1;
        if self.count < WINDOW {
            return None;
        }
        self.count = 0;
        let limit = period.clamp(1.0 / 60.0, 0.05) * 1.56;
        let late = self.frames.iter().filter(|f| **f > limit).count() as f32 / WINDOW as f32;
        self.frames.sort_by(f32::total_cmp);
        Some(Report { late, median: self.frames[WINDOW / 2], slow: self.frames[WINDOW * 9 / 10] })
    }
}

impl Default for Pace {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(frame: impl Fn(usize) -> f32, hertz: f32) -> Report {
        let mut p = Pace::new();
        (0..WINDOW).filter_map(|i| p.push(frame(i), 1.0 / hertz)).last().unwrap()
    }

    #[test]
    fn an_even_screen_is_never_late() {
        for hertz in [24.0, 50.0, 60.0] {
            assert_eq!(run(|_| 1.0 / hertz, hertz).late, 0.0);
        }
        assert_eq!(run(|_| 1.0 / 60.0, 120.0).late, 0.0);
    }

    #[test]
    fn dropped_frames_count() {
        let r = run(|i| if i % 2 == 0 { 0.033 } else { 0.0166 }, 60.0);
        assert!((r.late - 0.5).abs() < 0.01);
        assert!(r.slow > 0.03);
    }

    #[test]
    fn starts_over_after_a_verdict() {
        let mut p = Pace::new();
        let n = (0..WINDOW * 3).filter(|_| p.push(0.016, 0.016).is_some()).count();
        assert_eq!(n, 3);
    }
}

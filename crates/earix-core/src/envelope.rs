//! Crossfade envelope (v1.1 §4.5, §5.4).
//!
//! One pure function shared by both platforms. Equal-power gains keep acoustic
//! power constant; the filter sweep is a sigmoid in time and exponential in
//! frequency, matching the reference's audible shape.

/// Normalised fade position, 0.0 (outgoing only) ..= 1.0 (incoming only).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Envelope {
    pub out_gain: f32,
    pub in_gain: f32,
    /// Low-pass cutoff for the outgoing track, Hz.
    pub lpf_hz: f32,
    /// High-pass cutoff for the incoming track, Hz.
    pub hpf_hz: f32,
}

pub const LPF_START_HZ: f32 = 20_000.0;
pub const LPF_END_HZ: f32 = 200.0;
pub const HPF_START_HZ: f32 = 8_000.0;
pub const HPF_END_HZ: f32 = 20.0;

/// Equal-power envelope without the DJ filter sweep.
pub fn equal_power(progress: f32) -> Envelope {
    envelope(progress, false)
}

/// Envelope with the optional sweep.
pub fn envelope(progress: f32, sweep: bool) -> Envelope {
    let p = progress.clamp(0.0, 1.0);
    let theta = p * std::f32::consts::FRAC_PI_2;
    let (lpf_hz, hpf_hz) = if sweep {
        let shaped = smoothstep(p);
        (
            exp_interp(LPF_START_HZ, LPF_END_HZ, shaped),
            exp_interp(HPF_START_HZ, HPF_END_HZ, shaped),
        )
    } else {
        (LPF_START_HZ, HPF_START_HZ)
    };
    Envelope {
        out_gain: theta.cos(),
        in_gain: theta.sin(),
        lpf_hz,
        hpf_hz,
    }
}

/// Exponential interpolation between two positive frequencies.
pub fn exp_interp(from: f32, to: f32, t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    from * (to / from).powf(t)
}

/// Smoothstep, used to front-load the perceptual sweep.
pub fn smoothstep(t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn endpoints_are_pure() {
        let start = equal_power(0.0);
        assert!((start.out_gain - 1.0).abs() < 1e-6);
        assert!(start.in_gain.abs() < 1e-6);

        let end = equal_power(1.0);
        assert!(end.out_gain.abs() < 1e-6);
        assert!((end.in_gain - 1.0).abs() < 1e-6);
    }

    #[test]
    fn power_stays_constant() {
        for i in 0..=100 {
            let e = equal_power(i as f32 / 100.0);
            let power = e.out_gain * e.out_gain + e.in_gain * e.in_gain;
            assert!((power - 1.0).abs() < 1e-5, "power drifted at {i}: {power}");
        }
    }

    #[test]
    fn progress_is_clamped() {
        assert_eq!(equal_power(-1.0), equal_power(0.0));
        assert_eq!(equal_power(2.0), equal_power(1.0));
    }

    #[test]
    fn sweep_moves_from_wide_to_narrow() {
        let a = envelope(0.0, true);
        let b = envelope(1.0, true);
        assert!((a.lpf_hz - LPF_START_HZ).abs() < 1.0);
        assert!((b.lpf_hz - LPF_END_HZ).abs() < 1.0);
        assert!((a.hpf_hz - HPF_START_HZ).abs() < 1.0);
        assert!((b.hpf_hz - HPF_END_HZ).abs() < 1.0);
        // Monotonic and strictly decreasing for the low-pass.
        let mut last = f32::MAX;
        for i in 0..=20 {
            let e = envelope(i as f32 / 20.0, true);
            assert!(e.lpf_hz < last);
            last = e.lpf_hz;
        }
    }

    #[test]
    fn exp_interp_hits_both_ends() {
        assert!((exp_interp(1000.0, 100.0, 0.0) - 1000.0).abs() < 1e-3);
        assert!((exp_interp(1000.0, 100.0, 1.0) - 100.0).abs() < 1e-3);
    }
}

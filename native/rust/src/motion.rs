//! The animation engine: every spring of the interface, moved once per frame in one call.
//!
//! The usual way is to add up many tiny steps, which costs more the longer a frame took and drifts
//! when frames are dropped. A damped spring has an exact solution, so one evaluation gives the
//! same place after one long frame as after two short ones, and it can never blow up.
//!
//! Springs lie next to one another in plain memory shared with Kotlin (`core/Motion.kt`); nothing
//! is allocated and nothing is copied while things move.

/// Floats per spring: value, velocity, target, response, damping, at rest (1) or moving (0).
pub const SPRING: usize = 6;

/// Floats per body: five springs of value, velocity and target, then what they add up to:
/// stretch across x and y, offset x and y, at rest.
pub const BODY: usize = 20;

/// Response and damping of a body's springs: stretch x, stretch y, press, shove x, shove y.
const JELLY: [(f32, f32); 5] = [(0.46, 0.36), (0.46, 0.36), (0.30, 0.50), (0.42, 0.42), (0.42, 0.42)];

/// With Reduce Motion everything arrives quickly and nothing swings.
const CALM: (f32, f32) = (0.16, 1.0);

/// Value and velocity of a spring `dt` seconds later.
pub fn advance(value: f32, velocity: f32, target: f32, response: f32, damping: f32, dt: f32) -> (f32, f32) {
    let w = std::f32::consts::TAU / response.max(0.01);
    let z = damping.max(0.0);
    let x = value - target;
    let decay = (-z * w * dt).exp();
    let (nx, nv) = if (z - 1.0).abs() < 1e-3 {
        let b = velocity + w * x;
        (decay * (x + b * dt), decay * (velocity - w * b * dt))
    } else {
        let wd = w * (1.0 - z * z).abs().sqrt();
        let (s, c) = if z < 1.0 { (wd * dt).sin_cos() } else { ((wd * dt).sinh(), (wd * dt).cosh()) };
        (
            decay * (x * c + (velocity + z * w * x) / wd * s),
            decay * (velocity * c - (w * w * x + z * w * velocity) / wd * s),
        )
    };
    (target + nx, nv)
}

/// Too close to its target to be seen moving.
fn rests(value: f32, velocity: f32, target: f32) -> bool {
    let size = target.abs().max(1.0);
    (target - value).abs() < 0.0015 * size && velocity.abs() < 0.02 * size
}

/// Moves one spring in place and tells whether it has arrived.
fn step(s: &mut [f32], (response, damping): (f32, f32), dt: f32) -> bool {
    let (value, velocity) = advance(s[0], s[1], s[2], response, damping, dt);
    // A number that is not one would stay on screen forever.
    let done = !value.is_finite() || !velocity.is_finite() || rests(value, velocity, s[2]);
    s[0] = if done { s[2] } else { value };
    s[1] = if done { 0.0 } else { velocity };
    done
}

pub fn springs(lane: &mut [f32], dt: f32, calm: bool) {
    for s in lane.chunks_exact_mut(SPRING) {
        let kind = if calm { CALM } else { (s[3], s[4]) };
        s[5] = step(s, kind, dt) as u8 as f32;
    }
}

/// What a drop of liquid does: longer along its motion, thinner across it, so its volume stays.
pub fn bodies(lane: &mut [f32], dt: f32, calm: bool) {
    for b in lane.chunks_exact_mut(BODY) {
        let mut rest = true;
        for (i, kind) in JELLY.iter().enumerate() {
            rest &= step(&mut b[3 * i..3 * i + 3], if calm { CALM } else { *kind }, dt);
        }
        let x = (b[0] * 0.55).clamp(-0.14, 0.14);
        let y = (b[3] * 0.55).clamp(-0.14, 0.14);
        let sink = 1.0 - b[6] * 0.09;
        b[15] = sink * (1.0 + x) / (1.0 + y * 0.7).max(0.6);
        b[16] = sink * (1.0 + y) / (1.0 + x * 0.7).max(0.6);
        b[17] = b[9];
        b[18] = b[12];
        b[19] = rest as u8 as f32;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The old way, with steps so small that they are as good as exact.
    fn slow(mut x: f32, mut v: f32, target: f32, response: f32, z: f32, time: f32) -> (f32, f32) {
        let w = std::f64::consts::TAU / response as f64;
        let (mut a, mut b) = (x as f64, v as f64);
        let n = (time * 200_000.0) as usize;
        for _ in 0..n {
            b += (w * w * (target as f64 - a) - 2.0 * z as f64 * w * b) * (time as f64 / n as f64);
            a += b * (time as f64 / n as f64);
        }
        x = a as f32;
        v = b as f32;
        (x, v)
    }

    #[test]
    fn agrees_with_small_steps() {
        for z in [0.36, 0.72, 0.9995, 1.0, 1.4] {
            for time in [0.004, 0.016, 0.05, 0.2] {
                let (x, v) = advance(0.2, 3.0, 1.0, 0.36, z, time);
                let (ex, ev) = slow(0.2, 3.0, 1.0, 0.36, z, time);
                assert!((x - ex).abs() < 0.003, "damping {z} after {time}: {x} instead of {ex}");
                assert!((v - ev).abs() < 0.06, "damping {z} after {time}: speed {v} instead of {ev}");
            }
        }
    }

    #[test]
    fn one_long_frame_equals_many_short_ones() {
        let long = advance(0.0, 0.0, 1.0, 0.4, 0.6, 0.096);
        let mut short = (0.0, 0.0);
        for _ in 0..12 {
            short = advance(short.0, short.1, 1.0, 0.4, 0.6, 0.008);
        }
        assert!((long.0 - short.0).abs() < 1e-3 && (long.1 - short.1).abs() < 1e-2);
    }

    #[test]
    fn arrives_and_stays() {
        let mut lane = vec![0.0, 0.0, 1.0, 0.36, 0.7, 0.0, 500.0, 0.0, 0.0, 0.5, 1.0, 0.0];
        let mut over = 0.0f32;
        for _ in 0..240 {
            springs(&mut lane, 1.0 / 60.0, false);
            over = over.max(lane[0]);
        }
        assert!(over > 1.02, "a loose spring swings past its target");
        assert_eq!(&lane[0..2], &[1.0, 0.0]);
        assert_eq!(lane[5], 1.0);
        assert_eq!((lane[6], lane[11]), (0.0, 1.0));
    }

    #[test]
    fn reduced_motion_never_swings() {
        let mut lane = vec![0.0, 0.0, 1.0, 0.36, 0.3, 0.0];
        for _ in 0..60 {
            springs(&mut lane, 1.0 / 60.0, true);
            assert!(lane[0] <= 1.0);
        }
        assert_eq!(lane[5], 1.0);
    }

    #[test]
    fn a_broken_number_heals() {
        let mut lane = vec![f32::NAN, 0.0, 2.0, 0.36, 0.7, 0.0];
        springs(&mut lane, 0.016, false);
        assert_eq!((lane[0], lane[5]), (2.0, 1.0));
    }

    #[test]
    fn a_body_stretches_and_comes_back() {
        let mut b = vec![0.0; BODY];
        b[1] = 2.2;
        bodies(&mut b, 0.05, false);
        assert!(b[15] > 1.0 && b[16] < 1.0, "longer along x, thinner across");
        assert_eq!(b[19], 0.0);
        for _ in 0..400 {
            bodies(&mut b, 1.0 / 60.0, false);
        }
        assert_eq!(&b[15..20], &[1.0, 1.0, 0.0, 0.0, 1.0]);
    }
}

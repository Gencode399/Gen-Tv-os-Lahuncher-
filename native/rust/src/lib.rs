//! Gen TV OS core. Pure logic lives in the modules; this file is only the C ABI
//! that `native/cpp/bridge.cpp` calls from JNI.
pub mod kernel;
pub mod motion;
pub mod pace;
pub mod palette;
pub mod qr;
pub mod search;

use std::slice;
use std::sync::Mutex;

static PACE: Mutex<pace::Pace> = Mutex::new(pace::Pace::new());

unsafe fn text<'a>(ptr: *const u8, len: usize) -> &'a str {
    if ptr.is_null() {
        return "";
    }
    std::str::from_utf8(slice::from_raw_parts(ptr, len)).unwrap_or("")
}

/// Writes a `size * size` matrix (1 = dark) to `out` and returns `size`, or 0 on failure.
///
/// # Safety
/// `data` must point to `len` readable bytes and `out` to `cap` writable bytes.
#[no_mangle]
pub unsafe extern "C" fn gen_qr(data: *const u8, len: usize, out: *mut u8, cap: usize) -> i32 {
    if data.is_null() || out.is_null() {
        return 0;
    }
    match qr::encode(slice::from_raw_parts(data, len)) {
        Some(code) if code.modules.len() <= cap => {
            for (i, dark) in code.modules.iter().enumerate() {
                *out.add(i) = *dark as u8;
            }
            code.size as i32
        }
        _ => 0,
    }
}

/// Extracts up to `count` ARGB colours, most prominent first.
///
/// # Safety
/// `pixels` must point to `len` readable ARGB ints and `out` to `count` writable ints.
#[no_mangle]
pub unsafe extern "C" fn gen_palette(pixels: *const u32, len: usize, out: *mut u32, count: usize) -> i32 {
    if pixels.is_null() || out.is_null() || count == 0 {
        return 0;
    }
    let colors = palette::extract(slice::from_raw_parts(pixels, len), count);
    for (i, c) in colors.iter().enumerate() {
        *out.add(i) = *c;
    }
    colors.len() as i32
}

/// Fuzzy score of `candidate` for `query`; 0 means no match.
///
/// # Safety
/// Both pointers must reference the given number of readable bytes.
#[no_mangle]
pub unsafe extern "C" fn gen_score(q: *const u8, qlen: usize, c: *const u8, clen: usize) -> i32 {
    search::score(text(q, qlen), text(c, clen))
}

/// Moves `n` springs and `m` bodies by `dt` seconds. See `motion` for their layout.
///
/// # Safety
/// `springs` must point to `n * motion::SPRING` floats and `bodies` to `m * motion::BODY`, both
/// writable, aligned and used by nobody else during the call.
#[no_mangle]
pub unsafe extern "C" fn gen_motion(springs: *mut f32, n: usize, bodies: *mut f32, m: usize, dt: f32, calm: bool) {
    if !springs.is_null() && n > 0 {
        motion::springs(slice::from_raw_parts_mut(springs, n * motion::SPRING), dt, calm);
    }
    if !bodies.is_null() && m > 0 {
        motion::bodies(slice::from_raw_parts_mut(bodies, m * motion::BODY), dt, calm);
    }
}

/// Notes one frame. Returns 1 and fills `out` (late share, median, nine of ten) once enough came
/// together; a `seconds` of zero or less starts over.
///
/// # Safety
/// `out` must point to three writable floats.
#[no_mangle]
pub unsafe extern "C" fn gen_pace(seconds: f32, period: f32, out: *mut f32) -> i32 {
    let mut pace = PACE.lock().unwrap_or_else(|e| e.into_inner());
    if seconds <= 0.0 {
        pace.reset();
        return 0;
    }
    match pace.push(seconds, period) {
        Some(r) if !out.is_null() => {
            slice::from_raw_parts_mut(out, 3).copy_from_slice(&[r.late, r.median, r.slow]);
            1
        }
        _ => 0,
    }
}

/// Writes the starting order of `n` services to `out`. Returns `n`, or -1 when there is none.
///
/// # Safety
/// `needs` must point to `n` readable values and `out` to `n` writable ones.
#[no_mangle]
pub unsafe extern "C" fn gen_plan(needs: *const u64, n: usize, out: *mut i32) -> i32 {
    if needs.is_null() || out.is_null() || n == 0 {
        return if n == 0 { 0 } else { -1 };
    }
    match kernel::plan(slice::from_raw_parts(needs, n)) {
        Some(order) => {
            for (i, s) in order.iter().enumerate() {
                *out.add(i) = *s as i32;
            }
            n as i32
        }
        None => -1,
    }
}

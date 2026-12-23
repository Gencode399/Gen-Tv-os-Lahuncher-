//! Gen TV OS core. Pure logic lives in the modules; this file is only the C ABI
//! that `native/cpp/bridge.cpp` calls from JNI.
pub mod palette;
pub mod qr;
pub mod search;

use std::slice;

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

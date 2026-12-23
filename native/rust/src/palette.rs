//! Finds the colours an app banner is made of, for the Top Shelf backdrop and icon cards.

#[derive(Clone, Copy, Default)]
struct Bin {
    r: u64,
    g: u64,
    b: u64,
    n: u64,
}

pub fn extract(pixels: &[u32], count: usize) -> Vec<u32> {
    // 12-bit histogram: coarse enough to group shades, cheap enough for a TV box.
    let mut bins = vec![Bin::default(); 4096];
    for p in pixels {
        if p >> 24 < 128 {
            continue;
        }
        let (r, g, b) = ((p >> 16) & 255, (p >> 8) & 255, p & 255);
        let bin = &mut bins[((r >> 4) << 8 | (g >> 4) << 4 | b >> 4) as usize];
        bin.r += r as u64;
        bin.g += g as u64;
        bin.b += b as u64;
        bin.n += 1;
    }
    let mut ranked: Vec<(f64, [f64; 3])> = bins
        .iter()
        .filter(|b| b.n > 0)
        .map(|b| {
            let n = b.n as f64;
            let c = [b.r as f64 / n, b.g as f64 / n, b.b as f64 / n];
            let max = c[0].max(c[1]).max(c[2]);
            let min = c[0].min(c[1]).min(c[2]);
            let saturation = if max > 0.0 { (max - min) / max } else { 0.0 };
            // Prefer vivid colours, but let a dominant neutral still win.
            (n * (0.25 + saturation * (max / 255.0) * 2.0), c)
        })
        .collect();
    ranked.sort_by(|a, b| b.0.total_cmp(&a.0));

    let mut chosen: Vec<[f64; 3]> = Vec::new();
    for (_, c) in &ranked {
        let far = chosen.iter().all(|k| {
            let d: f64 = (0..3).map(|i| (k[i] - c[i]).powi(2)).sum();
            d > 45.0 * 45.0
        });
        if far {
            chosen.push(*c);
            if chosen.len() == count {
                break;
            }
        }
    }
    chosen
        .iter()
        .map(|c| 0xff00_0000 | (c[0] as u32) << 16 | (c[1] as u32) << 8 | c[2] as u32)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::extract;

    #[test]
    fn finds_dominant_and_accent() {
        let mut px = vec![0xffe50914u32; 700];
        px.extend(vec![0xff101010u32; 300]);
        px.extend(vec![0x00ffffffu32; 5000]); // transparent, must be ignored
        assert_eq!(extract(&px, 4), vec![0xffe50914, 0xff101010]);
    }

    #[test]
    fn empty_input() {
        assert!(extract(&[0u32; 16], 3).is_empty());
    }
}

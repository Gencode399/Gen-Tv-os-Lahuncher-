//! QR Code encoder: byte mode, error correction level M, versions 1 to 15.
//! Enough for a pairing URL, with no server or third-party library involved.

const ECC_PER_BLOCK: [usize; 15] = [10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24];
const BLOCKS: [usize; 15] = [1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10];

pub struct Code {
    pub size: usize,
    pub modules: Vec<bool>,
}

fn raw_modules(version: usize) -> usize {
    let mut n = (16 * version + 128) * version + 64;
    if version >= 2 {
        let align = version / 7 + 2;
        n -= (25 * align - 10) * align - 55;
        if version >= 7 {
            n -= 36;
        }
    }
    n
}

fn data_codewords(version: usize) -> usize {
    raw_modules(version) / 8 - ECC_PER_BLOCK[version - 1] * BLOCKS[version - 1]
}

fn gf_mul(x: u8, y: u8) -> u8 {
    let mut z = 0u32;
    for i in (0..8).rev() {
        z = (z << 1) ^ ((z >> 7) * 0x11d);
        z ^= ((y as u32 >> i) & 1) * x as u32;
    }
    z as u8
}

fn rs_divisor(degree: usize) -> Vec<u8> {
    let mut result = vec![0u8; degree];
    result[degree - 1] = 1;
    let mut root = 1u8;
    for _ in 0..degree {
        for j in 0..degree {
            result[j] = gf_mul(result[j], root);
            if j + 1 < degree {
                result[j] ^= result[j + 1];
            }
        }
        root = gf_mul(root, 2);
    }
    result
}

fn rs_remainder(data: &[u8], divisor: &[u8]) -> Vec<u8> {
    let mut result = vec![0u8; divisor.len()];
    for b in data {
        let factor = b ^ result.remove(0);
        result.push(0);
        for (r, d) in result.iter_mut().zip(divisor) {
            *r ^= gf_mul(*d, factor);
        }
    }
    result
}

fn codewords(data: &[u8], version: usize) -> Vec<u8> {
    let mut bits: Vec<bool> = Vec::new();
    let mut push = |value: usize, len: usize| {
        for i in (0..len).rev() {
            bits.push((value >> i) & 1 == 1);
        }
    };
    push(0b0100, 4);
    push(data.len(), if version < 10 { 8 } else { 16 });
    for b in data {
        push(*b as usize, 8);
    }
    let capacity = data_codewords(version) * 8;
    for _ in 0..4.min(capacity - bits.len()) {
        bits.push(false);
    }
    while bits.len() % 8 != 0 {
        bits.push(false);
    }
    let mut bytes: Vec<u8> = bits
        .chunks(8)
        .map(|c| c.iter().fold(0u8, |acc, b| acc << 1 | *b as u8))
        .collect();
    for pad in [0xecu8, 0x11].iter().cycle() {
        if bytes.len() >= capacity / 8 {
            break;
        }
        bytes.push(*pad);
    }

    // Split into blocks, add error correction, interleave.
    let blocks = BLOCKS[version - 1];
    let ecc_len = ECC_PER_BLOCK[version - 1];
    let raw = raw_modules(version) / 8;
    let short_blocks = blocks - raw % blocks;
    let short_data = raw / blocks - ecc_len;
    let divisor = rs_divisor(ecc_len);
    let mut parts: Vec<(Vec<u8>, Vec<u8>)> = Vec::new();
    let mut at = 0;
    for i in 0..blocks {
        let len = short_data + usize::from(i >= short_blocks);
        let block = bytes[at..at + len].to_vec();
        at += len;
        let ecc = rs_remainder(&block, &divisor);
        parts.push((block, ecc));
    }
    let mut out = Vec::with_capacity(raw);
    for i in 0..=short_data {
        for (d, _) in &parts {
            if let Some(b) = d.get(i) {
                out.push(*b);
            }
        }
    }
    for i in 0..ecc_len {
        for (_, e) in &parts {
            out.push(e[i]);
        }
    }
    out
}

struct Grid {
    version: usize,
    size: usize,
    dark: Vec<bool>,
    fixed: Vec<bool>,
}

impl Grid {
    fn new(version: usize) -> Self {
        let size = version * 4 + 17;
        let mut g = Grid {
            version,
            size,
            dark: vec![false; size * size],
            fixed: vec![false; size * size],
        };
        for i in 0..size {
            g.set(6, i, i % 2 == 0);
            g.set(i, 6, i % 2 == 0);
        }
        let last = size as i32 - 4;
        for (cx, cy) in [(3, 3), (last, 3), (3, last)] {
            for dy in -4i32..=4 {
                for dx in -4i32..=4 {
                    let (x, y) = (cx + dx, cy + dy);
                    if x >= 0 && y >= 0 && x < size as i32 && y < size as i32 {
                        let d = dx.abs().max(dy.abs());
                        g.set(x as usize, y as usize, d != 2 && d != 4);
                    }
                }
            }
        }
        let align = g.alignment();
        let n = align.len();
        for i in 0..n {
            for j in 0..n {
                if (i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0) {
                    continue;
                }
                for dy in -2i32..=2 {
                    for dx in -2i32..=2 {
                        let x = (align[i] as i32 + dx) as usize;
                        let y = (align[j] as i32 + dy) as usize;
                        g.set(x, y, dx.abs().max(dy.abs()) != 1);
                    }
                }
            }
        }
        g.format(0);
        g.version_bits();
        g
    }

    fn set(&mut self, x: usize, y: usize, dark: bool) {
        let i = y * self.size + x;
        self.dark[i] = dark;
        self.fixed[i] = true;
    }

    fn alignment(&self) -> Vec<usize> {
        if self.version == 1 {
            return Vec::new();
        }
        let n = self.version / 7 + 2;
        let step = (self.version * 8 + n * 3 + 5) / (n * 4 - 4) * 2;
        let mut result: Vec<usize> = (0..n - 1).map(|i| self.size - 7 - i * step).collect();
        result.push(6);
        result.reverse();
        result
    }

    fn format(&mut self, mask: u32) {
        // Level M has format bits 00.
        let mut rem = mask;
        for _ in 0..10 {
            rem = (rem << 1) ^ ((rem >> 9) * 0x537);
        }
        let bits = (mask << 10 | rem) ^ 0x5412;
        let bit = |i: usize| (bits >> i) & 1 == 1;
        for i in 0..6 {
            self.set(8, i, bit(i));
        }
        self.set(8, 7, bit(6));
        self.set(8, 8, bit(7));
        self.set(7, 8, bit(8));
        for i in 9..15 {
            self.set(14 - i, 8, bit(i));
        }
        let size = self.size;
        for i in 0..8 {
            self.set(size - 1 - i, 8, bit(i));
        }
        for i in 8..15 {
            self.set(8, size - 15 + i, bit(i));
        }
        self.set(8, size - 8, true);
    }

    fn version_bits(&mut self) {
        if self.version < 7 {
            return;
        }
        let mut rem = self.version as u32;
        for _ in 0..12 {
            rem = (rem << 1) ^ ((rem >> 11) * 0x1f25);
        }
        let bits = (self.version as u32) << 12 | rem;
        for i in 0..18 {
            let dark = (bits >> i) & 1 == 1;
            let (a, b) = (self.size - 11 + i % 3, i / 3);
            self.set(a, b, dark);
            self.set(b, a, dark);
        }
    }

    fn place(&mut self, data: &[u8]) {
        let mut i = 0;
        let mut right = self.size as i32 - 1;
        while right >= 1 {
            if right == 6 {
                right = 5;
            }
            for vert in 0..self.size {
                for j in 0..2 {
                    let x = (right - j) as usize;
                    let upward = (right + 1) & 2 == 0;
                    let y = if upward { self.size - 1 - vert } else { vert };
                    let at = y * self.size + x;
                    if !self.fixed[at] && i < data.len() * 8 {
                        self.dark[at] = (data[i / 8] >> (7 - i % 8)) & 1 == 1;
                        i += 1;
                    }
                }
            }
            right -= 2;
        }
    }

    fn mask(&mut self, mask: u32) {
        for y in 0..self.size {
            for x in 0..self.size {
                let invert = match mask {
                    0 => (x + y) % 2 == 0,
                    1 => y % 2 == 0,
                    2 => x % 3 == 0,
                    3 => (x + y) % 3 == 0,
                    4 => (x / 3 + y / 2) % 2 == 0,
                    5 => x * y % 2 + x * y % 3 == 0,
                    6 => (x * y % 2 + x * y % 3) % 2 == 0,
                    _ => ((x + y) % 2 + x * y % 3) % 2 == 0,
                };
                let at = y * self.size + x;
                self.dark[at] ^= invert && !self.fixed[at];
            }
        }
    }

    fn penalty(&self) -> usize {
        let n = self.size;
        let get = |a: usize, b: usize, flip: bool| {
            if flip {
                self.dark[a * n + b]
            } else {
                self.dark[b * n + a]
            }
        };
        let finder = [true, false, true, true, true, false, true, false, false, false, false];
        let mut score = 0;
        for flip in [false, true] {
            for line in 0..n {
                let mut run = 1;
                for i in 1..=n {
                    if i < n && get(i, line, flip) == get(i - 1, line, flip) {
                        run += 1;
                    } else {
                        if run >= 5 {
                            score += run - 2;
                        }
                        run = 1;
                    }
                }
                for start in 0..=n - finder.len() {
                    let hit = |rev: bool| {
                        (0..finder.len()).all(|k| {
                            let want = if rev { finder[finder.len() - 1 - k] } else { finder[k] };
                            get(start + k, line, flip) == want
                        })
                    };
                    score += 40 * (usize::from(hit(false)) + usize::from(hit(true)));
                }
            }
        }
        for y in 0..n - 1 {
            for x in 0..n - 1 {
                let c = self.dark[y * n + x];
                if c == self.dark[y * n + x + 1]
                    && c == self.dark[(y + 1) * n + x]
                    && c == self.dark[(y + 1) * n + x + 1]
                {
                    score += 3;
                }
            }
        }
        let dark = self.dark.iter().filter(|d| **d).count();
        let total = n * n;
        score + (dark * 20).abs_diff(total * 10) / total * 10
    }
}

pub fn encode(data: &[u8]) -> Option<Code> {
    let version = (1..=15).find(|v| {
        let header = 4 + if *v < 10 { 8 } else { 16 };
        header + data.len() * 8 <= data_codewords(*v) * 8
    })?;
    let mut grid = Grid::new(version);
    grid.place(&codewords(data, version));
    let mut best = (usize::MAX, 0);
    for m in 0..8 {
        grid.mask(m);
        grid.format(m);
        best = best.min((grid.penalty(), m));
        grid.mask(m); // XOR again to undo
    }
    grid.mask(best.1);
    grid.format(best.1);
    Some(Code { size: grid.size, modules: grid.dark })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_capacities() {
        // Data codewords at level M from ISO/IEC 18004.
        let expected = [16, 28, 44, 64, 86, 108, 124, 154, 182, 216, 254, 290, 334, 365, 415];
        for (i, n) in expected.iter().enumerate() {
            assert_eq!(data_codewords(i + 1), *n, "version {}", i + 1);
        }
    }

    #[test]
    fn picks_smallest_version() {
        assert_eq!(encode(b"http://10.0.2").unwrap().size, 21);
        assert_eq!(encode(&[b'a'; 26]).unwrap().size, 25);
        assert_eq!(encode(&[b'a'; 412]).unwrap().size, 77);
        assert!(encode(&[b'a'; 413]).is_none());
    }

    #[test]
    fn reed_solomon_known_vector() {
        // "HELLO WORLD" 1-M example used throughout the QR literature.
        let data = [32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17];
        let ecc = [196, 35, 39, 119, 235, 215, 231, 226, 93, 23];
        assert_eq!(rs_remainder(&data, &rs_divisor(10)), ecc);
    }

    /// Prints a matrix that CI feeds to an independent decoder.
    #[test]
    fn dump_for_external_decoder() {
        for text in ["http://192.168.1.42:41234/t/Zk3nQ9xW", "https://link.stremio.com/ABCD1234?gen=tv&lang=tr"] {
            let code = encode(text.as_bytes()).unwrap();
            println!("QR {text}");
            for row in code.modules.chunks(code.size) {
                println!("{}", row.iter().map(|d| if *d { '#' } else { '.' }).collect::<String>());
            }
        }
    }
}

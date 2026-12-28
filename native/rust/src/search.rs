//! Typo-tolerant app search. Folds Turkish and Latin diacritics so "muzik" finds "Müzik".

fn fold(s: &str) -> Vec<char> {
    let mut out = Vec::with_capacity(s.len());
    for ch in s.chars().flat_map(|c| c.to_lowercase()) {
        let mapped = match ch {
            'ı' | 'í' | 'ì' | 'î' | 'ï' => 'i',
            'ğ' => 'g',
            'ü' | 'ú' | 'ù' | 'û' => 'u',
            'ş' | 'ś' | 'š' => 's',
            'ö' | 'ó' | 'ò' | 'ô' | 'õ' | 'ø' => 'o',
            'ç' | 'ć' | 'č' => 'c',
            'á' | 'à' | 'â' | 'ä' | 'ã' | 'å' => 'a',
            'é' | 'è' | 'ê' | 'ë' | 'ę' => 'e',
            'ñ' | 'ń' => 'n',
            'ž' | 'ź' | 'ż' => 'z',
            'ł' => 'l',
            // "İ" lowercases to "i" plus a combining dot.
            '\u{300}'..='\u{36f}' => continue,
            other => other,
        };
        out.push(mapped);
    }
    out
}

fn distance(a: &[char], b: &[char]) -> usize {
    let mut prev: Vec<usize> = (0..=b.len()).collect();
    for (i, ca) in a.iter().enumerate() {
        let mut row = vec![i + 1];
        for (j, cb) in b.iter().enumerate() {
            let cost = prev[j] + usize::from(ca != cb);
            row.push(cost.min(prev[j + 1] + 1).min(row[j] + 1));
        }
        prev = row;
    }
    prev[b.len()]
}

pub fn score(query: &str, candidate: &str) -> i32 {
    let q: Vec<char> = fold(query).into_iter().filter(|c| !c.is_whitespace()).collect();
    let c = fold(candidate);
    if q.is_empty() || c.is_empty() {
        return 0;
    }
    let mut best = 0;
    for (index, word) in c.split(|ch| !ch.is_alphanumeric()).filter(|w| !w.is_empty()).enumerate() {
        let rank = 10 - (index as i32).min(9);
        if word == q.as_slice() {
            best = best.max(1000 + rank);
        } else if word.starts_with(&q) {
            best = best.max(800 + rank);
        } else if q.len() >= 4 && word.len() + 1 >= q.len() {
            let prefix = &word[..word.len().min(q.len())];
            if distance(&q, prefix) <= 1 {
                best = best.max(400 + rank);
            }
        }
    }
    let flat: Vec<char> = c.iter().copied().filter(|ch| ch.is_alphanumeric()).collect();
    if best < 600 && flat.windows(q.len()).any(|w| w == q.as_slice()) {
        best = 600;
    }
    if best == 0 && q.len() >= 2 {
        // Initials: "pv" finds "Prime Video".
        let initials: Vec<char> = c
            .split(|ch| !ch.is_alphanumeric())
            .filter_map(|w| w.first().copied())
            .collect();
        if initials.starts_with(&q) {
            best = 500;
        }
    }
    best
}

#[cfg(test)]
mod tests {
    use super::score;

    #[test]
    fn folds_turkish() {
        assert!(score("muzik", "Müzik") >= 1000);
        assert!(score("ISIK", "Işık") >= 1000);
        assert!(score("istanbul", "İstanbul TV") >= 1000);
    }

    #[test]
    fn ranks_and_rejects() {
        assert!(score("you", "YouTube") > score("tube", "YouTube"));
        assert!(score("netflx", "Netflix") > 0);
        assert!(score("pv", "Prime Video") > 0);
        assert_eq!(score("spotify", "Netflix"), 0);
        assert_eq!(score("", "Netflix"), 0);
    }
}

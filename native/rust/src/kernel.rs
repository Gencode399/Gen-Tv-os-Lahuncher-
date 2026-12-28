//! The order in which Gen OS Core starts its services.

/// Every service names what it needs as bits of a mask. Returns an order in which nothing starts
/// before its needs, otherwise as given; `None` when services wait for each other in a circle or
/// need one that does not exist.
pub fn plan(needs: &[u64]) -> Option<Vec<usize>> {
    if needs.len() > 64 {
        return None;
    }
    let mut started = 0u64;
    let mut order = Vec::with_capacity(needs.len());
    while order.len() < needs.len() {
        let next = (0..needs.len()).find(|i| started >> i & 1 == 0 && needs[*i] & !started == 0)?;
        started |= 1 << next;
        order.push(next);
    }
    Some(order)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn needs_come_first() {
        // 0 needs 2, 1 needs nothing, 2 needs 1, 3 needs 0 and 1.
        assert_eq!(plan(&[0b100, 0, 0b10, 0b11]), Some(vec![1, 2, 0, 3]));
        assert_eq!(plan(&[0, 0, 0]), Some(vec![0, 1, 2]));
        assert_eq!(plan(&[]), Some(vec![]));
    }

    #[test]
    fn circles_and_strangers_are_refused() {
        assert_eq!(plan(&[0b10, 0b01]), None);
        assert_eq!(plan(&[0b1]), None);
        assert_eq!(plan(&[0b1000]), None);
    }

    #[test]
    fn sixty_four_services_fit() {
        let chain: Vec<u64> = (0..64).map(|i| if i == 63 { 0 } else { 1 << (i + 1) }).collect();
        assert_eq!(plan(&chain), Some((0..64).rev().collect()));
        assert_eq!(plan(&[0; 65]), None);
    }
}

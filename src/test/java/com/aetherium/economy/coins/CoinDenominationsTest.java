package com.aetherium.economy.coins;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CoinDenominationsTest {
    @Test void defaultsMatchTheOfficialTable() {
        var d = CoinDenominations.defaults();
        assertEquals(7, d.descending().size());
        assertEquals(1_000_000_000_000_000_000L, d.descending().get(0).value());
        assertEquals(1_000_000_000_000_000L, d.byKey("mithril").orElseThrow().value());
        assertEquals(1L, d.smallest().value());
        assertEquals(1_000_000L, d.byKey("silver").orElseThrow().value());
    }

    @Test void breakdownUsesTheFewestCoins() {
        var b = CoinDenominations.defaults().breakdown(1_000_000_000_000_000L + 3 * 1_000_000_000_000L + 2 * 1_000_000_000L + 5 * 1_000_000L);
        assertEquals(1 + 3 + 2 + 5, b.coinCount());
        assertEquals(0L, b.remainder());
    }

    @Test void remainderIsReportedWhenSmallestIsNotOne() {
        Map<String, Long> custom = new LinkedHashMap<>();
        custom.put("small", 5L);
        custom.put("big", 50L);
        var b = CoinDenominations.of(custom).breakdown(123L);
        assertEquals(3L, b.remainder());
        assertEquals(2 + 4, b.coinCount());
    }

    @Test void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> CoinDenominations.of(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> CoinDenominations.of(Map.of("Bad Key", 1L)));
        assertThrows(IllegalArgumentException.class, () -> CoinDenominations.of(Map.of("a", 0L)));
        assertThrows(IllegalArgumentException.class, () -> CoinDenominations.of(Map.of("a", -4L)));
        Map<String, Long> duplicate = new LinkedHashMap<>();
        duplicate.put("a", 5L);
        duplicate.put("b", 5L);
        assertThrows(IllegalArgumentException.class, () -> CoinDenominations.of(duplicate));
        assertThrows(IllegalArgumentException.class, () -> CoinDenominations.defaults().breakdown(0L));
    }
}

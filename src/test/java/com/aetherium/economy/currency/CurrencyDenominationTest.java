package com.aetherium.economy.currency;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CurrencyDenominationTest {
    @Test void denominationsUseOfficialThousandToOneAcValues() {
        assertEquals(1L, CurrencyDenomination.COPPER.value());
        assertEquals(1_000L, CurrencyDenomination.IRON.value());
        assertEquals(1_000_000L, CurrencyDenomination.SILVER.value());
        assertEquals(1_000_000_000L, CurrencyDenomination.GOLD.value());
        assertEquals(1_000_000_000_000L, CurrencyDenomination.PLATINUM.value());
        assertEquals(1_000_000_000_000_000L, CurrencyDenomination.MITHRIL.value());
        assertEquals(1_000_000_000_000_000_000L, CurrencyDenomination.AETHERIUM.value());
        assertEquals(7, CurrencyDenomination.values().length);
    }

    @Test void denominationCanBeResolvedByKey() {
        assertEquals(CurrencyDenomination.AETHERIUM, CurrencyDenomination.fromKey("AETHERIUM"));
    }

    @Test void unknownDenominationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> CurrencyDenomination.fromKey("unknown"));
    }
}

package com.aetherium.economy.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AmountParserTest {
    @Test void parsesPlainAndSuffixedAmounts() {
        assertEquals(1_500L, AmountParser.parse("1500"));
        assertEquals(1_500L, AmountParser.parse(" 1_500 "));
        assertEquals(2_000L, AmountParser.parse("2k"));
        assertEquals(3_000_000L, AmountParser.parse("3M"));
        assertEquals(4_000_000_000L, AmountParser.parse("4b"));
        assertEquals(5_000_000_000_000L, AmountParser.parse("5t"));
    }

    @Test void rejectsMalformedAndOverflowingAmounts() {
        for (String bad : new String[] {"", " ", "abc", "-5", "+5", "1.5", "1,5", "1e3", "k", "5kk", null, "99999999999999999t", "9223372036854775808"}) {
            assertThrows(NumberFormatException.class, () -> AmountParser.parse(bad), String.valueOf(bad));
        }
    }
}

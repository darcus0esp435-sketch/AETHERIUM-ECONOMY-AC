package com.aetherium.economy.currency;

import java.util.Arrays;

/**
 * Denominaciones oficiales de la moneda AC. Cada escalón equivale exactamente a 1.000
 * monedas de la denominación anterior. Los valores se expresan en AC y caben en long.
 */
public enum CurrencyDenomination {
    COPPER("copper", 1L),
    IRON("iron", 1_000L),
    SILVER("silver", 1_000_000L),
    GOLD("gold", 1_000_000_000L),
    PLATINUM("platinum", 1_000_000_000_000L),
    MITHRIL("mithril", 1_000_000_000_000_000L),
    AETHERIUM("aetherium", 1_000_000_000_000_000_000L);

    private final String key;
    private final long value;

    CurrencyDenomination(String key, long value) {
        this.key = key;
        this.value = value;
    }

    public String key() { return key; }
    public long value() { return value; }

    public static CurrencyDenomination fromKey(String key) {
        return Arrays.stream(values()).filter(value -> value.key.equalsIgnoreCase(key))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Denominación desconocida: " + key));
    }
}

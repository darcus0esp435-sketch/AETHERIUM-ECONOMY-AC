package com.aetherium.economy.currency;

import java.util.Arrays;

/** Physical representations of the single AC currency. Values are expressed in AC. */
public enum CurrencyDenomination {
    COPPER("copper", 1L),
    IRON("iron", 100L),
    SILVER("silver", 10_000L),
    GOLD("gold", 1_000_000L),
    PLATINUM("platinum", 100_000_000L),
    MITHRIL("mithril", 10_000_000_000L),
    AETHERIUM("aetherium", 1_000_000_000_000L);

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

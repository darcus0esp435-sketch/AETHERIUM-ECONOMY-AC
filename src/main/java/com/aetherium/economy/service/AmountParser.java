package com.aetherium.economy.service;

import java.util.Locale;

/** Lee cantidades de AC: dígitos con sufijo opcional k (mil), m (millón), b (mil millones) o t (billón). Sin decimales. */
public final class AmountParser {
    private AmountParser() {}

    /** @throws NumberFormatException si no es un entero válido o se desborda (compatible con los catch existentes) */
    public static long parse(String input) {
        if (input == null) throw new NumberFormatException("cantidad vacía");
        String text = input.trim().toLowerCase(Locale.ROOT).replace("_", "");
        long multiplier = 1;
        if (!text.isEmpty()) {
            switch (text.charAt(text.length() - 1)) {
                case 'k' -> multiplier = 1_000L;
                case 'm' -> multiplier = 1_000_000L;
                case 'b' -> multiplier = 1_000_000_000L;
                case 't' -> multiplier = 1_000_000_000_000L;
                default -> { }
            }
            if (multiplier != 1) text = text.substring(0, text.length() - 1);
        }
        if (!text.matches("[0-9]{1,18}")) throw new NumberFormatException("no es un número entero: " + input);
        try { return Math.multiplyExact(Long.parseLong(text), multiplier); }
        catch (ArithmeticException overflow) { throw new NumberFormatException("cantidad demasiado grande: " + input); }
    }
}

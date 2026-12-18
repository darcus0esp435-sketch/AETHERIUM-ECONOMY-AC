package com.aetherium.economy.coins;

import com.aetherium.economy.currency.CurrencyDenomination;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Denominaciones físicas configurables de la única moneda AC (ordenadas de mayor a menor valor). */
public final class CoinDenominations {
    public record Denomination(String key, long value) {}
    public record Breakdown(Map<Denomination, Long> counts, long remainder) {
        public long coinCount() { long n = 0; for (long c : counts.values()) n += c; return n; }
    }

    private final List<Denomination> descending;

    private CoinDenominations(List<Denomination> descending) { this.descending = Collections.unmodifiableList(descending); }

    /** Valida y construye desde {@code clave -> valor en AC}. */
    public static CoinDenominations of(Map<String, Long> values) {
        if (values == null || values.isEmpty()) throw new IllegalArgumentException("Se necesita al menos una denominación");
        Set<Long> seen = new HashSet<>();
        List<Denomination> list = new ArrayList<>();
        for (Map.Entry<String, Long> entry : values.entrySet()) {
            String key = entry.getKey();
            Long value = entry.getValue();
            if (key == null || !key.matches("[a-z][a-z0-9_]{0,31}")) throw new IllegalArgumentException("Clave de denominación inválida: " + key);
            if (value == null || value <= 0) throw new IllegalArgumentException("El valor de " + key + " debe ser positivo");
            if (!seen.add(value)) throw new IllegalArgumentException("Valor de denominación repetido: " + value);
            list.add(new Denomination(key, value));
        }
        list.sort(Comparator.comparingLong(Denomination::value).reversed());
        return new CoinDenominations(list);
    }

    public static CoinDenominations defaults() {
        Map<String, Long> map = new LinkedHashMap<>();
        for (CurrencyDenomination d : CurrencyDenomination.values()) map.put(d.key(), d.value());
        return of(map);
    }

    public List<Denomination> descending() { return descending; }

    public Optional<Denomination> byKey(String key) {
        return descending.stream().filter(d -> d.key().equals(key)).findFirst();
    }

    public Denomination smallest() { return descending.get(descending.size() - 1); }

    /** Descompone en el mínimo de monedas (voraz). {@code remainder > 0} si no es múltiplo de la menor denominación. */
    public Breakdown breakdown(long amount) {
        if (amount <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva");
        Map<Denomination, Long> counts = new LinkedHashMap<>();
        long remaining = amount;
        for (Denomination d : descending) {
            long n = remaining / d.value();
            if (n > 0) { counts.put(d, n); remaining -= n * d.value(); }
        }
        return new Breakdown(counts, remaining);
    }
}

package com.aetherium.economy.shop;

/**
 * Deterministic server-side price calculation for player and NPC shops.
 * Store prices as integer AC; never accept a price calculated by the client.
 */
public final class ShopPricingService {
    public record MarketSnapshot(long basePriceAc, long stock, long targetStock,
                                 long demandLastPeriod, long supplyLastPeriod,
                                 double minMultiplier, double maxMultiplier) {
        public MarketSnapshot {
            if (basePriceAc <= 0 || stock < 0 || targetStock < 1
                    || demandLastPeriod < 0 || supplyLastPeriod < 0
                    || !Double.isFinite(minMultiplier) || !Double.isFinite(maxMultiplier)
                    || minMultiplier <= 0 || maxMultiplier < minMultiplier) {
                throw new IllegalArgumentException("Datos de mercado inválidos.");
            }
        }
    }

    public long calculatePrice(MarketSnapshot market) {
        double stockPressure = 1.0 + ((double) market.targetStock() - market.stock())
                / market.targetStock() * 0.35;
        double demandPressure = 1.0 + (market.demandLastPeriod() - market.supplyLastPeriod())
                / (double) Math.max(1L, market.targetStock()) * 0.20;
        double multiplier = Math.max(market.minMultiplier(),
                Math.min(market.maxMultiplier(), stockPressure * demandPressure));
        double calculated = market.basePriceAc() * multiplier;
        if (calculated >= Long.MAX_VALUE) return Long.MAX_VALUE;
        return Math.max(1L, Math.round(calculated));
    }
}

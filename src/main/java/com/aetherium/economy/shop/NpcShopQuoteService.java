package com.aetherium.economy.shop;

import java.sql.SQLException;
import java.util.Objects;

/**
 * Creates server-authoritative quotes for player, NPC and off-world civilization shops.
 * A quote is informational only: callers must reserve stock and settle AC again at checkout.
 */
public final class NpcShopQuoteService {
    public record Quote(String shopId, String itemKey, long unitPriceAc, long availableStock,
                        long quantity, long totalPriceAc, long quotedAt) {}

    private final ShopStockService stock;
    private final ShopPricingService pricing;
    private final double minMultiplier;
    private final double maxMultiplier;

    public NpcShopQuoteService(ShopStockService stock, ShopPricingService pricing,
                               double minMultiplier, double maxMultiplier) {
        this.stock = Objects.requireNonNull(stock);
        this.pricing = Objects.requireNonNull(pricing);
        if (!Double.isFinite(minMultiplier) || !Double.isFinite(maxMultiplier)
                || minMultiplier <= 0 || maxMultiplier < minMultiplier)
            throw new IllegalArgumentException("Límites de precio inválidos.");
        this.minMultiplier = minMultiplier;
        this.maxMultiplier = maxMultiplier;
    }

    public Quote quote(String shopId, String itemKey, long basePriceAc, long targetStock,
                       long demand, long supply, long quantity) throws SQLException {
        if (quantity <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
        ShopStockService.Stock current = stock.get(shopId, itemKey);
        if (quantity > current.quantity()) throw new IllegalStateException("Stock insuficiente.");
        long unit = pricing.calculatePrice(new ShopPricingService.MarketSnapshot(
                basePriceAc, current.quantity(), targetStock, demand, supply,
                minMultiplier, maxMultiplier));
        long total = Math.multiplyExact(unit, quantity);
        return new Quote(shopId, itemKey, unit, current.quantity(), quantity, total, System.currentTimeMillis());
    }
}

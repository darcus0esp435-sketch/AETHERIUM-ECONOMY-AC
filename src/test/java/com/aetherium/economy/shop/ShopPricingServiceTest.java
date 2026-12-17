package com.aetherium.economy.shop;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShopPricingServiceTest {
    private final ShopPricingService service = new ShopPricingService();

    @Test void balancedMarketKeepsBasePrice() {
        var market = new ShopPricingService.MarketSnapshot(100, 50, 50, 10, 10, 0.5, 2.5);
        assertEquals(100, service.calculatePrice(market));
    }

    @Test void scarcityAndDemandIncreasePrice() {
        var market = new ShopPricingService.MarketSnapshot(100, 0, 100, 80, 10, 0.5, 2.5);
        assertTrue(service.calculatePrice(market) > 100);
    }

    @Test void priceNeverExceedsConfiguredMultiplier() {
        var market = new ShopPricingService.MarketSnapshot(100, 0, 1, Long.MAX_VALUE, 0, 0.5, 1.5);
        assertEquals(150, service.calculatePrice(market));
    }

    @Test void rejectsInvalidMarketData() {
        assertThrows(IllegalArgumentException.class,
                () -> new ShopPricingService.MarketSnapshot(0, 0, 10, 0, 0, 0.5, 2.0));
    }
}
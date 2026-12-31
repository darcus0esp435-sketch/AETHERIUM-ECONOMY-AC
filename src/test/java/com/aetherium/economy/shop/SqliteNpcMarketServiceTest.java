package com.aetherium.economy.shop;

import com.aetherium.economy.storage.SqliteStorage;
import com.aetherium.economy.service.EconomyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SqliteNpcMarketServiceTest {
    @TempDir Path temp;
    private SqliteStorage storage;
    private SqliteNpcMarketService market;
    private final UUID buyer = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        market = new SqliteNpcMarketService(storage, 9_000_000_000_000_000_000L,
                new ShopPricingService(), 1.0, 1.0);
        new ShopStockService(storage).initialize();
        market.initialize();
        market.registerShop("constellation:merchant", seller, "constellation-entity-1", 10, 64);
        market.setStock("constellation:merchant", "DIAMOND", 12);
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO economy_accounts(uuid,balance_ac) VALUES(?,1000)")) {
            p.setString(1, buyer.toString()); p.executeUpdate();
        }
    }

    @Test void purchaseDebitsBuyerCreditsMerchantAndReservesStockAtomically() throws Exception {
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 3);
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        assertEquals(30, purchase.totalPriceAc());
        assertEquals("constellation-entity-1", purchase.ownerEntityId());
        assertEquals(970, economy.getBalance(buyer));
        assertEquals(30, economy.getBalance(seller));
        assertEquals(9, new ShopStockService(storage).get("constellation:merchant", "DIAMOND").quantity());
        assertEquals(1, market.pendingDeliveries(buyer).size());
    }

    @Test void insufficientFundsRollBackDebitCreditStockAndDelivery() throws Exception {
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "UPDATE economy_accounts SET balance_ac=10 WHERE uuid=?")) {
            p.setString(1, buyer.toString()); p.executeUpdate();
        }
        assertThrows(IllegalStateException.class,
                () -> market.purchase(buyer, "constellation:merchant", "DIAMOND", 12));
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        assertEquals(10, economy.getBalance(buyer));
        assertEquals(0, economy.getBalance(seller));
        assertEquals(12, new ShopStockService(storage).get("constellation:merchant", "DIAMOND").quantity());
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
    }

    @Test void itemSpecificBasePriceOverridesTheShopDefault() throws Exception {
        market.setItemBasePrice("constellation:merchant", "DIAMOND", 75);
        var quote = market.quote("constellation:merchant", "DIAMOND", 2);
        assertEquals(75, quote.unitPriceAc());
        assertEquals(150, quote.totalPriceAc());
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 2);
        assertEquals(150, purchase.totalPriceAc());
    }

    @Test void vanillaCatalogSeedsMissingStockAndPreservesExistingStock() throws Exception {
        market.initializeCatalog("constellation:merchant", java.util.Map.of("STONE", 3L, "DIAMOND", 20L), 100);
        assertEquals(100L, market.stockSnapshot("constellation:merchant").get("STONE"));
        market.setStock("constellation:merchant", "STONE", 0);
        market.initializeCatalog("constellation:merchant", java.util.Map.of("STONE", 5L, "DIAMOND", 25L), 500);
        assertEquals(0L, market.stockSnapshot("constellation:merchant").get("STONE"));
        assertEquals(25L, market.quote("constellation:merchant", "DIAMOND", 1).unitPriceAc());
    }

    @Test void playerMarketRestockAndShopDirectoryArePersisted() throws Exception {
        UUID playerSeller = UUID.randomUUID();
        market.registerShop("player:" + playerSeller, playerSeller, "", 5, 100);
        market.restock("player:" + playerSeller, "STONE", 24);
        assertEquals(24L, market.stockSnapshot("player:" + playerSeller).get("STONE"));
        assertTrue(market.shops().stream().anyMatch(s -> s.shopId().equals("player:" + playerSeller)
                && s.sellerAccount().equals(playerSeller)));
    }

    @Test void deliveryCanOnlyBeMarkedByItsOwnerAndOnce() throws Exception {
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 1);
        assertThrows(IllegalStateException.class, () -> market.markDelivered(seller, purchase.deliveryId()));
        market.markDelivered(buyer, purchase.deliveryId());
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
        assertThrows(IllegalStateException.class, () -> market.markDelivered(buyer, purchase.deliveryId()));
    }
    @Test void marketDemandAndSupplyMetricsPersistAcrossServiceRecreation() throws Exception {
        market.purchase(buyer, "constellation:merchant", "DIAMOND", 3);
        market.setStock("constellation:merchant", "DIAMOND", 20);
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT demand_count,supply_count FROM npc_market_metrics WHERE shop_id=? AND item_key=?")) {
            p.setString(1, "constellation:merchant"); p.setString(2, "DIAMOND");
            try (var result = p.executeQuery()) {
                assertTrue(result.next());
                assertEquals(3, result.getLong("demand_count"));
                assertEquals(23, result.getLong("supply_count"));
            }
        }
        SqliteNpcMarketService restored = new SqliteNpcMarketService(storage, 9_000_000_000_000_000_000L,
                new ShopPricingService(), 1.0, 1.0);
        restored.initialize();
        assertEquals(20, restored.stockSnapshot("constellation:merchant").get("DIAMOND"));
        var quote = restored.quote("constellation:merchant", "DIAMOND", 1);
        assertTrue(quote.unitPriceAc() > 0);
    }

}

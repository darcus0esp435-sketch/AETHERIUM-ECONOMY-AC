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

    @Test void registeredShopsExposeStableMetadataForControlDiscovery() throws Exception {
        var shops = market.shops();
        assertEquals(1, shops.size());
        var shop = shops.get(0);
        assertEquals("constellation:merchant", shop.shopId());
        assertEquals(seller, shop.sellerAccount());
        assertEquals("constellation-entity-1", shop.ownerEntityId());
        assertEquals(10, shop.basePriceAc());
        assertEquals(64, shop.targetStock());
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


    @Test void releasedDeliveryReturnsToPendingAndCanBeClaimedAgain() throws Exception {
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 2);
        market.markDelivered(buyer, purchase.deliveryId());
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
        assertThrows(IllegalStateException.class, () -> market.releaseDelivery(seller, purchase.deliveryId()));
        market.releaseDelivery(buyer, purchase.deliveryId());
        assertEquals(1, market.pendingDeliveries(buyer).size());
        assertThrows(IllegalStateException.class, () -> market.releaseDelivery(buyer, purchase.deliveryId()));
        market.markDelivered(buyer, purchase.deliveryId());
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
    }

    @Test void concurrentClaimsOfTheSameDeliveryHaveExactlyOneWinner() throws Exception {
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 1);
        int threads = 8;
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        var start = new java.util.concurrent.CountDownLatch(1);
        var winners = new java.util.concurrent.atomic.AtomicInteger();
        var unexpected = new java.util.concurrent.atomic.AtomicInteger();
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try { market.markDelivered(buyer, purchase.deliveryId()); winners.incrementAndGet(); }
                catch (IllegalStateException expected) { /* perdió la carrera */ }
                catch (Exception other) { unexpected.incrementAndGet(); }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(30, java.util.concurrent.TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, winners.get());
        assertEquals(0, unexpected.get());
    }

    @Test void concurrentPurchasesNeverOversellAndConserveMoney() throws Exception {
        int buyers = 20;
        java.util.List<UUID> ids = new java.util.ArrayList<>();
        try (Connection c = storage.open()) {
            for (int i = 0; i < buyers; i++) {
                UUID id = UUID.randomUUID();
                ids.add(id);
                try (PreparedStatement p = c.prepareStatement("INSERT INTO economy_accounts(uuid,balance_ac) VALUES(?,100)")) {
                    p.setString(1, id.toString()); p.executeUpdate();
                }
            }
        }
        var pool = java.util.concurrent.Executors.newFixedThreadPool(buyers);
        var start = new java.util.concurrent.CountDownLatch(1);
        var sold = new java.util.concurrent.atomic.AtomicInteger();
        var unexpected = new java.util.concurrent.atomic.AtomicInteger();
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (UUID id : ids) {
            futures.add(pool.submit(() -> {
                start.await();
                try { market.purchase(id, "constellation:merchant", "DIAMOND", 1); sold.incrementAndGet(); }
                catch (IllegalStateException outOfStock) { /* stock agotado: resultado válido */ }
                catch (Exception other) { unexpected.incrementAndGet(); }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(60, java.util.concurrent.TimeUnit.SECONDS);
        pool.shutdown();
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        long total = economy.getBalance(seller);
        for (UUID id : ids) total += economy.getBalance(id);
        assertEquals(0, unexpected.get(), "ninguna compra debe fallar por bloqueo de base de datos");
        assertEquals(12, sold.get(), "se venden exactamente las 12 unidades en stock");
        assertEquals(0, new ShopStockService(storage).get("constellation:merchant", "DIAMOND").quantity());
        assertEquals(buyers * 100L, total, "el dinero total (compradores + comerciante) se conserva");
    }

    @Test void perSkuBasePriceIsUsedByQuoteAndTransactionalPurchase() throws Exception {
        market.setItemBasePrice("constellation:merchant", "DIAMOND", 77);
        var quote = market.quote("constellation:merchant", "DIAMOND", 2);
        assertEquals(77, quote.unitPriceAc());
        assertEquals(154, quote.totalPriceAc());

        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 1);
        assertEquals(77, purchase.totalPriceAc());
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        assertEquals(923, economy.getBalance(buyer));
        assertEquals(77, economy.getBalance(seller));
    }

    @Test void perSkuBasePricePersistsAcrossMarketServiceRestart() throws Exception {
        market.setItemBasePrice("constellation:merchant", "DIAMOND", 91);
        SqliteNpcMarketService restored = new SqliteNpcMarketService(storage, 9_000_000_000_000_000_000L,
                new ShopPricingService(), 0.5, 2.5);
        restored.initialize();
        assertEquals(91L, restored.itemBasePrice("constellation:merchant", "DIAMOND"));
        assertEquals(91, restored.quote("constellation:merchant", "DIAMOND", 1).unitPriceAc());
    }


    @Test void replacingSkuCatalogRemovesStalePricesAtomically() throws Exception {
        market.setItemBasePrice("constellation:merchant", "DIAMOND", 90);
        market.replaceItemBasePrices("constellation:merchant", java.util.Map.of("IRON_INGOT", 7L));
        assertNull(market.itemBasePrice("constellation:merchant", "DIAMOND"));
        assertEquals(7L, market.itemBasePrice("constellation:merchant", "IRON_INGOT"));
        market.replaceItemBasePrices("constellation:merchant", java.util.Map.of());
        assertNull(market.itemBasePrice("constellation:merchant", "IRON_INGOT"));
    }


    @Test void cartCheckoutChargesOnceAndCreatesOneDeliveryPerSku() throws Exception {
        market.setStock("constellation:merchant", "IRON_INGOT", 10);
        market.setStock("constellation:merchant", "DIAMOND", 5);
        market.setItemBasePrice("constellation:merchant", "IRON_INGOT", 7);
        market.setItemBasePrice("constellation:merchant", "DIAMOND", 10);
        UUID operation = UUID.randomUUID();
        var lines = java.util.Map.of("IRON_INGOT", 2L, "DIAMOND", 1L);

        var first = market.purchaseCart(buyer, "constellation:merchant", lines, operation);
        assertEquals(2, first.size());
        assertEquals(24, first.stream().mapToLong(NpcMarketApi.Purchase::totalPriceAc).sum());
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        assertEquals(976, economy.getBalance(buyer));
        assertEquals(24, economy.getBalance(seller));
        assertEquals(8, new ShopStockService(storage).get("constellation:merchant", "IRON_INGOT").quantity());
        assertEquals(4, new ShopStockService(storage).get("constellation:merchant", "DIAMOND").quantity());
        assertEquals(2, market.pendingDeliveries(buyer).size());

        var retry = market.purchaseCart(buyer, "constellation:merchant", lines, operation);
        assertEquals(first.stream().map(NpcMarketApi.Purchase::deliveryId).toList(),
                retry.stream().map(NpcMarketApi.Purchase::deliveryId).toList());
        assertEquals(976, economy.getBalance(buyer), "un reintento no debe cobrar dos veces");
        assertEquals(2, market.pendingDeliveries(buyer).size());
    }

    @Test void cartFailureOnOneLineRollsBackEveryLineAndMoney() throws Exception {
        market.setStock("constellation:merchant", "IRON_INGOT", 10);
        market.setStock("constellation:merchant", "DIAMOND", 0);
        market.setItemBasePrice("constellation:merchant", "IRON_INGOT", 7);
        market.setItemBasePrice("constellation:merchant", "DIAMOND", 10);
        var lines = java.util.Map.of("IRON_INGOT", 2L, "DIAMOND", 1L);
        assertThrows(IllegalStateException.class,
                () -> market.purchaseCart(buyer, "constellation:merchant", lines, UUID.randomUUID()));
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        assertEquals(1000, economy.getBalance(buyer));
        assertEquals(0, economy.getBalance(seller));
        assertEquals(10, new ShopStockService(storage).get("constellation:merchant", "IRON_INGOT").quantity());
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
    }


    @Test void favoritesPersistAndCanBeRemoved() throws Exception {
        market.setFavorite(buyer, "DIAMOND", true);
        market.setFavorite(buyer, "IRON_INGOT", true);
        assertEquals(java.util.Set.of("DIAMOND", "IRON_INGOT"), java.util.Set.copyOf(market.favoriteItems(buyer)));
        market.setFavorite(buyer, "DIAMOND", false);
        assertEquals(java.util.List.of("IRON_INGOT"), market.favoriteItems(buyer));
        SqliteNpcMarketService restored = new SqliteNpcMarketService(storage, 9_000_000_000_000_000_000L,
                new ShopPricingService(), 1.0, 1.0);
        restored.initialize();
        assertEquals(java.util.List.of("IRON_INGOT"), restored.favoriteItems(buyer));
    }

    @Test void purchaseHistoryContainsClaimStateAndNewestPurchasesFirst() throws Exception {
        var first = market.purchase(buyer, "constellation:merchant", "DIAMOND", 1);
        market.markDelivered(buyer, first.deliveryId());
        var second = market.purchase(buyer, "constellation:merchant", "DIAMOND", 2);
        var history = market.purchaseHistory(buyer, "constellation:merchant", 10);
        assertEquals(2, history.size());
        assertEquals(second.deliveryId(), history.get(0).deliveryId());
        assertFalse(history.get(0).delivered());
        assertEquals(first.deliveryId(), history.get(1).deliveryId());
        assertTrue(history.get(1).delivered());
        assertThrows(IllegalArgumentException.class, () -> market.purchaseHistory(buyer, "constellation:merchant", 101));
    }


    @Test void cartRejectsUnknownMaterialsAndAmountsAboveVanillaStackLimit() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> market.purchaseCart(buyer,
                "constellation:merchant", java.util.Map.of("NOT-A-MATERIAL", 1L), UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> market.purchaseCart(buyer,
                "constellation:merchant", java.util.Map.of("DIAMOND", 65L), UUID.randomUUID()));
        assertEquals(1000, new EconomyService(storage, 9_000_000_000_000_000_000L).getBalance(buyer));
    }

}

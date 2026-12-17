package com.aetherium.economy.shop;

import com.aetherium.economy.storage.SqliteStorage;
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
        market.initialize();
        market.registerShop("constellation:merchant", seller, 10, 64);
        market.setStock("constellation:merchant", "DIAMOND", 12);
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO economy_accounts(uuid,balance_ac) VALUES(?,1000)")) {
            p.setString(1, buyer.toString()); p.executeUpdate();
        }
    }

    @Test void purchaseDebitsBuyerCreditsMerchantAndReservesStockAtomically() throws Exception {
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 3, 0, 0);
        assertEquals(30, purchase.totalPriceAc());
        assertEquals(970, new com.aetherium.economy.service.EconomyService(storage, 9_000_000_000_000_000_000L).getBalance(buyer));
        assertEquals(30, new com.aetherium.economy.service.EconomyService(storage, 9_000_000_000_000_000_000L).getBalance(seller));
        assertEquals(9, new ShopStockService(storage).get("constellation:merchant", "DIAMOND").quantity());
        assertEquals(1, market.pendingDeliveries(buyer).size());
    }

    @Test void insufficientFundsLeaveStockAndMerchantBalanceUntouched() throws Exception {
        assertThrows(IllegalStateException.class,
                () -> market.purchase(buyer, "constellation:merchant", "DIAMOND", 12, 0, 0));
        assertEquals(12, new ShopStockService(storage).get("constellation:merchant", "DIAMOND").quantity());
        assertEquals(1000, new com.aetherium.economy.service.EconomyService(storage, 9_000_000_000_000_000_000L).getBalance(buyer));
        assertEquals(0, new com.aetherium.economy.service.EconomyService(storage, 9_000_000_000_000_000_000L).getBalance(seller));
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
    }

    @Test void deliveryCanOnlyBeMarkedByItsOwnerAndOnce() throws Exception {
        var purchase = market.purchase(buyer, "constellation:merchant", "DIAMOND", 1, 0, 0);
        assertThrows(IllegalStateException.class, () -> market.markDelivered(seller, purchase.deliveryId()));
        market.markDelivered(buyer, purchase.deliveryId());
        assertTrue(market.pendingDeliveries(buyer).isEmpty());
        assertThrows(IllegalStateException.class, () -> market.markDelivered(buyer, purchase.deliveryId()));
    }
}

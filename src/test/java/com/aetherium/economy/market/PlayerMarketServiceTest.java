package com.aetherium.economy.market;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.admin.IntegrityService;
import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerMarketServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final long HOUR = 3_600_000L;
    private static final byte[] ITEM = {1, 2, 3, 4};
    private static final AdminEconomyService.Actor ROOT = new AdminEconomyService.Actor("test:root", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private PlayerMarketService market;
    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private final UUID seller = UUID.randomUUID();
    private final UUID buyer = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000L, 10_000_000_000L);
        market = new PlayerMarketService(storage, MAX, 500, 3, clock::get);   // impuesto 5 %, 3 ofertas activas
        economy.ensureAccount(seller, 0); economy.ensureAccount(buyer, 0);
        admin.mint(ROOT, buyer, 100_000L, "funding");
    }

    private void assertIntegrity() throws Exception { assertTrue(new IntegrityService(storage).check().ok()); }

    @Test void saleMovesMoneyBurnsTaxAndKeepsIntegrity() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 10_000L, HOUR);
        assertEquals(1, market.browse(10, 0).size());
        var sale = market.buy(buyer, id);
        assertEquals(500L, sale.taxAc());
        assertEquals(9_500L, sale.netToSeller());
        assertEquals(90_000L, economy.getBalance(buyer));
        assertEquals(9_500L, economy.getBalance(seller));
        assertEquals(0, market.browse(10, 0).size());
        var report = new IntegrityService(storage).check();
        assertEquals(500L, report.burned());
        assertTrue(report.ok());
    }

    @Test void buyerReceivesTheItemExactlyOnce() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        market.buy(buyer, id);
        var pending = market.pending(buyer);
        assertEquals(1, pending.size());
        assertArrayEquals(ITEM, pending.get(0).blob());
        assertEquals(0, market.pending(seller).size(), "el vendedor no recibe el objeto vendido");
        assertTrue(market.claim(buyer, id));
        assertFalse(market.claim(buyer, id));
        assertEquals(0, market.pending(buyer).size());
    }

    @Test void releasedClaimCanBeClaimedAgain() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        market.buy(buyer, id);
        assertTrue(market.claim(buyer, id));
        market.releaseClaim(buyer, id);
        assertEquals(1, market.pending(buyer).size());
        assertTrue(market.claim(buyer, id));
    }

    @Test void onlyTheRightPlayerCanClaim() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        market.buy(buyer, id);
        assertFalse(market.claim(seller, id));
        assertFalse(market.claim(UUID.randomUUID(), id));
    }

    @Test void failedPurchasesLeaveEverythingUntouched() throws Exception {
        long id = market.list(seller, ITEM, "Joya", 1, 500_000L, HOUR);
        assertThrows(IllegalStateException.class, () -> market.buy(buyer, id));          // sin fondos
        assertEquals(100_000L, economy.getBalance(buyer));
        assertEquals(1, market.browse(10, 0).size(), "la oferta sigue activa");
        assertThrows(IllegalStateException.class, () -> market.buy(seller, id));         // propia
        assertThrows(IllegalStateException.class, () -> market.buy(buyer, 9_999L));      // inexistente
        assertIntegrity();
    }

    @Test void cancelReturnsTheItemOnlyToItsOwner() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        assertThrows(IllegalStateException.class, () -> market.cancel(buyer, id));
        market.cancel(seller, id);
        assertThrows(IllegalStateException.class, () -> market.buy(buyer, id));
        assertEquals(1, market.pending(seller).size());
        assertThrows(IllegalStateException.class, () -> market.cancel(seller, id));
    }

    @Test void cannotCancelASoldListing() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        market.buy(buyer, id);
        assertThrows(IllegalStateException.class, () -> market.cancel(seller, id));
        assertEquals(0, market.pending(seller).size());
    }

    @Test void expiredListingsCannotBeBoughtAndReturnToTheSeller() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        clock.addAndGet(HOUR + 1);
        assertThrows(IllegalStateException.class, () -> market.buy(buyer, id));
        assertEquals(0, market.browse(10, 0).size());
        var back = market.pending(seller);
        assertEquals(1, back.size());
        assertTrue(market.claim(seller, id));
    }

    @Test void listingLimitsAndValidation() throws Exception {
        for (int i = 0; i < 3; i++) market.list(seller, ITEM, "x", 1, 10L, HOUR);
        assertThrows(IllegalStateException.class, () -> market.list(seller, ITEM, "x", 1, 10L, HOUR));
        assertThrows(IllegalArgumentException.class, () -> market.list(buyer, ITEM, "x", 1, 0L, HOUR));
        assertThrows(IllegalArgumentException.class, () -> market.list(buyer, new byte[0], "x", 1, 10L, HOUR));
        assertThrows(IllegalArgumentException.class, () -> market.list(buyer, ITEM, "x", 0, 10L, HOUR));
        clock.addAndGet(HOUR + 1);
        market.list(seller, ITEM, "x", 1, 10L, HOUR);   // las vencidas no cuentan
    }

    @Test void frozenAccountsCannotTrade() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        admin.setFrozen(ROOT, buyer, true, "investigation");
        assertThrows(IllegalStateException.class, () -> market.buy(buyer, id));
        admin.setFrozen(ROOT, buyer, false, "cleared");
        admin.setFrozen(ROOT, seller, true, "investigation");
        assertThrows(IllegalStateException.class, () -> market.buy(buyer, id));
        assertThrows(IllegalStateException.class, () -> market.list(seller, ITEM, "x", 1, 10L, HOUR));
        assertEquals(100_000L, economy.getBalance(buyer));
    }

    @Test void sellerOverMaxBalanceRollsBackTheWholeSale() throws Exception {
        var tight = new PlayerMarketService(storage, 5_000L, 0, 3, clock::get);
        admin.mint(ROOT, seller, 4_500L, "funding");
        long id = tight.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        assertThrows(IllegalStateException.class, () -> tight.buy(buyer, id));
        assertEquals(100_000L, economy.getBalance(buyer));
        assertEquals(1, tight.browse(10, 0).size());
        assertIntegrity();
    }

    @Test void concurrentBuyersHaveExactlyOneWinner() throws Exception {
        long id = market.list(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        int threads = 8;
        List<UUID> buyers = new ArrayList<>();
        for (int i = 0; i < threads; i++) { UUID b = UUID.randomUUID(); buyers.add(b); economy.ensureAccount(b, 0); admin.mint(ROOT, b, 5_000L, "funding"); }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (UUID b : buyers) fs.add(pool.submit(() -> {
            start.await();
            try { market.buy(b, id); wins.incrementAndGet(); } catch (IllegalStateException expected) { /* perdió */ }
            return null;
        }));
        start.countDown();
        for (var f : fs) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, wins.get());
        long total = 0;
        for (UUID b : buyers) total += economy.getBalance(b);
        assertEquals(threads * 5_000L - 1_000L, total, "solo se cobró una compra");
        assertIntegrity();
    }

    @Test void taxIsComputedWithoutOverflow() {
        assertEquals(0L, market.taxFor(19L));
        assertEquals(1L, market.taxFor(20L));
        assertEquals(450_000_000_000_000_000L, market.taxFor(9_000_000_000_000_000_000L));
    }
}

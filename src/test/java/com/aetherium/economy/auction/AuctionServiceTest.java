package com.aetherium.economy.auction;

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
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuctionServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final long MIN = 60_000L, HOUR = 3_600_000L;
    private static final byte[] ITEM = {9, 8, 7};
    private static final AdminEconomyService.Actor ROOT = new AdminEconomyService.Actor("test:root", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private AuctionService auctions;
    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private final UUID seller = UUID.randomUUID(), alice = UUID.randomUUID(), bob = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000L, 10_000_000_000L);
        // impuesto 5 %, incremento mínimo 10 %, 2 activas por vendedor, antisniping: ventana 2 min, extiende 2 min
        auctions = new AuctionService(storage, MAX, 500, 1000, 2, 2 * MIN, 2 * MIN, clock::get);
        for (UUID u : List.of(seller, alice, bob)) economy.ensureAccount(u, 0);
        admin.mint(ROOT, alice, 100_000L, "funding"); admin.mint(ROOT, bob, 100_000L, "funding");
    }

    private void assertIntegrity() throws Exception {
        var report = new IntegrityService(storage).check();
        assertTrue(report.ok(), "diferencia " + report.difference());
    }

    @Test void bidsAreHeldAndOutbidPlayersAreRefundedImmediately() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        auctions.bid(alice, id, 1_000L);
        assertEquals(99_000L, economy.getBalance(alice));
        assertIntegrity();                                   // el dinero retenido cuenta
        auctions.bid(bob, id, 1_100L);
        assertEquals(100_000L, economy.getBalance(alice), "alice recupera su puja");
        assertEquals(98_900L, economy.getBalance(bob));
        assertEquals(1_100L, auctions.browse(10, 0).get(0).currentBidAc());
        assertEquals(bob, auctions.browse(10, 0).get(0).highBidder());
        assertIntegrity();
    }

    @Test void minimumBidAndIncrementAreEnforced() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        assertThrows(IllegalStateException.class, () -> auctions.bid(alice, id, 999L));
        auctions.bid(alice, id, 1_000L);
        assertThrows(IllegalStateException.class, () -> auctions.bid(bob, id, 1_099L));   // mínimo 1 100
        auctions.bid(bob, id, 1_100L);
        assertEquals(1_210L, AuctionService.minimumBid(1_000L, 1_100L, 1000));
        assertEquals(100_000L, economy.getBalance(alice));
    }

    @Test void outbiddingYourselfDoesNotLockMoneyTwice() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        auctions.bid(alice, id, 1_000L);
        auctions.bid(alice, id, 1_500L);
        assertEquals(98_500L, economy.getBalance(alice));
        assertIntegrity();
    }

    @Test void failedBidKeepsThePreviousHighBid() throws Exception {
        long id = auctions.create(seller, ITEM, "Joya", 1, 1_000L, HOUR);
        auctions.bid(alice, id, 1_000L);
        assertThrows(IllegalStateException.class, () -> auctions.bid(bob, id, 500_000L));   // sin fondos
        assertEquals(alice, auctions.browse(10, 0).get(0).highBidder());
        assertEquals(99_000L, economy.getBalance(alice));
        assertEquals(100_000L, economy.getBalance(bob));
        assertIntegrity();
    }

    @Test void sellerCannotBidAndFrozenAccountsCannot() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        admin.mint(ROOT, seller, 5_000L, "funding");
        assertThrows(IllegalStateException.class, () -> auctions.bid(seller, id, 1_000L));
        admin.setFrozen(ROOT, alice, true, "investigation");
        assertThrows(IllegalStateException.class, () -> auctions.bid(alice, id, 1_000L));
        admin.setFrozen(ROOT, seller, true, "investigation");
        assertThrows(IllegalStateException.class, () -> auctions.create(seller, ITEM, "x", 1, 10L, HOUR));
    }

    @Test void antiSnipingExtendsOnlyLateBids() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, 10 * MIN);
        long ends = clock.get() + 10 * MIN;
        assertEquals(ends, auctions.bid(alice, id, 1_000L), "puja temprana: no cambia el cierre");
        clock.set(ends - MIN);                               // a 1 min del cierre
        long extended = auctions.bid(bob, id, 1_100L);
        assertEquals(ends - MIN + 2 * MIN, extended);
        assertTrue(extended > ends);
    }

    @Test void bidsAfterTheEndAreRejected() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        clock.addAndGet(HOUR);
        assertThrows(IllegalStateException.class, () -> auctions.bid(alice, id, 1_000L));
    }

    @Test void settlementPaysSellerBurnsTaxAndGivesItemToWinnerOnce() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        auctions.bid(alice, id, 1_000L); auctions.bid(bob, id, 2_000L);
        assertEquals(0, auctions.settleDue().size(), "aún no vence");
        clock.addAndGet(HOUR + 1);
        var closed = auctions.settleDue();
        assertEquals(1, closed.size());
        assertEquals(bob, closed.get(0).winner());
        assertEquals(100L, closed.get(0).taxAc());
        assertEquals(1_900L, economy.getBalance(seller));
        assertEquals(98_000L, economy.getBalance(bob));
        assertEquals(0, auctions.settleDue().size(), "liquidar dos veces no paga dos veces");
        assertEquals(1_900L, economy.getBalance(seller));
        var report = new IntegrityService(storage).check();
        assertEquals(100L, report.burned());
        assertTrue(report.ok());
        assertEquals(1, auctions.pending(bob).size());
        assertEquals(0, auctions.pending(seller).size());
        assertTrue(auctions.claim(bob, id));
        assertFalse(auctions.claim(bob, id));
    }

    @Test void unsoldItemReturnsToTheSeller() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        clock.addAndGet(HOUR + 1);
        var closed = auctions.settleDue();
        assertNull(closed.get(0).winner());
        assertEquals(1, auctions.pending(seller).size());
        assertTrue(auctions.claim(seller, id));
        assertFalse(auctions.claim(alice, id));
    }

    @Test void cancelOnlyWithoutBidsAndOnlyByTheSeller() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        assertThrows(IllegalStateException.class, () -> auctions.cancel(alice, id));
        auctions.bid(alice, id, 1_000L);
        assertThrows(IllegalStateException.class, () -> auctions.cancel(seller, id));
        long second = auctions.create(seller, ITEM, "Escudo", 1, 1_000L, HOUR);
        auctions.cancel(seller, second);
        assertEquals(1, auctions.pending(seller).size());
        assertIntegrity();
    }

    @Test void activeAuctionLimitPerSeller() throws Exception {
        auctions.create(seller, ITEM, "a", 1, 10L, HOUR); auctions.create(seller, ITEM, "b", 1, 10L, HOUR);
        assertThrows(IllegalStateException.class, () -> auctions.create(seller, ITEM, "c", 1, 10L, HOUR));
    }

    @Test void sellerOverMaxBalanceDefersSettlementWithoutLosingMoney() throws Exception {
        var tight = new AuctionService(storage, 5_000L, 0, 1000, 2, 2 * MIN, 2 * MIN, clock::get);
        admin.mint(ROOT, seller, 4_500L, "funding");
        long id = tight.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        tight.bid(alice, id, 1_000L);
        clock.addAndGet(HOUR + 1);
        assertEquals(0, tight.settleDue().size(), "no liquida: el vendedor superaría el máximo");
        assertEquals(99_000L, economy.getBalance(alice));
        assertIntegrity();
    }

    @Test void concurrentBiddersNeverLoseOrCreateMoney() throws Exception {
        long id = auctions.create(seller, ITEM, "Espada", 1, 1_000L, HOUR);
        int threads = 8;
        List<UUID> bidders = new ArrayList<>();
        for (int i = 0; i < threads; i++) { UUID b = UUID.randomUUID(); bidders.add(b); economy.ensureAccount(b, 0); admin.mint(ROOT, b, 50_000L, "funding"); }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final UUID b = bidders.get(i); final int n = i;
            fs.add(pool.submit(() -> {
                start.await();
                for (int round = 1; round <= 10; round++) {
                    try { auctions.bid(b, id, 1_000L + (round * threads + n) * 100L); } catch (IllegalStateException expected) { /* puja superada */ }
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : fs) f.get(120, TimeUnit.SECONDS);
        pool.shutdown();
        long balances = 0;
        for (UUID b : bidders) balances += economy.getBalance(b);
        var top = auctions.browse(10, 0).get(0);
        assertEquals(threads * 50_000L, balances + top.currentBidAc(), "saldos + puja retenida = fondos iniciales");
        assertIntegrity();
    }
}

package com.aetherium.economy.bank;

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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BankServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final AdminEconomyService.Actor ROOT = new AdminEconomyService.Actor("test:root", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private BankService bank;
    private final AtomicLong day = new AtomicLong(20_000);
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000_000L, 10_000_000_000_000L);
        bank = new BankService(storage, MAX, day::get);
        economy.ensureAccount(alice, 0); economy.ensureAccount(bob, 0);
        admin.mint(ROOT, alice, 1_000_000L, "funding"); admin.mint(ROOT, bob, 1_000_000L, "funding");
    }

    private void assertIntegrity() throws Exception { assertTrue(new IntegrityService(storage).check().ok()); }

    @Test void depositAndWithdrawMoveMoneyWithoutChangingSupply() throws Exception {
        assertEquals(400_000L, bank.deposit(alice, 400_000L));
        assertEquals(600_000L, economy.getBalance(alice));
        assertEquals(150_000L, bank.withdraw(alice, 250_000L));
        assertEquals(850_000L, economy.getBalance(alice));
        assertIntegrity();
    }

    @Test void overdraftsAndInvalidAmountsAreRejected() throws Exception {
        assertThrows(IllegalStateException.class, () -> bank.deposit(alice, 1_000_001L));
        assertThrows(IllegalStateException.class, () -> bank.withdraw(alice, 1L));
        assertThrows(IllegalArgumentException.class, () -> bank.deposit(alice, 0));
        assertThrows(IllegalArgumentException.class, () -> bank.withdraw(alice, -5));
        assertEquals(1_000_000L, economy.getBalance(alice));
        assertEquals(0L, bank.balance(alice));
        assertIntegrity();
    }

    @Test void frozenAccountsCannotUseTheBank() throws Exception {
        bank.deposit(alice, 1_000L);
        admin.setFrozen(ROOT, alice, true, "investigation");
        assertThrows(IllegalStateException.class, () -> bank.deposit(alice, 10L));
        assertThrows(IllegalStateException.class, () -> bank.withdraw(alice, 10L));
        assertEquals(1_000L, bank.balance(alice));
    }

    @Test void bankBalanceHonoursTheMaximum() throws Exception {
        var small = new BankService(storage, 1_500L, day::get);
        small.deposit(alice, 1_000L);
        assertThrows(IllegalStateException.class, () -> small.deposit(alice, 501L));
        assertEquals(1_000L, small.balance(alice));
        assertEquals(999_000L, economy.getBalance(alice), "el rechazo no debita el monedero");
        assertIntegrity();
    }

    @Test void interestIsPaidOncePerDayAndKeepsTheLedgerBalanced() throws Exception {
        bank.deposit(alice, 1_000_000L);
        assertEquals(0L, bank.applyInterest(100, 1_000_000L, 1_000_000L).totalAc(), "el mismo día del depósito no cobra");
        day.incrementAndGet();
        var first = bank.applyInterest(100, 1_000_000L, 1_000_000L);     // 1 %
        assertEquals(10_000L, first.totalAc());
        assertEquals(1_010_000L, bank.balance(alice));
        assertEquals(0L, bank.applyInterest(100, 1_000_000L, 1_000_000L).totalAc(), "repetir el mismo día no paga otra vez");
        assertIntegrity();
        day.incrementAndGet();
        assertEquals(10_100L, bank.applyInterest(100, 1_000_000L, 1_000_000L).totalAc());
        assertIntegrity();
    }

    @Test void interestRespectsPerAccountAndGlobalCaps() throws Exception {
        bank.deposit(alice, 1_000_000L); bank.deposit(bob, 1_000_000L);
        day.incrementAndGet();
        var capped = bank.applyInterest(100, 3_000L, 1_000_000L);        // 10 000 -> 3 000 por cuenta
        assertEquals(6_000L, capped.totalAc());
        day.incrementAndGet();
        var global = bank.applyInterest(100, 1_000_000L, 6_000L + 5_000L);   // ya se emitieron 6 000 en 24 h: cupo 5 000
        assertEquals(5_000L, global.totalAc());
        assertIntegrity();
    }

    @Test void disabledRateAndFrozenAccountsGetNothing() throws Exception {
        bank.deposit(alice, 1_000_000L); bank.deposit(bob, 1_000_000L);
        day.incrementAndGet();
        assertEquals(0L, bank.applyInterest(0, 1, 1).totalAc());
        admin.setFrozen(ROOT, bob, true, "investigation");
        var r = bank.applyInterest(100, 1_000_000L, 1_000_000L);
        assertEquals(10_000L, r.totalAc());
        assertEquals(1_000_000L, bank.balance(bob));
        assertThrows(IllegalArgumentException.class, () -> bank.applyInterest(1001, 1, 1));
        assertIntegrity();
    }

    @Test void interestNeverPushesTheBankBalanceOverTheMaximum() throws Exception {
        var tight = new BankService(storage, 1_005_000L, day::get);
        tight.deposit(alice, 1_000_000L);
        day.incrementAndGet();
        assertEquals(5_000L, tight.applyInterest(100, 1_000_000L, 1_000_000L).totalAc());
        assertEquals(1_005_000L, tight.balance(alice));
        assertIntegrity();
    }

    @Test void concurrentDepositsAndWithdrawalsConserveMoney() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final boolean depositing = t % 2 == 0;
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < 25; i++) {
                    try { if (depositing) bank.deposit(alice, 1_000L); else bank.withdraw(alice, 700L); }
                    catch (IllegalStateException expected) { /* saldo insuficiente: válido */ }
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(120, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1_000_000L, economy.getBalance(alice) + bank.balance(alice));
        assertTrue(bank.balance(alice) >= 0);
        assertIntegrity();
    }
}

package com.aetherium.economy.contract;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContractServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final long HOUR = 3_600_000L, DAY = 24 * HOUR;
    private static final AdminEconomyService.Actor ROOT = new AdminEconomyService.Actor("test:root", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private ContractService contracts;
    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private final UUID boss = UUID.randomUUID(), worker = UUID.randomUUID(), other = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000L, 10_000_000_000L);
        // impuesto 5 %, 2 activos por empleador, 2 días para entregar, 1 día de revisión
        contracts = new ContractService(storage, MAX, 500, 2, 2 * DAY, DAY, clock::get);
        for (UUID u : List.of(boss, worker, other)) economy.ensureAccount(u, 0);
        admin.mint(ROOT, boss, 100_000L, "funding");
    }

    private void assertIntegrity() throws Exception {
        var report = new IntegrityService(storage).check();
        assertTrue(report.ok(), "diferencia " + report.difference());
    }

    private long newContract(long reward) throws Exception { return contracts.create(boss, "Traer 64 de hierro", reward, 7 * DAY); }

    @Test void creatingHoldsTheRewardAndValidatesInput() throws Exception {
        newContract(10_000L);
        assertEquals(90_000L, economy.getBalance(boss));
        assertIntegrity();
        assertThrows(IllegalStateException.class, () -> contracts.create(boss, "x", 1_000_000L, DAY));     // sin fondos
        assertThrows(IllegalArgumentException.class, () -> contracts.create(boss, " ", 10L, DAY));
        assertThrows(IllegalArgumentException.class, () -> contracts.create(boss, "x".repeat(121), 10L, DAY));
        assertThrows(IllegalArgumentException.class, () -> contracts.create(boss, "x", 0L, DAY));
        assertEquals(90_000L, economy.getBalance(boss));
        assertIntegrity();
    }

    @Test void activeContractLimitPerEmployer() throws Exception {
        newContract(10L); newContract(10L);
        assertThrows(IllegalStateException.class, () -> newContract(10L));
    }

    @Test void fullFlowPaysTheWorkerNetOfTaxExactlyOnce() throws Exception {
        long id = newContract(10_000L);
        contracts.accept(worker, id);
        contracts.submit(worker, id);
        assertEquals(9_500L, contracts.approve(boss, id));
        assertEquals(9_500L, economy.getBalance(worker));
        assertThrows(IllegalStateException.class, () -> contracts.approve(boss, id));
        assertEquals(9_500L, economy.getBalance(worker));
        var report = new IntegrityService(storage).check();
        assertEquals(500L, report.burned());
        assertTrue(report.ok());
    }

    @Test void onlyTheRightPlayersCanActOnAContract() throws Exception {
        long id = newContract(10_000L);
        assertThrows(IllegalStateException.class, () -> contracts.accept(boss, id));            // propio
        contracts.accept(worker, id);
        assertThrows(IllegalStateException.class, () -> contracts.accept(other, id));           // ya aceptado
        assertThrows(IllegalStateException.class, () -> contracts.submit(other, id));
        contracts.submit(worker, id);
        assertThrows(IllegalStateException.class, () -> contracts.approve(other, id));
        assertThrows(IllegalStateException.class, () -> contracts.approve(worker, id));
        assertThrows(IllegalStateException.class, () -> contracts.reject(other, id));
        assertEquals(0L, economy.getBalance(worker));
    }

    @Test void cancelRefundsOnlyOpenContractsOfTheEmployer() throws Exception {
        long id = newContract(10_000L);
        assertThrows(IllegalStateException.class, () -> contracts.cancel(other, id));
        contracts.cancel(boss, id);
        assertEquals(100_000L, economy.getBalance(boss));
        assertThrows(IllegalStateException.class, () -> contracts.cancel(boss, id));
        long second = newContract(5_000L);
        contracts.accept(worker, second);
        assertThrows(IllegalStateException.class, () -> contracts.cancel(boss, second));
        assertIntegrity();
    }

    @Test void abandonReopensTheContractForSomeoneElse() throws Exception {
        long id = newContract(10_000L);
        contracts.accept(worker, id);
        assertThrows(IllegalStateException.class, () -> contracts.abandon(other, id));
        contracts.abandon(worker, id);
        contracts.accept(other, id);
        contracts.submit(other, id);
        contracts.approve(boss, id);
        assertEquals(9_500L, economy.getBalance(other));
        assertEquals(0L, economy.getBalance(worker));
    }

    @Test void rejectionsAreLimited() throws Exception {
        long id = newContract(10_000L);
        contracts.accept(worker, id);
        for (int i = 0; i < ContractService.MAX_REJECTIONS; i++) { contracts.submit(worker, id); contracts.reject(boss, id); }
        contracts.submit(worker, id);
        assertThrows(IllegalStateException.class, () -> contracts.reject(boss, id));
        contracts.approve(boss, id);
        assertEquals(9_500L, economy.getBalance(worker));
    }

    @Test void unacceptedContractsExpireAndRefundTheEmployer() throws Exception {
        newContract(10_000L);
        clock.addAndGet(7 * DAY + 1);
        var events = contracts.settleDue();
        assertEquals(1, events.size());
        assertEquals(ContractService.EventType.EXPIRED_REFUNDED, events.get(0).type());
        assertEquals(100_000L, economy.getBalance(boss));
        assertEquals(0, contracts.settleDue().size(), "no reembolsa dos veces");
        assertIntegrity();
    }

    @Test void missedDeliveryDeadlineRefundsTheEmployerAndBlocksLateSubmit() throws Exception {
        long id = newContract(10_000L);
        contracts.accept(worker, id);
        clock.addAndGet(2 * DAY + 1);
        assertThrows(IllegalStateException.class, () -> contracts.submit(worker, id));
        assertEquals(1, contracts.settleDue().size());
        assertEquals(100_000L, economy.getBalance(boss));
        assertEquals(0L, economy.getBalance(worker));
        assertIntegrity();
    }

    @Test void silentEmployerIsAutoApprovedAfterTheReviewWindow() throws Exception {
        long id = newContract(10_000L);
        contracts.accept(worker, id);
        contracts.submit(worker, id);
        clock.addAndGet(DAY - 1);
        assertEquals(0, contracts.settleDue().size());
        clock.addAndGet(2);
        var events = contracts.settleDue();
        assertEquals(ContractService.EventType.AUTO_APPROVED, events.get(0).type());
        assertEquals(9_500L, economy.getBalance(worker));
        assertEquals(0, contracts.settleDue().size());
        assertIntegrity();
    }

    @Test void frozenAccountsAreBlockedAndSettlementIsDeferredNotLost() throws Exception {
        long id = newContract(10_000L);
        admin.setFrozen(ROOT, worker, true, "investigation");
        assertThrows(IllegalStateException.class, () -> contracts.accept(worker, id));
        admin.setFrozen(ROOT, worker, false, "cleared");
        admin.setFrozen(ROOT, boss, true, "investigation");
        assertThrows(IllegalStateException.class, () -> contracts.create(boss, "x", 10L, DAY));
        clock.addAndGet(7 * DAY + 1);
        assertEquals(0, contracts.settleDue().size(), "el reembolso espera a que se desbloquee");
        assertIntegrity();                                   // el dinero sigue retenido, no se perdió
        admin.setFrozen(ROOT, boss, false, "cleared");
        assertEquals(1, contracts.settleDue().size());
        assertEquals(100_000L, economy.getBalance(boss));
        assertIntegrity();
    }

    @Test void concurrentWorkersCannotBothAccept() throws Exception {
        long id = newContract(10_000L);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID w = UUID.randomUUID();
            fs.add(pool.submit(() -> { start.await(); try { contracts.accept(w, id); wins.incrementAndGet(); } catch (IllegalStateException expected) { } return null; }));
        }
        start.countDown();
        for (var f : fs) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, wins.get());
        assertIntegrity();
    }

    @Test void browseListsOnlyOpenUnexpiredContracts() throws Exception {
        long a = newContract(10L); long b = newContract(20L);
        contracts.accept(worker, a);
        assertEquals(1, contracts.browse(10, 0).size());
        assertEquals(2, contracts.mine(boss).size());
        assertEquals(1, contracts.mine(worker).size());
        clock.addAndGet(7 * DAY + 1);
        assertEquals(0, contracts.browse(10, 0).size());
    }
}

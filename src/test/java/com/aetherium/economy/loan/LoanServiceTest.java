package com.aetherium.economy.loan;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.admin.IntegrityService;
import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoanServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final long HOUR = 3_600_000L, DAY = 24 * HOUR;
    private static final AdminEconomyService.Actor ROOT = new AdminEconomyService.Actor("test:root", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private LoanService loans;
    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private final UUID bank = UUID.randomUUID(), debtor = UUID.randomUUID(), third = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000L, 10_000_000_000L);
        // interés máx 50 %, plazo máx 30 días, 2 préstamos activos por deudor, ofertas de 1 día
        loans = new LoanService(storage, MAX, 5_000, 30, 2, DAY, clock::get);
        for (UUID u : List.of(bank, debtor, third)) economy.ensureAccount(u, 0);
        admin.mint(ROOT, bank, 100_000L, "funding");
        admin.mint(ROOT, debtor, 1_000L, "funding");
    }

    private void assertIntegrity() throws Exception {
        var report = new IntegrityService(storage).check();
        assertTrue(report.ok(), "diferencia " + report.difference());
    }

    @Test void offerHoldsPrincipalAndAcceptReleasesIt() throws Exception {
        long id = loans.offer(bank, debtor, 10_000L, 1_000, 7);
        assertEquals(90_000L, economy.getBalance(bank));
        assertIntegrity();
        assertThrows(IllegalStateException.class, () -> loans.accept(third, id), "solo el destinatario acepta");
        loans.accept(debtor, id);
        assertEquals(11_000L, economy.getBalance(debtor));
        assertThrows(IllegalStateException.class, () -> loans.accept(debtor, id), "no se acepta dos veces");
        assertEquals(11_000L, loans.mine(debtor).get(0).totalDueAc());
        assertIntegrity();
    }

    @Test void validationRejectsBadTerms() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> loans.offer(bank, bank, 100L, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> loans.offer(bank, debtor, 0L, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> loans.offer(bank, debtor, 100L, 5_001, 1));
        assertThrows(IllegalArgumentException.class, () -> loans.offer(bank, debtor, 100L, 100, 31));
        assertThrows(IllegalStateException.class, () -> loans.offer(bank, debtor, 1_000_000L, 0, 1), "sin saldo");
        assertEquals(100_000L, economy.getBalance(bank));
    }

    @Test void repaymentPaysTheLenderWithInterestAndClosesTheLoan() throws Exception {
        long id = loans.offer(bank, debtor, 10_000L, 1_000, 7);
        loans.accept(debtor, id);
        admin.mint(ROOT, debtor, 5_000L, "ingresos");
        assertEquals(6_000L, loans.repay(debtor, id, 5_000L));
        assertEquals(0L, loans.repay(debtor, id, 999_999L), "no paga más de lo adeudado");
        assertEquals(100_000L + 1_000L, economy.getBalance(bank));
        assertThrows(IllegalStateException.class, () -> loans.repay(debtor, id, 1L), "ya está pagado");
        assertTrue(loans.mine(bank).isEmpty());
        assertIntegrity();
    }

    @Test void lenderCanCollectOnlyAfterDueAndOnlyWhatIsOwedAndAvailable() throws Exception {
        long id = loans.offer(bank, debtor, 10_000L, 1_000, 7);
        loans.accept(debtor, id);
        assertThrows(IllegalStateException.class, () -> loans.collect(bank, id), "aún no vence");
        clock.addAndGet(8 * DAY);
        assertThrows(IllegalStateException.class, () -> loans.collect(third, id), "no es el prestamista");
        assertEquals(11_000L, loans.collect(bank, id));
        assertEquals(0L, economy.getBalance(debtor));
        assertIntegrity();
    }

    @Test void partialCollectionLeavesDefaultedDebtThatCanStillBeRepaid() throws Exception {
        long id = loans.offer(bank, debtor, 10_000L, 1_000, 7);
        loans.accept(debtor, id);
        // el deudor gasta casi todo
        economy.transfer(debtor, third, 10_500L, "gasto");
        clock.addAndGet(8 * DAY);
        assertEquals(500L, loans.collect(bank, id));
        assertEquals("DEFAULTED", loans.mine(bank).get(0).status());
        assertThrows(IllegalStateException.class, () -> loans.collect(bank, id), "sin saldo para cobrar");
        admin.mint(ROOT, debtor, 20_000L, "ingresos");
        assertEquals(0L, loans.repay(debtor, id, 10_500L));
        assertTrue(loans.mine(debtor).isEmpty());
        assertIntegrity();
    }

    @Test void offersCanBeWithdrawnRejectedOrExpireWithRefund() throws Exception {
        long a = loans.offer(bank, debtor, 10_000L, 0, 1);
        long b = loans.offer(bank, debtor, 10_000L, 0, 1);
        long c = loans.offer(bank, debtor, 10_000L, 0, 1);
        loans.closeOffer(bank, a);
        loans.closeOffer(debtor, b);
        assertThrows(IllegalStateException.class, () -> loans.closeOffer(third, c));
        assertEquals(80_000L, economy.getBalance(bank));
        clock.addAndGet(2 * DAY);
        assertThrows(IllegalStateException.class, () -> loans.accept(debtor, c), "oferta vencida");
        var events = loans.settleDue();
        assertEquals(1, events.size());
        assertEquals(100_000L, economy.getBalance(bank));
        assertTrue(loans.settleDue().isEmpty(), "idempotente");
        assertIntegrity();
    }

    @Test void borrowerActiveLoanLimitAndFrozenAccounts() throws Exception {
        long a = loans.offer(bank, debtor, 1_000L, 0, 1), b = loans.offer(bank, debtor, 1_000L, 0, 1), c = loans.offer(bank, debtor, 1_000L, 0, 1);
        loans.accept(debtor, a); loans.accept(debtor, b);
        assertThrows(IllegalStateException.class, () -> loans.accept(debtor, c), "máximo 2 activos");
        admin.setFrozen(ROOT, debtor, true, "test");
        assertThrows(IllegalStateException.class, () -> loans.repay(debtor, a, 10L));
        clock.addAndGet(2 * DAY);
        assertThrows(IllegalStateException.class, () -> loans.collect(bank, a), "no se cobra a cuenta bloqueada");
        assertIntegrity();
    }
}

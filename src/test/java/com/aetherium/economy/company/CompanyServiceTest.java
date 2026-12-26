package com.aetherium.economy.company;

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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompanyServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final long HOUR = 3_600_000L;
    private static final AdminEconomyService.Actor ROOT = new AdminEconomyService.Actor("test:root", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private CompanyService companies;
    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private final UUID boss = UUID.randomUUID(), mgr = UUID.randomUUID(), emp = UUID.randomUUID(), outsider = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000L, 10_000_000_000L);
        // tarifa 1000, hasta 4 miembros, gerente 5000 AC / 24 h, invitaciones 1 hora
        companies = new CompanyService(storage, MAX, 1_000L, 4, 5_000L, HOUR, clock::get);
        for (UUID u : List.of(boss, mgr, emp, outsider)) economy.ensureAccount(u, 0);
        admin.mint(ROOT, boss, 100_000L, "funding");
        admin.mint(ROOT, emp, 10_000L, "funding");
        admin.mint(ROOT, outsider, 10_000L, "funding");
    }

    private void assertIntegrity() throws Exception {
        var report = new IntegrityService(storage).check();
        assertTrue(report.ok(), "diferencia " + report.difference());
    }

    private void team() throws Exception {
        companies.create(boss, "Forja Real");
        companies.invite(boss, mgr); companies.accept(mgr, "forja real");
        companies.invite(boss, emp); companies.accept(emp, "Forja Real");
        companies.setRole(boss, mgr, CompanyService.Role.MANAGER);
    }

    @Test void foundingBurnsTheFeeAndValidatesTheName() throws Exception {
        companies.create(boss, "Forja Real");
        assertEquals(99_000L, economy.getBalance(boss));
        assertIntegrity();
        assertThrows(IllegalArgumentException.class, () -> companies.create(emp, "ab"));
        assertThrows(IllegalArgumentException.class, () -> companies.create(emp, "Mala<>Idea"));
        assertThrows(IllegalStateException.class, () -> companies.create(emp, "FORJA real"), "nombre duplicado sin importar mayúsculas");
        assertThrows(IllegalStateException.class, () -> companies.create(boss, "Otra Empresa"), "solo una empresa por jugador");
        assertEquals(10_000L, economy.getBalance(emp));
    }

    @Test void foundingFailsWithoutFundsAndChargesNothing() throws Exception {
        UUID poor = UUID.randomUUID();
        economy.ensureAccount(poor, 0);
        admin.mint(ROOT, poor, 500L, "funding");
        assertThrows(IllegalStateException.class, () -> companies.create(poor, "Pobres SA"));
        assertEquals(500L, economy.getBalance(poor));
        assertEquals(null, companies.of(poor));
        assertIntegrity();
    }

    @Test void invitationsAreRequiredExpireAndAreLimitedByMemberCap() throws Exception {
        companies.create(boss, "Forja Real");
        assertThrows(IllegalStateException.class, () -> companies.accept(emp, "Forja Real"), "sin invitación");
        companies.invite(boss, emp);
        clock.addAndGet(2 * HOUR);
        assertThrows(IllegalStateException.class, () -> companies.accept(emp, "Forja Real"), "invitación vencida");
        assertThrows(IllegalStateException.class, () -> companies.invite(emp, outsider), "un no miembro no invita");
        companies.invite(boss, emp); companies.accept(emp, "Forja Real");
        assertThrows(IllegalStateException.class, () -> companies.invite(boss, emp), "ya es miembro");
        companies.invite(boss, mgr); companies.accept(mgr, "Forja Real");
        companies.invite(boss, outsider); companies.accept(outsider, "Forja Real");
        UUID fifth = UUID.randomUUID();
        economy.ensureAccount(fifth, 0);
        assertThrows(IllegalStateException.class, () -> companies.invite(boss, fifth), "tope de 4 miembros");
        assertEquals(4, companies.of(boss).members());
    }

    @Test void treasuryFlowKeepsIntegrityAndOnlyTheOwnerWithdraws() throws Exception {
        team();
        assertEquals(20_000L, companies.deposit(boss, 20_000L));
        companies.deposit(emp, 1_000L);
        assertIntegrity();
        assertThrows(IllegalStateException.class, () -> companies.deposit(outsider, 10L), "no miembro");
        assertThrows(IllegalStateException.class, () -> companies.withdraw(mgr, 10L), "gerente no retira");
        assertThrows(IllegalStateException.class, () -> companies.withdraw(boss, 21_001L), "sin fondos");
        assertThrows(IllegalStateException.class, () -> companies.deposit(emp, 1_000_000L), "saldo insuficiente");
        assertEquals(1_000L, companies.withdraw(boss, 20_000L));
        assertEquals(99_000L, economy.getBalance(boss));
        assertIntegrity();
    }

    @Test void managersHaveARollingDailyPayoutLimit() throws Exception {
        team();
        companies.deposit(boss, 50_000L);
        companies.pay(mgr, emp, 3_000L);
        assertThrows(IllegalStateException.class, () -> companies.pay(mgr, emp, 2_001L), "excede 5000 en 24h");
        companies.pay(mgr, emp, 2_000L);
        assertEquals(15_000L, economy.getBalance(emp));
        clock.addAndGet(25 * HOUR);
        companies.pay(mgr, emp, 5_000L);
        companies.pay(boss, emp, 20_000L); // el dueño no tiene tope
        assertThrows(IllegalStateException.class, () -> companies.pay(emp, mgr, 1L), "un miembro común no paga");
        assertThrows(IllegalStateException.class, () -> companies.pay(boss, outsider, 1L), "solo a miembros");
        assertIntegrity();
    }

    @Test void kickLeaveAndRolesFollowThePermissionRules() throws Exception {
        team();
        assertThrows(IllegalStateException.class, () -> companies.kick(mgr, boss), "no se expulsa al dueño");
        assertThrows(IllegalStateException.class, () -> companies.kick(emp, mgr), "un miembro no expulsa");
        assertThrows(IllegalStateException.class, () -> companies.setRole(mgr, emp, CompanyService.Role.MANAGER), "solo el dueño asciende");
        assertThrows(IllegalStateException.class, () -> companies.leave(boss), "el dueño no sale");
        companies.kick(mgr, emp);
        assertEquals(null, companies.of(emp));
        companies.leave(mgr);
        assertEquals(1, companies.of(boss).members());
        companies.create(emp, "Nueva Era"); // ya libre para fundar otra
    }

    @Test void dissolvingReturnsTheTreasuryAndFreesTheName() throws Exception {
        team();
        companies.deposit(boss, 30_000L);
        long before = economy.getBalance(boss);
        assertEquals(30_000L, companies.dissolve(boss));
        assertEquals(before + 30_000L, economy.getBalance(boss));
        assertEquals(null, companies.of(emp));
        assertEquals(null, companies.of(boss));
        assertThrows(IllegalStateException.class, () -> companies.dissolve(boss));
        assertIntegrity();
        companies.create(emp, "Forja Real"); // el nombre quedó libre
        assertNotNull(companies.of(emp));
    }

    @Test void frozenAccountsCannotMoveCompanyMoney() throws Exception {
        team();
        companies.deposit(boss, 10_000L);
        admin.setFrozen(ROOT, emp, true, "test");
        assertThrows(IllegalStateException.class, () -> companies.deposit(emp, 100L));
        assertThrows(IllegalStateException.class, () -> companies.pay(boss, emp, 100L), "no se paga a cuenta bloqueada");
        assertIntegrity();
    }

    @Test void concurrentWithdrawalsNeverOverdrawTheTreasury() throws Exception {
        team();
        companies.deposit(boss, 10_000L);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 16; i++) fs.add(pool.submit(() -> {
            go.await();
            try { companies.withdraw(boss, 1_000L); ok.incrementAndGet(); } catch (IllegalStateException | java.sql.SQLException expected) { }
            return null;
        }));
        go.countDown();
        for (Future<?> f : fs) f.get(30, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertEquals(10, ok.get());
        assertEquals(0L, companies.of(boss).treasuryAc());
        assertIntegrity();
    }
}

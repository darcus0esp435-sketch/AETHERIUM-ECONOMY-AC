package com.aetherium.economy.admin;

import com.aetherium.economy.admin.AdminEconomyService.Actor;
import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminEconomyServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private final Actor root = new Actor("test:root", p -> true);
    private final Actor nobody = new Actor("test:nobody", p -> false);
    private final UUID account = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000L, 1_500L);
        economy.ensureAccount(account, 0);
        economy.ensureAccount(other, 0);
    }

    private void assertIntegrity() throws Exception {
        assertTrue(new IntegrityService(storage).check().ok());
    }

    @Test void everyAdminOperationNeedsItsOwnPermission() throws Exception {
        assertThrows(SecurityException.class, () -> admin.mint(nobody, account, 10, "reason"));
        assertThrows(SecurityException.class, () -> admin.mint(null, account, 10, "reason"));
        assertThrows(SecurityException.class, () -> admin.burn(nobody, account, 10, "reason"));
        assertThrows(SecurityException.class, () -> admin.setFrozen(nobody, account, true, "reason"));
        assertThrows(SecurityException.class, () -> admin.auditLog(nobody, 10));
        Actor onlyMint = new Actor("test:minter", p -> p.equals(EconomyPermissions.MINT));
        admin.mint(onlyMint, account, 10, "allowed");
        assertThrows(SecurityException.class, () -> admin.burn(onlyMint, account, 5, "denied"));
        assertEquals(10L, economy.getBalance(account));
    }

    @Test void reasonIsMandatoryAndAmountsAreValidated() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, account, 10, null));
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, account, 10, "  "));
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, account, 10, "ab"));
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, account, 0, "reason"));
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, account, -5, "reason"));
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, UUID.randomUUID(), 10, "ghost account"));
        assertEquals(0L, economy.getBalance(account));
    }

    @Test void mintRespectsPerOperationAndDailyLimits() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> admin.mint(root, account, 1_001, "too much"));
        admin.mint(root, account, 1_000, "first");
        assertThrows(IllegalStateException.class, () -> admin.mint(root, account, 501, "second"));
        admin.mint(root, account, 500, "second");
        assertThrows(IllegalStateException.class, () -> admin.mint(root, account, 1, "third"));
        try (Connection c = storage.open(); Statement s = c.createStatement()) {
            s.executeUpdate("UPDATE economy_transactions SET created_at = datetime('now', '-2 day') WHERE transaction_type = 'MINT'");
        }
        admin.mint(root, account, 1_000, "next day");
        assertEquals(2_500L, economy.getBalance(account));
        assertIntegrity();
    }

    @Test void burnNeverGoesNegativeAndIsRecorded() throws Exception {
        admin.mint(root, account, 100, "funding");
        assertThrows(IllegalStateException.class, () -> admin.burn(root, account, 101, "too much"));
        admin.burn(root, account, 40, "tax correction");
        assertEquals(60L, economy.getBalance(account));
        var report = new IntegrityService(storage).check();
        assertEquals(40L, report.burned());
        assertTrue(report.ok());
    }

    @Test void frozenAccountsCannotSendOrReceiveTransfers() throws Exception {
        admin.mint(root, account, 100, "funding");
        admin.mint(root, other, 100, "funding");
        admin.setFrozen(root, account, true, "investigation");
        assertThrows(IllegalStateException.class, () -> economy.transfer(account, other, 10, "x"));
        assertThrows(IllegalStateException.class, () -> economy.transfer(other, account, 10, "x"));
        assertEquals(100L, economy.getBalance(account));
        admin.setFrozen(root, account, false, "cleared");
        economy.transfer(account, other, 10, "x");
        assertEquals(90L, economy.getBalance(account));
        assertIntegrity();
    }

    @Test void adminActionsAreAuditedWithActorAmountAndReason() throws Exception {
        admin.mint(root, account, 100, "funding");
        admin.burn(root, account, 10, "correction");
        admin.setFrozen(root, account, true, "suspicious");
        var log = admin.auditLog(root, 10);
        assertEquals(3, log.size());
        assertEquals("FREEZE", log.get(0).action());
        assertEquals("suspicious", log.get(0).reason());
        assertEquals("BURN", log.get(1).action());
        assertEquals(10L, log.get(1).amountAc());
        assertEquals("MINT", log.get(2).action());
        assertEquals("test:root", log.get(2).actor());
        assertEquals(account.toString(), log.get(2).target());
    }

    @Test void failedAdminOperationLeavesNoTrace() throws Exception {
        assertThrows(IllegalStateException.class, () -> admin.burn(root, account, 5, "nothing to burn"));
        assertEquals(0, admin.auditLog(root, 10).size());
        assertEquals(0L, new IntegrityService(storage).check().burned());
    }

    @Test void startingBalanceIsRecordedInTheLedger() throws Exception {
        UUID fresh = UUID.randomUUID();
        economy.ensureAccount(fresh, 250);
        economy.ensureAccount(fresh, 250);
        assertEquals(250L, economy.getBalance(fresh));
        var report = new IntegrityService(storage).check();
        assertEquals(250L, report.minted());
        assertTrue(report.ok());
        assertEquals(Set.of("STARTING_BALANCE"), Set.of(economy.getRecentTransactions(fresh, 10).get(0).type()));
    }

    @Test void integrityDetectsMoneyCreatedOutsideTheCore() throws Exception {
        admin.mint(root, account, 100, "funding");
        assertTrue(new IntegrityService(storage).check().ok());
        try (Connection c = storage.open(); Statement s = c.createStatement()) {
            s.executeUpdate("UPDATE economy_accounts SET balance_ac = balance_ac + 777 WHERE uuid = '" + account + "'");
        }
        var report = new IntegrityService(storage).check();
        assertEquals(777L, report.difference());
        assertTrue(!report.ok());
    }
}

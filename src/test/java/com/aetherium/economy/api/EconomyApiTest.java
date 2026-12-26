package com.aetherium.economy.api;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.admin.IntegrityService;
import com.aetherium.economy.bank.BankService;
import com.aetherium.economy.service.EconomyApiImpl;
import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EconomyApiTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyApi api;
    private BankService bank;
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        var economy = new EconomyService(storage, MAX);
        bank = new BankService(storage, MAX, () -> 20_000L);
        api = new EconomyApiImpl("AC", economy, bank);
        economy.ensureAccount(a, 0); economy.ensureAccount(b, 0);
        new AdminEconomyService(storage, MAX, 1_000_000L, 10_000_000L)
                .mint(new AdminEconomyService.Actor("test", p -> true), a, 5_000L, "funding");
    }

    @Test void exposesBalancesAndNetWorth() throws Exception {
        assertEquals("AC", api.currencyCode());
        bank.deposit(a, 2_000L);
        assertEquals(3_000L, api.balance(a));
        assertEquals(2_000L, api.bankBalance(a));
        assertEquals(5_000L, api.netWorth(a));
        assertEquals(0L, api.netWorth(UUID.randomUUID()));
    }

    @Test void transfersMoveExistingMoneyAndNeverCreateAny() throws Exception {
        api.transfer(a, b, 1_200L, "api test");
        assertEquals(3_800L, api.balance(a));
        assertEquals(1_200L, api.balance(b));
        assertTrue(new IntegrityService(storage).check().ok());
    }

    @Test void transferRejectsBadInput() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> api.transfer(a, b, 10, " "));
        assertThrows(IllegalArgumentException.class, () -> api.transfer(a, b, 0, "x"));
        assertThrows(IllegalStateException.class, () -> api.transfer(a, b, 999_999, "x"));
        assertEquals(5_000L, api.balance(a));
    }
}

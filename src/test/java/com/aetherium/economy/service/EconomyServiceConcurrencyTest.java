package com.aetherium.economy.service;

import com.aetherium.economy.storage.SqliteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Operaciones simultáneas contra SQLite real: el dinero se conserva y nunca hay saldos negativos. */
class EconomyServiceConcurrencyTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
    }

    private void seed(UUID id, long balance) throws Exception {
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO economy_accounts(uuid,balance_ac) VALUES(?,?)")) {
            p.setString(1, id.toString()); p.setLong(2, balance); p.executeUpdate();
        }
    }

    @Test void concurrentTransfersConserveMoneyAndNeverGoNegative() throws Exception {
        int accounts = 10, threads = 8, perThread = 60;
        long each = 10_000L;
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < accounts; i++) { UUID id = UUID.randomUUID(); ids.add(id); seed(id, each); }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger unexpected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int seed = t;
            futures.add(pool.submit(() -> {
                Random rnd = new Random(seed);
                start.await();
                for (int i = 0; i < perThread; i++) {
                    int from = rnd.nextInt(accounts);
                    int to = (from + 1 + rnd.nextInt(accounts - 1)) % accounts;
                    try { economy.transfer(ids.get(from), ids.get(to), 1 + rnd.nextInt(3_000), "stress"); }
                    catch (IllegalStateException insufficient) { /* saldo insuficiente: válido */ }
                    catch (Exception other) { unexpected.incrementAndGet(); }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) f.get(90, TimeUnit.SECONDS);
        pool.shutdown();
        long sum = 0;
        for (UUID id : ids) {
            long b = economy.getBalance(id);
            assertTrue(b >= 0, "saldo negativo");
            sum += b;
        }
        assertEquals(0, unexpected.get(), "ninguna transferencia debe fallar por bloqueo de base de datos");
        assertEquals(accounts * each, sum);
    }

    @Test void transferValidationRejectsBadInput() throws Exception {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        seed(a, 100);
        assertThrows(IllegalArgumentException.class, () -> economy.transfer(a, a, 10, "x"));
        assertThrows(IllegalArgumentException.class, () -> economy.transfer(a, b, 0, "x"));
        assertThrows(IllegalArgumentException.class, () -> economy.transfer(a, b, -5, "x"));
        assertThrows(IllegalStateException.class, () -> economy.transfer(a, b, 101, "x"));
        assertEquals(100, economy.getBalance(a));
        assertEquals(0, economy.getBalance(b));
    }
}

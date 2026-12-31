package com.aetherium.economy.coins;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.admin.IntegrityService;
import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoinServiceTest {
    private static final long MAX = 9_000_000_000_000_000_000L;
    private static final AdminEconomyService.Actor ADMIN = new AdminEconomyService.Actor("test:admin", p -> true);
    @TempDir Path temp;
    private SqliteStorage storage;
    private EconomyService economy;
    private AdminEconomyService admin;
    private CoinSigner signer;
    private CoinService coins;
    private final UUID player = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        storage = new SqliteStorage(temp.resolve("economy.db").toFile());
        storage.initialize();
        economy = new EconomyService(storage, MAX);
        admin = new AdminEconomyService(storage, MAX, 1_000_000_000_000L, 10_000_000_000_000L);
        signer = new CoinSigner(new byte[32]);
        coins = new CoinService(storage, CoinDenominations.defaults(), signer, MAX, 5_000);
        economy.ensureAccount(player, 0);
        economy.ensureAccount(other, 0);
        admin.mint(ADMIN, player, 2_000_000L, "test funding");
    }

    private void assertIntegrity() throws Exception {
        var report = new IntegrityService(storage).check();
        assertTrue(report.ok(), "diferencia de integridad: " + report.difference());
    }

    @Test void withdrawIssuesMinimalCoinsAndDebits() throws Exception {
        List<CoinService.Token> tokens = coins.issue(player, 1_010_100L);
        assertEquals(1L, tokens.stream().filter(t -> t.denomination().equals("silver")).count());
        assertEquals(10L, tokens.stream().filter(t -> t.denomination().equals("iron")).count());
        assertEquals(100L, tokens.stream().filter(t -> t.denomination().equals("copper")).count());
        assertEquals(2_000_000L - 1_010_100L, economy.getBalance(player));
        assertEquals(tokens.size(), tokens.stream().map(CoinService.Token::serial).distinct().count());
        assertTrue(tokens.stream().allMatch(coins::verify));
        assertIntegrity();
    }

    @Test void withdrawAndDepositRoundTripConservesMoney() throws Exception {
        List<CoinService.Token> tokens = coins.issue(player, 10_203L);
        long credited = 0;
        for (var t : tokens) credited += coins.redeem(other, t);
        assertEquals(10_203L, credited);
        assertEquals(10_203L, economy.getBalance(other));
        assertEquals(2_000_000L - 10_203L, economy.getBalance(player));
        assertIntegrity();
    }

    @Test void aCoinCanOnlyBeRedeemedOnce() throws Exception {
        var coin = coins.issue(player, 100L).get(0);
        assertEquals(1L, coins.redeem(other, coin));
        var second = assertThrows(CoinException.class, () -> coins.redeem(player, coin));
        assertEquals(CoinException.Reason.ALREADY_REDEEMED, second.reason());
        assertEquals(1L, economy.getBalance(other));
        assertIntegrity();
    }

    @Test void forgedTamperedAndUnknownCoinsAreRejected() throws Exception {
        var real = coins.issue(player, 100L).get(0);
        var inflated = new CoinService.Token(real.serial(), real.denomination(), 1_000_000L, real.signature());
        var relabeled = new CoinService.Token(real.serial(), "gold", real.valueAc(), real.signature());
        var badSignature = new CoinService.Token(real.serial(), real.denomination(), real.valueAc(), "AAAA");
        var foreign = new CoinService.Token(real.serial(), real.denomination(), real.valueAc(),
                new CoinSigner(new byte[] {1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32})
                        .sign(real.serial(), real.denomination(), real.valueAc()));
        for (var bad : List.of(inflated, relabeled, badSignature, foreign)) {
            var e = assertThrows(CoinException.class, () -> coins.redeem(other, bad));
            assertEquals(CoinException.Reason.INVALID_COIN, e.reason());
        }
        assertEquals(0L, economy.getBalance(other));
        assertEquals(1L, coins.redeem(other, real), "la moneda legítima sigue siendo canjeable");
        assertIntegrity();
    }

    @Test void properlySignedCoinMissingFromTheLedgerIsRejected() throws Exception {
        String serial = UUID.randomUUID().toString();
        var ghost = new CoinService.Token(serial, "gold", 1_000_000_000L, signer.sign(serial, "gold", 1_000_000_000L));
        assertTrue(coins.verify(ghost));
        var e = assertThrows(CoinException.class, () -> coins.redeem(other, ghost));
        assertEquals(CoinException.Reason.INVALID_COIN, e.reason());
        assertEquals(0L, economy.getBalance(other));
    }

    @Test void withdrawValidatesAmountsAndFunds() throws Exception {
        var small = new CoinService(storage, CoinDenominations.defaults(), signer, MAX, 5);
        assertEquals(CoinException.Reason.TOO_MANY_COINS, assertThrows(CoinException.class, () -> small.issue(player, 99L)).reason());
        assertThrows(IllegalArgumentException.class, () -> coins.issue(player, 0L));
        assertThrows(IllegalStateException.class, () -> coins.issue(player, 9_000_000L));
        Map<String, Long> custom = new LinkedHashMap<>();
        custom.put("a", 5L);
        var fives = new CoinService(storage, CoinDenominations.of(custom), signer, MAX, 36);
        assertThrows(IllegalArgumentException.class, () -> fives.issue(player, 12L));
        assertEquals(2_000_000L, economy.getBalance(player), "nada se debita si la retirada falla");
        assertIntegrity();
    }

    @Test void frozenAccountsCannotWithdrawOrDeposit() throws Exception {
        var coin = coins.issue(player, 100L).get(0);
        admin.setFrozen(ADMIN, other, true, "investigation");
        assertThrows(IllegalStateException.class, () -> coins.redeem(other, coin));
        admin.setFrozen(ADMIN, player, true, "investigation");
        assertThrows(IllegalStateException.class, () -> coins.issue(player, 100L));
        admin.setFrozen(ADMIN, other, false, "cleared");
        assertEquals(1L, coins.redeem(other, coin), "una moneda rechazada sigue canjeable (no se consumió)");
        assertIntegrity();
    }

    @Test void depositExceedingMaxBalanceRollsBackAndKeepsTheCoinRedeemable() throws Exception {
        var tiny = new CoinService(storage, CoinDenominations.defaults(), signer, 150L, 36);
        var coin = coins.issue(player, 1_000L).get(0);
        UUID rich = UUID.randomUUID();
        economy.ensureAccount(rich, 0);
        admin.mint(ADMIN, rich, 100L, "test");
        assertThrows(IllegalStateException.class, () -> tiny.redeem(rich, coin));
        assertEquals(100L, economy.getBalance(rich));
        assertEquals(1_000L, coins.redeem(other, coin));
        assertIntegrity();
    }

    @Test void concurrentRedeemOfTheSameCoinCreditsExactlyOnce() throws Exception {
        var coin = coins.issue(player, 1_000L).get(0);
        int threads = 8;
        List<UUID> receivers = new ArrayList<>();
        for (int i = 0; i < threads; i++) { UUID id = UUID.randomUUID(); receivers.add(id); economy.ensureAccount(id, 0); }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger unexpected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (UUID id : receivers) {
            futures.add(pool.submit(() -> {
                start.await();
                try { coins.redeem(id, coin); wins.incrementAndGet(); }
                catch (CoinException expected) { if (expected.reason() != CoinException.Reason.ALREADY_REDEEMED) unexpected.incrementAndGet(); }
                catch (Exception other) { unexpected.incrementAndGet(); }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, wins.get());
        assertEquals(0, unexpected.get());
        long total = 0;
        for (UUID id : receivers) total += economy.getBalance(id);
        assertEquals(1_000L, total);
        assertIntegrity();
    }

    @Test void issuedValueIsFixedByTheLedgerEvenIfDenominationsChangeLater() throws Exception {
        var coin = coins.issue(player, 100L).get(0);
        Map<String, Long> changed = new LinkedHashMap<>();
        changed.put("iron", 250L);
        changed.put("copper", 1L);
        var reconfigured = new CoinService(storage, CoinDenominations.of(changed), signer, MAX, 36);
        assertEquals(1L, reconfigured.redeem(other, coin), "se acredita el valor con el que se emitió");
        assertFalse(reconfigured.denominations().byKey("silver").isPresent());
    }
}

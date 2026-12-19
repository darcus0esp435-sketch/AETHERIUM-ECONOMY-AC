package com.aetherium.economy.bank;

import com.aetherium.economy.service.AccountGuard;
import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Banco: ahorro separado del monedero. Depositar/retirar mueve dinero sin crear ni destruir suministro. El único
 * dinero nuevo es el interés (BANK_INTEREST), emitido aquí dentro del Economy Core con tres controles: tasa diaria
 * configurable (0 = desactivado), tope por cuenta y tope total de emisión en 24 h. Una cuenta recibe como mucho una
 * vez por día de calendario (idempotente) y las cuentas bloqueadas no cobran interés.
 */
public final class BankService {
    public record Interest(long accounts, long totalAc) {}

    private static final int BATCH = 200;
    private final SqliteStorage storage;
    private final long maxBalance;
    private final LongSupplier epochDay;

    /** @param epochDay día actual (días desde 1970 UTC); inyectable para pruebas. */
    public BankService(SqliteStorage storage, long maxBalance, LongSupplier epochDay) {
        this.storage = storage; this.maxBalance = maxBalance; this.epochDay = epochDay;
    }

    public long balance(UUID account) throws SQLException {
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement("SELECT balance_ac FROM bank_accounts WHERE uuid = ?")) {
            p.setString(1, account.toString());
            try (ResultSet r = p.executeQuery()) { return r.next() ? r.getLong(1) : 0L; }
        }
    }

    /** Monedero -> banco. Devuelve el nuevo saldo bancario. */
    public long deposit(UUID account, long amount) throws SQLException {
        requirePositive(amount);
        if (amount > maxBalance) throw new IllegalStateException("Superaría el saldo bancario máximo");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, account);
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?",
                        amount, account.toString(), amount) != 1) throw new IllegalStateException("Saldo insuficiente");
                try (PreparedStatement ensure = c.prepareStatement("INSERT OR IGNORE INTO bank_accounts(uuid, balance_ac, last_interest_day) VALUES(?, 0, ?)")) {
                    ensure.setString(1, account.toString()); ensure.setLong(2, epochDay.getAsLong()); ensure.executeUpdate();
                }
                if (update(c, "UPDATE bank_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                        amount, account.toString(), maxBalance - amount) != 1) throw new IllegalStateException("Superaría el saldo bancario máximo");
                AccountGuard.ledger(c, "BANK_DEPOSIT", account, null, amount, "bank deposit");
                long result = scalar(c, "SELECT balance_ac FROM bank_accounts WHERE uuid = ?", account.toString());
                c.commit();
                return result;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Banco -> monedero. Devuelve el nuevo saldo bancario. */
    public long withdraw(UUID account, long amount) throws SQLException {
        requirePositive(amount);
        if (amount > maxBalance) throw new IllegalStateException("Superaría el saldo máximo");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, account);
                if (update(c, "UPDATE bank_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?",
                        amount, account.toString(), amount) != 1) throw new IllegalStateException("Saldo bancario insuficiente");
                try (PreparedStatement ensure = c.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)")) {
                    ensure.setString(1, account.toString()); ensure.executeUpdate();
                }
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                        amount, account.toString(), maxBalance - amount) != 1) throw new IllegalStateException("Superaría el saldo máximo del monedero");
                AccountGuard.ledger(c, "BANK_WITHDRAW", null, account, amount, "bank withdraw");
                long result = scalar(c, "SELECT balance_ac FROM bank_accounts WHERE uuid = ?", account.toString());
                c.commit();
                return result;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Abona el interés del día. Seguro de repetir: cada cuenta se abona una sola vez por día. Si se alcanza el tope de
     * emisión de 24 h las cuentas restantes quedan pendientes para la siguiente ejecución.
     *
     * @param bpsPerDay        interés diario en puntos básicos (0..1000); 0 no hace nada
     * @param maxPerAccount    tope de interés por cuenta y día
     * @param maxTotalPer24h   tope de interés total emitido en 24 h
     */
    public Interest applyInterest(long bpsPerDay, long maxPerAccount, long maxTotalPer24h) throws SQLException {
        if (bpsPerDay < 0 || bpsPerDay > 1000) throw new IllegalArgumentException("La tasa diaria debe estar entre 0 y 1000 puntos básicos");
        if (bpsPerDay == 0) return new Interest(0, 0);
        if (maxPerAccount <= 0 || maxTotalPer24h <= 0) throw new IllegalArgumentException("Los topes de interés deben ser positivos");
        final long day = epochDay.getAsLong();
        long accounts = 0, total = 0;
        boolean capReached = false;
        while (!capReached) {
            try (Connection c = storage.open()) {
                c.setAutoCommit(false);
                try {
                    long remaining = maxTotalPer24h - scalar(c, "SELECT COALESCE(SUM(amount_ac), 0) FROM economy_transactions WHERE transaction_type = 'BANK_INTEREST' AND created_at >= datetime('now', '-1 day')");
                    if (remaining <= 0) { c.rollback(); break; }
                    List<UUID> ids = new ArrayList<>(); List<Long> balances = new ArrayList<>();
                    try (PreparedStatement p = c.prepareStatement("SELECT b.uuid, b.balance_ac FROM bank_accounts b JOIN economy_accounts a ON a.uuid = b.uuid "
                            + "WHERE b.last_interest_day < ? AND a.frozen = 0 ORDER BY b.uuid LIMIT " + BATCH)) {
                        p.setLong(1, day);
                        try (ResultSet r = p.executeQuery()) { while (r.next()) { ids.add(UUID.fromString(r.getString(1))); balances.add(r.getLong(2)); } }
                    }
                    if (ids.isEmpty()) { c.rollback(); break; }
                    long batchTotal = 0; long batchAccounts = 0;
                    for (int i = 0; i < ids.size(); i++) {
                        long balance = balances.get(i);
                        long interest = balance / 10_000 * bpsPerDay + (balance % 10_000) * bpsPerDay / 10_000;
                        interest = Math.min(interest, Math.min(maxPerAccount, maxBalance - balance));
                        if (interest > remaining - batchTotal) { interest = remaining - batchTotal; capReached = true; }
                        if (interest > 0) {
                            update(c, "UPDATE bank_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ?", interest, ids.get(i).toString());
                            AccountGuard.ledger(c, "BANK_INTEREST", null, ids.get(i), interest, "interest day " + day);
                            batchTotal += interest; batchAccounts++;
                        }
                        if (capReached && interest <= 0) break;       // sin cupo: esta cuenta y las siguientes siguen pendientes
                        update(c, "UPDATE bank_accounts SET last_interest_day = ? WHERE uuid = ?", day, ids.get(i).toString());
                        if (capReached) break;
                    }
                    if (batchTotal > 0) {
                        try (PreparedStatement a = c.prepareStatement("INSERT INTO economy_audit(actor, action, target, amount_ac, reason) VALUES('system:bank', 'BANK_INTEREST', NULL, ?, ?)")) {
                            a.setLong(1, batchTotal); a.setString(2, "día " + day + ": " + batchAccounts + " cuenta(s)"); a.executeUpdate();
                        }
                    }
                    c.commit();
                    total += batchTotal; accounts += batchAccounts;
                } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
            }
        }
        return new Interest(accounts, total);
    }

    private static void requirePositive(long amount) { if (amount <= 0) throw new IllegalArgumentException("La cantidad debe ser mayor que cero"); }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]);
            return p.executeUpdate();
        }
    }
    private static long scalar(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]);
            try (ResultSet r = p.executeQuery()) { return r.next() ? r.getLong(1) : 0L; }
        }
    }
    private static SQLException rethrow(Exception e) throws SQLException {
        if (e instanceof SQLException s) throw s;
        if (e instanceof RuntimeException r) throw r;
        throw new SQLException(e);
    }
}

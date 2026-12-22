package com.aetherium.economy.loan;

import com.aetherium.economy.service.AccountGuard;
import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Préstamos entre jugadores (no crean dinero). El prestamista ofrece y el capital queda retenido dentro de la oferta.
 * Al aceptar el prestatario, recibe el capital y debe devolver capital + interés fijo antes del vencimiento. Los pagos
 * van directo al prestamista. Vencida la deuda, el prestamista puede cobrar del saldo del prestatario (solo lo
 * adeudado, solo lo disponible) y la deuda impaga queda como DEFAULTED/saldo pendiente. Toda transición es atómica.
 */
public final class LoanService {
    public enum EventType { OFFER_EXPIRED_REFUNDED }
    public record Loan(long id, UUID lender, UUID borrower, long principalAc, long totalDueAc, long repaidAc, String status, long offerExpiresAt, long dueAt) {
        public long remainingAc() { return totalDueAc - repaidAc; }
    }
    public record Event(EventType type, long id, UUID lender, UUID borrower, long amountAc) {}

    private final SqliteStorage storage;
    private final long maxBalance, offerMillis;
    private final int maxInterestBps, maxDays, maxActiveAsBorrower;
    private final LongSupplier nowMillis;

    public LoanService(SqliteStorage storage, long maxBalance, int maxInterestBps, int maxDays, int maxActiveAsBorrower,
                       long offerMillis, LongSupplier nowMillis) {
        if (maxInterestBps < 0 || maxInterestBps > 100_000 || maxDays < 1 || maxActiveAsBorrower < 1 || offerMillis <= 0)
            throw new IllegalArgumentException("Parámetros inválidos");
        this.storage = storage; this.maxBalance = maxBalance; this.maxInterestBps = maxInterestBps; this.maxDays = maxDays;
        this.maxActiveAsBorrower = maxActiveAsBorrower; this.offerMillis = offerMillis; this.nowMillis = nowMillis;
    }

    public static long interestFor(long principal, int bps) { return principal / 10_000 * bps + (principal % 10_000) * bps / 10_000; }

    public long offer(UUID lender, UUID borrower, long principal, int interestBps, int days) throws SQLException {
        if (lender.equals(borrower)) throw new IllegalArgumentException("No puedes prestarte a ti mismo");
        if (principal <= 0 || principal > maxBalance) throw new IllegalArgumentException("Monto inválido");
        if (interestBps < 0 || interestBps > maxInterestBps) throw new IllegalArgumentException("Interés fuera de rango (máximo " + maxInterestBps / 100 + " %)");
        if (days < 1 || days > maxDays) throw new IllegalArgumentException("Plazo fuera de rango (1-" + maxDays + " días)");
        long total = Math.addExact(principal, interestFor(principal, interestBps));
        if (total > maxBalance) throw new IllegalArgumentException("La deuda total superaría el máximo permitido");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, lender);
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?", principal, lender.toString(), principal) != 1)
                    throw new IllegalStateException("Saldo insuficiente para retener el capital");
                long now = nowMillis.getAsLong(), id;
                try (PreparedStatement p = c.prepareStatement("INSERT INTO loans(lender_uuid, borrower_uuid, principal_ac, total_due_ac, repaid_ac, term_days, status, created_at, offer_expires_at) VALUES(?, ?, ?, ?, 0, ?, 'OFFERED', ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                    p.setString(1, lender.toString()); p.setString(2, borrower.toString()); p.setLong(3, principal); p.setLong(4, total);
                    p.setInt(5, days); p.setLong(6, now); p.setLong(7, now + offerMillis);
                    p.executeUpdate();
                    try (ResultSet k = p.getGeneratedKeys()) { k.next(); id = k.getLong(1); }
                }
                AccountGuard.ledger(c, "LOAN_HOLD", lender, null, principal, "loan " + id + " principal held");
                c.commit();
                return id;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** El prestatario acepta: recibe el capital y empieza a correr el plazo. */
    public void accept(UUID borrower, long id) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, borrower);
                if (scalar(c, "SELECT COUNT(*) FROM loans WHERE borrower_uuid = ? AND status = 'ACTIVE'", borrower.toString()) >= maxActiveAsBorrower)
                    throw new IllegalStateException("Ya tienes el máximo de préstamos activos (" + maxActiveAsBorrower + ")");
                long now = nowMillis.getAsLong();
                long principal = scalar(c, "SELECT principal_ac FROM loans WHERE id = ? AND borrower_uuid = ? AND status = 'OFFERED' AND offer_expires_at > ?", id, borrower.toString(), now);
                long days = scalar(c, "SELECT term_days FROM loans WHERE id = ?", id);
                if (principal == 0) throw new IllegalStateException("Esa oferta no está disponible");
                if (update(c, "UPDATE loans SET status = 'ACTIVE', accepted_at = ?, due_at = ? WHERE id = ? AND status = 'OFFERED'", now, now + days * 86_400_000L, id) != 1)
                    throw new IllegalStateException("Esa oferta ya no está disponible");
                credit(c, borrower, principal);
                AccountGuard.ledger(c, "LOAN_PRINCIPAL", null, borrower, principal, "loan " + id + " principal released");
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** El prestamista retira su oferta o el prestatario la rechaza; el capital vuelve al prestamista. */
    public void closeOffer(UUID actor, long id) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                UUID lender = lenderOf(c, id);
                if (update(c, "UPDATE loans SET status = 'CANCELLED', closed_at = ? WHERE id = ? AND status = 'OFFERED' AND (lender_uuid = ? OR borrower_uuid = ?)",
                        nowMillis.getAsLong(), id, actor.toString(), actor.toString()) != 1) throw new IllegalStateException("No puedes cerrar esa oferta");
                refundPrincipal(c, id, lender);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** El prestatario paga (hasta lo adeudado) directamente al prestamista. Devuelve lo que falta. */
    public long repay(UUID borrower, long id, long amount) throws SQLException {
        if (amount <= 0) throw new IllegalArgumentException("Monto inválido");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, borrower);
                UUID lender = lenderOf(c, id);
                AccountGuard.requireActive(c, lender);
                long remaining = scalar(c, "SELECT total_due_ac - repaid_ac FROM loans WHERE id = ? AND borrower_uuid = ? AND status IN ('ACTIVE','DEFAULTED')", id, borrower.toString());
                if (remaining <= 0) throw new IllegalStateException("No tienes deuda en ese préstamo");
                long pay = Math.min(amount, remaining);
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?", pay, borrower.toString(), pay) != 1)
                    throw new IllegalStateException("Saldo insuficiente");
                settle(c, id, lender, borrower, pay);
                c.commit();
                return remaining - pay;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Vencido el plazo, el prestamista cobra lo que haya disponible en el saldo del prestatario (sin pasarse de lo adeudado). */
    public long collect(UUID lender, long id) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, lender);
                long now = nowMillis.getAsLong();
                if (scalar(c, "SELECT COUNT(*) FROM loans WHERE id = ? AND lender_uuid = ? AND status IN ('ACTIVE','DEFAULTED') AND due_at <= ?", id, lender.toString(), now) != 1)
                    throw new IllegalStateException("Ese préstamo no está vencido o no es tuyo");
                UUID borrower = UUID.fromString(text(c, "SELECT borrower_uuid FROM loans WHERE id = ?", id));
                AccountGuard.requireActive(c, borrower);
                long remaining = scalar(c, "SELECT total_due_ac - repaid_ac FROM loans WHERE id = ?", id);
                long available = scalar(c, "SELECT balance_ac FROM economy_accounts WHERE uuid = ?", borrower.toString());
                long take = Math.min(remaining, available);
                if (take <= 0) {
                    update(c, "UPDATE loans SET status = 'DEFAULTED' WHERE id = ? AND status = 'ACTIVE'", id);
                    c.commit();
                    throw new IllegalStateException("El deudor no tiene saldo disponible; la deuda sigue pendiente");
                }
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?", take, borrower.toString(), take) != 1)
                    throw new IllegalStateException("El saldo del deudor cambió; intenta de nuevo");
                settle(c, id, lender, borrower, take);
                update(c, "UPDATE loans SET status = 'DEFAULTED' WHERE id = ? AND status = 'ACTIVE'", id);
                c.commit();
                return take;
            } catch (IllegalStateException e) {
                if (!c.getAutoCommit()) { try { c.rollback(); } catch (SQLException ignored) { } }
                throw e;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Vence ofertas sin respuesta y devuelve el capital. Seguro de repetir. */
    public List<Event> settleDue() throws SQLException {
        long now = nowMillis.getAsLong();
        List<Long> due = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement("SELECT id FROM loans WHERE status = 'OFFERED' AND offer_expires_at <= ? ORDER BY id LIMIT 200")) {
            p.setLong(1, now);
            try (ResultSet r = p.executeQuery()) { while (r.next()) due.add(r.getLong(1)); }
        }
        List<Event> events = new ArrayList<>();
        for (long id : due) {
            try (Connection c = storage.open()) {
                c.setAutoCommit(false);
                try {
                    UUID lender = lenderOf(c, id);
                    UUID borrower = UUID.fromString(text(c, "SELECT borrower_uuid FROM loans WHERE id = ?", id));
                    long principal = scalar(c, "SELECT principal_ac FROM loans WHERE id = ?", id);
                    if (update(c, "UPDATE loans SET status = 'CANCELLED', closed_at = ? WHERE id = ? AND status = 'OFFERED'", now, id) != 1) { c.rollback(); continue; }
                    refundPrincipal(c, id, lender);
                    c.commit();
                    events.add(new Event(EventType.OFFER_EXPIRED_REFUNDED, id, lender, borrower, principal));
                } catch (Exception e) { c.rollback(); /* cuenta bloqueada o saldo máximo: se reintenta luego */ } finally { c.setAutoCommit(true); }
            }
        }
        return events;
    }

    public List<Loan> mine(UUID player) throws SQLException {
        List<Loan> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, lender_uuid, borrower_uuid, principal_ac, total_due_ac, repaid_ac, status, offer_expires_at, COALESCE(due_at, 0) FROM loans WHERE status IN ('OFFERED','ACTIVE','DEFAULTED') AND (lender_uuid = ?1 OR borrower_uuid = ?1) ORDER BY id DESC LIMIT 50")) {
            p.setString(1, player.toString());
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) out.add(new Loan(r.getLong(1), UUID.fromString(r.getString(2)), UUID.fromString(r.getString(3)), r.getLong(4), r.getLong(5), r.getLong(6), r.getString(7), r.getLong(8), r.getLong(9)));
            }
        }
        return out;
    }

    // ---- internos ----
    private void settle(Connection c, long id, UUID lender, UUID borrower, long pay) throws SQLException {
        credit(c, lender, pay);
        if (update(c, "UPDATE loans SET repaid_ac = repaid_ac + ?, status = CASE WHEN repaid_ac + ? >= total_due_ac THEN 'REPAID' ELSE status END, closed_at = CASE WHEN repaid_ac + ? >= total_due_ac THEN ? ELSE closed_at END WHERE id = ? AND repaid_ac + ? <= total_due_ac",
                pay, pay, pay, nowMillis.getAsLong(), id, pay) != 1) throw new IllegalStateException("El pago supera lo adeudado");
        AccountGuard.ledger(c, "LOAN_REPAY", borrower, lender, pay, "loan " + id + " repayment");
    }

    private void refundPrincipal(Connection c, long id, UUID lender) throws SQLException {
        long principal = scalar(c, "SELECT principal_ac FROM loans WHERE id = ?", id);
        AccountGuard.requireActive(c, lender);
        credit(c, lender, principal);
        AccountGuard.ledger(c, "LOAN_REFUND", null, lender, principal, "loan " + id + " offer refund");
    }

    private void credit(Connection c, UUID player, long amount) throws SQLException {
        update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", player.toString());
        if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?", amount, player.toString(), maxBalance - amount) != 1)
            throw new IllegalStateException("El saldo del destinatario superaría el máximo permitido");
    }

    private static UUID lenderOf(Connection c, long id) throws SQLException {
        String s = text(c, "SELECT lender_uuid FROM loans WHERE id = ?", id);
        if (s == null) throw new IllegalStateException("El préstamo no existe");
        return UUID.fromString(s);
    }
    private static String text(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]);
            try (ResultSet r = p.executeQuery()) { return r.next() ? r.getString(1) : null; }
        }
    }
    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) { for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]); return p.executeUpdate(); }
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

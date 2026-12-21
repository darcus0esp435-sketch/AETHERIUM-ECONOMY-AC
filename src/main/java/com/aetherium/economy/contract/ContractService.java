package com.aetherium.economy.contract;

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
 * Contratos entre jugadores con la recompensa en custodia. Al crearlo, el empleador paga y el dinero queda retenido
 * dentro del contrato (cuenta para la integridad). Flujo: OPEN → ACCEPTED → SUBMITTED → COMPLETED (el trabajador
 * cobra menos impuesto, que se destruye). Protecciones: el empleador solo puede rechazar una entrega 2 veces; si no
 * responde en la ventana de revisión se aprueba solo (protege al trabajador); si el trabajador no entrega a tiempo
 * o nadie acepta, la recompensa vuelve al empleador. Toda transición es un cambio atómico de estado.
 */
public final class ContractService {
    public enum EventType { EXPIRED_REFUNDED, AUTO_APPROVED }
    public record Contract(long id, UUID employer, UUID worker, String description, long rewardAc, String status, long expiresAt, long deadlineAt) {}
    public record Event(EventType type, long id, UUID employer, UUID worker, long amountAc) {}

    public static final int MAX_DESCRIPTION = 120;
    public static final int MAX_REJECTIONS = 2;

    private final SqliteStorage storage;
    private final long maxBalance;
    private final int taxBps, maxActivePerEmployer;
    private final long deliveryMillis, reviewMillis;
    private final LongSupplier nowMillis;

    public ContractService(SqliteStorage storage, long maxBalance, int taxBps, int maxActivePerEmployer,
                           long deliveryMillis, long reviewMillis, LongSupplier nowMillis) {
        if (taxBps < 0 || taxBps > 5000) throw new IllegalArgumentException("Impuesto fuera de rango");
        if (maxActivePerEmployer < 1 || deliveryMillis <= 0 || reviewMillis <= 0) throw new IllegalArgumentException("Parámetros inválidos");
        this.storage = storage; this.maxBalance = maxBalance; this.taxBps = taxBps; this.maxActivePerEmployer = maxActivePerEmployer;
        this.deliveryMillis = deliveryMillis; this.reviewMillis = reviewMillis; this.nowMillis = nowMillis;
    }

    public int taxBps() { return taxBps; }
    public long taxFor(long reward) { return reward / 10_000 * taxBps + (reward % 10_000) * taxBps / 10_000; }

    public long create(UUID employer, String description, long rewardAc, long openMillis) throws SQLException {
        if (description == null || description.isBlank()) throw new IllegalArgumentException("La descripción es obligatoria");
        if (description.length() > MAX_DESCRIPTION) throw new IllegalArgumentException("La descripción admite hasta " + MAX_DESCRIPTION + " caracteres");
        if (rewardAc <= 0 || rewardAc > maxBalance) throw new IllegalArgumentException("Recompensa inválida");
        if (openMillis <= 0) throw new IllegalArgumentException("Duración inválida");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, employer);
                if (scalar(c, "SELECT COUNT(*) FROM contracts WHERE employer_uuid = ? AND status IN ('OPEN','ACCEPTED','SUBMITTED')", employer.toString()) >= maxActivePerEmployer)
                    throw new IllegalStateException("Ya tienes el máximo de contratos activos (" + maxActivePerEmployer + ")");
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?",
                        rewardAc, employer.toString(), rewardAc) != 1) throw new IllegalStateException("Saldo insuficiente para retener la recompensa");
                long now = nowMillis.getAsLong(), id;
                try (PreparedStatement p = c.prepareStatement("INSERT INTO contracts(employer_uuid, description, reward_ac, status, created_at, expires_at) VALUES(?, ?, ?, 'OPEN', ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                    p.setString(1, employer.toString()); p.setString(2, description.strip()); p.setLong(3, rewardAc); p.setLong(4, now); p.setLong(5, Math.addExact(now, openMillis));
                    p.executeUpdate();
                    try (ResultSet k = p.getGeneratedKeys()) { k.next(); id = k.getLong(1); }
                }
                AccountGuard.ledger(c, "CONTRACT_HOLD", employer, null, rewardAc, "contract " + id + " reward held");
                c.commit();
                return id;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public void accept(UUID worker, long id) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, worker);
                UUID employer = employerOf(c, id);
                if (employer.equals(worker)) throw new IllegalStateException("No puedes aceptar tu propio contrato");
                long now = nowMillis.getAsLong();
                if (update(c, "UPDATE contracts SET status = 'ACCEPTED', worker_uuid = ?, deadline_at = ? WHERE id = ? AND status = 'OPEN' AND expires_at > ?",
                        worker.toString(), now + deliveryMillis, id, now) != 1) throw new IllegalStateException("El contrato ya no está disponible");
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public void abandon(UUID worker, long id) throws SQLException {
        try (Connection c = storage.open()) {
            if (update(c, "UPDATE contracts SET status = 'OPEN', worker_uuid = NULL, deadline_at = NULL WHERE id = ? AND worker_uuid = ? AND status = 'ACCEPTED' AND expires_at > ?",
                    id, worker.toString(), nowMillis.getAsLong()) != 1) throw new IllegalStateException("No tienes ese contrato aceptado (o ya venció su plazo de oferta)");
        }
    }

    public void submit(UUID worker, long id) throws SQLException {
        try (Connection c = storage.open()) {
            long now = nowMillis.getAsLong();
            if (update(c, "UPDATE contracts SET status = 'SUBMITTED', submitted_at = ? WHERE id = ? AND worker_uuid = ? AND status = 'ACCEPTED' AND deadline_at > ?",
                    now, id, worker.toString(), now) != 1) throw new IllegalStateException("No puedes entregar ese contrato (no es tuyo, no está aceptado o venció el plazo)");
        }
    }

    /** El empleador aprueba la entrega: el trabajador cobra la recompensa menos el impuesto. */
    public long approve(UUID employer, long id) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, employer);
                long net = payWorker(c, id, employer);
                c.commit();
                return net;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Devuelve la entrega al trabajador para que la corrija (como máximo {@value #MAX_REJECTIONS} veces). */
    public void reject(UUID employer, long id) throws SQLException {
        try (Connection c = storage.open()) {
            if (update(c, "UPDATE contracts SET status = 'ACCEPTED', submitted_at = NULL, rejections = rejections + 1, deadline_at = ? WHERE id = ? AND employer_uuid = ? AND status = 'SUBMITTED' AND rejections < ?",
                    nowMillis.getAsLong() + deliveryMillis, id, employer.toString(), MAX_REJECTIONS) != 1)
                throw new IllegalStateException("No puedes rechazar esa entrega (no existe, no es tuya o ya la rechazaste " + MAX_REJECTIONS + " veces)");
        }
    }

    /** Cancela un contrato propio que nadie ha aceptado; la recompensa vuelve al empleador. */
    public void cancel(UUID employer, long id) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, employer);
                if (update(c, "UPDATE contracts SET status = 'CANCELLED', closed_at = ? WHERE id = ? AND employer_uuid = ? AND status = 'OPEN'",
                        nowMillis.getAsLong(), id, employer.toString()) != 1) throw new IllegalStateException("Solo puedes cancelar tus contratos abiertos que nadie ha aceptado");
                refund(c, id);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Procesa vencimientos. Seguro de repetir; lo que no se puede liquidar ahora (cuenta bloqueada, saldo máximo) queda para después. */
    public List<Event> settleDue() throws SQLException {
        long now = nowMillis.getAsLong();
        List<Long> due = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement("SELECT id FROM contracts WHERE (status = 'OPEN' AND expires_at <= ?1) OR (status = 'ACCEPTED' AND deadline_at <= ?1) OR (status = 'SUBMITTED' AND submitted_at <= ?2) ORDER BY id LIMIT 200")) {
            p.setLong(1, now); p.setLong(2, now - reviewMillis);
            try (ResultSet r = p.executeQuery()) { while (r.next()) due.add(r.getLong(1)); }
        }
        List<Event> events = new ArrayList<>();
        for (long id : due) {
            try (Connection c = storage.open()) {
                c.setAutoCommit(false);
                try {
                    String status; UUID employer, worker; long reward;
                    try (PreparedStatement p = c.prepareStatement("SELECT status, employer_uuid, worker_uuid, reward_ac FROM contracts WHERE id = ?")) {
                        p.setLong(1, id);
                        try (ResultSet r = p.executeQuery()) {
                            if (!r.next()) { c.rollback(); continue; }
                            status = r.getString(1); employer = UUID.fromString(r.getString(2));
                            worker = r.getString(3) == null ? null : UUID.fromString(r.getString(3)); reward = r.getLong(4);
                        }
                    }
                    if (status.equals("SUBMITTED")) {
                        long net = payWorker(c, id, null);
                        c.commit(); events.add(new Event(EventType.AUTO_APPROVED, id, employer, worker, net));
                    } else if (status.equals("OPEN") || status.equals("ACCEPTED")) {
                        if (update(c, "UPDATE contracts SET status = 'EXPIRED', closed_at = ? WHERE id = ? AND status = ?", now, id, status) != 1) { c.rollback(); continue; }
                        refund(c, id);
                        c.commit(); events.add(new Event(EventType.EXPIRED_REFUNDED, id, employer, worker, reward));
                    } else c.rollback();
                } catch (IllegalStateException deferred) {
                    c.rollback();       // cuenta bloqueada o saldo máximo: se reintenta en la siguiente ejecución
                } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
            }
        }
        return events;
    }

    /** Paga al trabajador (employer == null: aprobación automática, sin comprobar quién es el empleador). Devuelve el neto. */
    private long payWorker(Connection c, long id, UUID employer) throws SQLException {
        UUID worker, owner; long reward;
        try (PreparedStatement p = c.prepareStatement("SELECT employer_uuid, worker_uuid, reward_ac FROM contracts WHERE id = ? AND status = 'SUBMITTED'")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) throw new IllegalStateException("Ese contrato no tiene una entrega pendiente de aprobar");
                owner = UUID.fromString(r.getString(1)); worker = UUID.fromString(r.getString(2)); reward = r.getLong(3);
            }
        }
        if (employer != null && !employer.equals(owner)) throw new IllegalStateException("Ese contrato no es tuyo");
        AccountGuard.requireActive(c, worker);
        if (update(c, "UPDATE contracts SET status = 'COMPLETED', closed_at = ? WHERE id = ? AND status = 'SUBMITTED'", nowMillis.getAsLong(), id) != 1)
            throw new IllegalStateException("El contrato ya fue procesado");
        long tax = taxFor(reward), net = reward - tax;
        update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", worker.toString());
        if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                net, worker.toString(), maxBalance - net) != 1) throw new IllegalStateException("El trabajador superaría el saldo máximo");
        AccountGuard.ledger(c, "CONTRACT_PAY", owner, worker, net, "contract " + id);
        if (tax > 0) AccountGuard.ledger(c, "MARKET_TAX", owner, null, tax, "contract tax " + id);
        return net;
    }

    /** Devuelve la recompensa retenida al empleador (el estado ya se cambió a CANCELLED/EXPIRED en esta transacción). */
    private void refund(Connection c, long id) throws SQLException {
        UUID employer; long reward;
        try (PreparedStatement p = c.prepareStatement("SELECT employer_uuid, reward_ac FROM contracts WHERE id = ?")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) { r.next(); employer = UUID.fromString(r.getString(1)); reward = r.getLong(2); }
        }
        AccountGuard.requireActive(c, employer);
        update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", employer.toString());
        if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                reward, employer.toString(), maxBalance - reward) != 1) throw new IllegalStateException("El reembolso superaría el saldo máximo del empleador");
        AccountGuard.ledger(c, "CONTRACT_REFUND", null, employer, reward, "contract " + id + " refund");
    }

    private static UUID employerOf(Connection c, long id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT employer_uuid FROM contracts WHERE id = ?")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) throw new IllegalStateException("El contrato no existe");
                return UUID.fromString(r.getString(1));
            }
        }
    }

    public List<Contract> browse(int limit, int offset) throws SQLException {
        return query("status = 'OPEN' AND expires_at > ?1", Math.max(1, Math.min(limit, 50)), Math.max(0, offset), null);
    }

    public List<Contract> mine(UUID player) throws SQLException {
        return query("status IN ('OPEN','ACCEPTED','SUBMITTED') AND ?1 > 0 AND (employer_uuid = ?2 OR worker_uuid = ?2)", 50, 0, player);
    }

    private List<Contract> query(String where, int limit, int offset, UUID player) throws SQLException {
        List<Contract> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, employer_uuid, worker_uuid, description, reward_ac, status, expires_at, COALESCE(deadline_at, 0) FROM contracts WHERE " + where + " ORDER BY id DESC LIMIT " + limit + " OFFSET " + offset)) {
            p.setLong(1, nowMillis.getAsLong());
            if (player != null) p.setString(2, player.toString());
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) out.add(new Contract(r.getLong(1), UUID.fromString(r.getString(2)), r.getString(3) == null ? null : UUID.fromString(r.getString(3)),
                        r.getString(4), r.getLong(5), r.getString(6), r.getLong(7), r.getLong(8)));
            }
        }
        return out;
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

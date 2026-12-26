package com.aetherium.economy.admin;

import com.aetherium.economy.service.AccountGuard;
import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Operaciones administrativas sobre el dinero. Ningún otro módulo crea ni destruye dinero: toda emisión pasa
 * por aquí, exige permiso y motivo, respeta límites por operación y diarios, y deja una fila en el libro de
 * transacciones y otra en el registro de auditoría (responsable, fecha, cantidad y motivo), en la misma
 * transacción que el cambio de saldo. Invocar desde un hilo asíncrono.
 */
public final class AdminEconomyService {
    /** Quién solicita la operación. {@code permissions} decide si tiene un permiso concreto. */
    public record Actor(String id, Predicate<String> permissions) {
        public Actor {
            if (id == null || id.isBlank() || id.length() > 64) throw new IllegalArgumentException("Actor inválido");
            if (permissions == null) throw new IllegalArgumentException("Permisos requeridos");
        }
        public boolean has(String permission) { return permissions.test(permission); }
    }
    public record AuditEntry(long id, String createdAt, String actor, String action, String target, long amountAc, String reason) {}

    private final SqliteStorage storage;
    private final long maxBalance;
    private final long maxMintPerOperation;
    private final long maxMintPerDay;

    public AdminEconomyService(SqliteStorage storage, long maxBalance, long maxMintPerOperation, long maxMintPerDay) {
        if (maxMintPerOperation < 1 || maxMintPerDay < maxMintPerOperation) throw new IllegalArgumentException("Límites de emisión inválidos");
        this.storage = storage;
        this.maxBalance = maxBalance;
        this.maxMintPerOperation = maxMintPerOperation;
        this.maxMintPerDay = maxMintPerDay;
    }

    /** Emite dinero nuevo a una cuenta existente. */
    public void mint(Actor actor, UUID target, long amountAc, String reason) throws SQLException {
        requirePermission(actor, EconomyPermissions.MINT);
        String cleanReason = requireReason(reason);
        if (amountAc < 1 || amountAc > maxMintPerOperation) throw new IllegalArgumentException("La emisión por operación está limitada a " + maxMintPerOperation + " AC");
        inTransaction(connection -> {
            requireAccount(connection, target);
            long usedToday = scalar(connection, "SELECT COALESCE(SUM(amount_ac), 0) FROM economy_transactions WHERE transaction_type = 'MINT' AND created_at >= datetime('now', '-1 day')");
            if (usedToday > maxMintPerDay - amountAc) {
                throw new IllegalStateException("Límite diario de emisión superado (" + usedToday + " de " + maxMintPerDay + " AC ya emitidos en 24 h)");
            }
            try (PreparedStatement credit = connection.prepareStatement("UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?")) {
                credit.setLong(1, amountAc); credit.setString(2, target.toString()); credit.setLong(3, maxBalance - amountAc);
                if (credit.executeUpdate() != 1) throw new IllegalStateException("La cuenta alcanzaría el saldo máximo permitido");
            }
            AccountGuard.ledger(connection, "MINT", null, target, amountAc, cleanReason);
            audit(connection, actor.id(), "MINT", target.toString(), amountAc, cleanReason);
        });
    }

    /** Destruye dinero de una cuenta (nunca deja saldo negativo). */
    public void burn(Actor actor, UUID target, long amountAc, String reason) throws SQLException {
        requirePermission(actor, EconomyPermissions.BURN);
        String cleanReason = requireReason(reason);
        if (amountAc < 1) throw new IllegalArgumentException("La cantidad debe ser mayor que cero");
        inTransaction(connection -> {
            requireAccount(connection, target);
            try (PreparedStatement debit = connection.prepareStatement("UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?")) {
                debit.setLong(1, amountAc); debit.setString(2, target.toString()); debit.setLong(3, amountAc);
                if (debit.executeUpdate() != 1) throw new IllegalStateException("La cuenta tiene menos saldo que " + amountAc + " AC");
            }
            AccountGuard.ledger(connection, "BURN", target, null, amountAc, cleanReason);
            audit(connection, actor.id(), "BURN", target.toString(), amountAc, cleanReason);
        });
    }

    /** Bloquea o desbloquea una cuenta: bloqueada no puede enviar, recibir, pagar, retirar ni depositar. */
    public void setFrozen(Actor actor, UUID target, boolean frozen, String reason) throws SQLException {
        requirePermission(actor, EconomyPermissions.FREEZE);
        String cleanReason = requireReason(reason);
        inTransaction(connection -> {
            requireAccount(connection, target);
            try (PreparedStatement update = connection.prepareStatement("UPDATE economy_accounts SET frozen = ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ?")) {
                update.setInt(1, frozen ? 1 : 0); update.setString(2, target.toString()); update.executeUpdate();
            }
            audit(connection, actor.id(), frozen ? "FREEZE" : "UNFREEZE", target.toString(), 0L, cleanReason);
        });
    }

    public List<AuditEntry> auditLog(Actor actor, int requestedLimit) throws SQLException {
        requirePermission(actor, EconomyPermissions.AUDIT);
        int limit = Math.max(1, Math.min(100, requestedLimit));
        List<AuditEntry> out = new ArrayList<>();
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement(
                "SELECT id, created_at, actor, action, target, amount_ac, reason FROM economy_audit ORDER BY id DESC LIMIT ?")) {
            statement.setInt(1, limit);
            try (ResultSet r = statement.executeQuery()) {
                while (r.next()) out.add(new AuditEntry(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getLong(6), r.getString(7)));
            }
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ interno

    private interface Work { void run(Connection connection) throws SQLException; }

    private void inTransaction(Work work) throws SQLException {
        try (Connection connection = storage.open()) {
            connection.setAutoCommit(false);
            try { work.run(connection); connection.commit(); }
            catch (Exception exception) {
                connection.rollback();
                if (exception instanceof SQLException sql) throw sql;
                if (exception instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("Operación administrativa fallida", exception);
            } finally { connection.setAutoCommit(true); }
        }
    }

    private static void requirePermission(Actor actor, String permission) {
        if (actor == null || !actor.has(permission)) throw new SecurityException("Falta el permiso " + permission);
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.strip().length() < 3) throw new IllegalArgumentException("Debes indicar un motivo de al menos 3 caracteres");
        String clean = reason.strip();
        return clean.length() > 200 ? clean.substring(0, 200) : clean;
    }

    private static void requireAccount(Connection connection, UUID account) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM economy_accounts WHERE uuid = ?")) {
            statement.setString(1, account.toString());
            try (ResultSet r = statement.executeQuery()) { if (!r.next()) throw new IllegalArgumentException("La cuenta no existe (el jugador debe haber usado la economía)"); }
        }
    }

    private static long scalar(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql); ResultSet r = statement.executeQuery()) { return r.next() ? r.getLong(1) : 0L; }
    }

    private static void audit(Connection connection, String actor, String action, String target, long amount, String reason) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO economy_audit(actor, action, target, amount_ac, reason) VALUES(?, ?, ?, ?, ?)")) {
            statement.setString(1, actor); statement.setString(2, action); statement.setString(3, target);
            statement.setLong(4, amount); statement.setString(5, reason); statement.executeUpdate();
        }
    }
}

package com.aetherium.economy.service;

import com.aetherium.economy.storage.SqliteStorage;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

/** Transaction-safe AC account operations. Invoke from an asynchronous executor. */
public final class EconomyService {
    public record TransactionRecord(long id, String type, UUID source, UUID target, long amount, String reason, String createdAt) {}
    private final SqliteStorage storage;
    private final long maxBalance;

    public EconomyService(SqliteStorage storage, long maxBalance) {
        this.storage = storage;
        this.maxBalance = maxBalance;
    }

    /** True when the player already has an economy account. */
    public boolean hasAccount(UUID playerId) throws SQLException {
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM economy_accounts WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) { return result.next(); }
        }
    }

    /** Frozen accounts cannot be changed through external economy bridges such as Vault. */
    public boolean isAccountFrozen(UUID playerId) throws SQLException {
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement("SELECT frozen FROM economy_accounts WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) { return result.next() && result.getInt(1) != 0; }
        }
    }

    public long getBalance(UUID playerId) throws SQLException {
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement("SELECT balance_ac FROM economy_accounts WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) { return result.next() ? result.getLong(1) : 0L; }
        }
    }

    /** Crea la cuenta si no existe. El saldo inicial, si lo hay, queda registrado en el libro como STARTING_BALANCE. */
    public void ensureAccount(UUID playerId, long startingBalance) throws SQLException {
        if (startingBalance < 0 || startingBalance > maxBalance) throw new IllegalArgumentException("Saldo inicial inválido");
        try (Connection connection = storage.open()) {
            connection.setAutoCommit(false);
            try {
                boolean created;
                try (PreparedStatement statement = connection.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, ?)")) {
                    statement.setString(1, playerId.toString());
                    statement.setLong(2, startingBalance);
                    created = statement.executeUpdate() == 1;
                }
                if (created && startingBalance > 0) AccountGuard.ledger(connection, "STARTING_BALANCE", null, playerId, startingBalance, "starting-balance");
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                if (exception instanceof SQLException sqlException) throw sqlException;
                if (exception instanceof RuntimeException runtimeException) throw runtimeException;
                throw new SQLException("Falló la creación de la cuenta", exception);
            } finally { connection.setAutoCommit(true); }
        }
    }

    public void transfer(UUID source, UUID target, long amount, String reason) throws SQLException {
        if (source.equals(target)) throw new IllegalArgumentException("No puedes transferirte dinero a ti mismo");
        if (amount <= 0) throw new IllegalArgumentException("La cantidad debe ser mayor que cero");
        if (reason == null || reason.isBlank()) reason = "player-transfer";
        try (Connection connection = storage.open()) {
            connection.setAutoCommit(false);
            try {
                ensureAccountInTransaction(connection, source);
                ensureAccountInTransaction(connection, target);
                AccountGuard.requireActive(connection, source);
                AccountGuard.requireActive(connection, target);
                try (PreparedStatement debit = connection.prepareStatement("UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?")) {
                    debit.setLong(1, amount); debit.setString(2, source.toString()); debit.setLong(3, amount);
                    if (debit.executeUpdate() != 1) throw new IllegalStateException("Saldo insuficiente");
                }
                try (PreparedStatement credit = connection.prepareStatement("UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?")) {
                    credit.setLong(1, amount); credit.setString(2, target.toString()); credit.setLong(3, maxBalance - amount);
                    if (credit.executeUpdate() != 1) throw new IllegalStateException("El destinatario alcanzaría el saldo máximo");
                }
                try (PreparedStatement audit = connection.prepareStatement("INSERT INTO economy_transactions(transaction_type, source_uuid, target_uuid, amount_ac, reason) VALUES('TRANSFER', ?, ?, ?, ?)")) {
                    audit.setString(1, source.toString()); audit.setString(2, target.toString()); audit.setLong(3, amount); audit.setString(4, reason); audit.executeUpdate();
                }
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                if (exception instanceof SQLException sqlException) throw sqlException;
                if (exception instanceof RuntimeException runtimeException) throw runtimeException;
                throw new SQLException("Falló la transferencia", exception);
            } finally { connection.setAutoCommit(true); }
        }
    }

    public List<TransactionRecord> getRecentTransactions(UUID playerId, int requestedLimit) throws SQLException {
        int limit = Math.max(1, Math.min(50, requestedLimit));
        List<TransactionRecord> records = new ArrayList<>();
        String sql = "SELECT id, transaction_type, source_uuid, target_uuid, amount_ac, reason, created_at " +
                "FROM economy_transactions WHERE source_uuid = ? OR target_uuid = ? ORDER BY id DESC LIMIT ?";
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, playerId.toString());
            statement.setString(2, playerId.toString());
            statement.setInt(3, limit);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    String source = result.getString("source_uuid");
                    String target = result.getString("target_uuid");
                    records.add(new TransactionRecord(result.getLong("id"), result.getString("transaction_type"),
                            source == null ? null : UUID.fromString(source),
                            target == null ? null : UUID.fromString(target),
                            result.getLong("amount_ac"), result.getString("reason"), result.getString("created_at")));
                }
            }
        }
        return List.copyOf(records);
    }

    private void ensureAccountInTransaction(Connection connection, UUID playerId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)")) {
            statement.setString(1, playerId.toString()); statement.executeUpdate();
        }
    }
}

package com.aetherium.economy.service;

import com.aetherium.economy.storage.SqliteStorage;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/** Transaction-safe AC account operations. Invoke from an asynchronous executor. */
public final class EconomyService {
    private final SqliteStorage storage;
    private final long maxBalance;

    public EconomyService(SqliteStorage storage, long maxBalance) {
        this.storage = storage;
        this.maxBalance = maxBalance;
    }

    public long getBalance(UUID playerId) throws SQLException {
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement("SELECT balance_ac FROM economy_accounts WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) { return result.next() ? result.getLong(1) : 0L; }
        }
    }

    public void ensureAccount(UUID playerId, long startingBalance) throws SQLException {
        if (startingBalance < 0 || startingBalance > maxBalance) throw new IllegalArgumentException("Saldo inicial inválido");
        try (Connection connection = storage.open(); PreparedStatement statement = connection.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, ?)")) {
            statement.setString(1, playerId.toString());
            statement.setLong(2, startingBalance);
            statement.executeUpdate();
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

    private void ensureAccountInTransaction(Connection connection, UUID playerId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)")) {
            statement.setString(1, playerId.toString()); statement.executeUpdate();
        }
    }
}

package com.aetherium.economy.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/** Comprobaciones de estado de cuenta que se ejecutan dentro de la misma transacción que la operación. */
public final class AccountGuard {
    private AccountGuard() {}

    /** Lanza IllegalStateException si la cuenta existe y está bloqueada. Una cuenta inexistente se considera activa. */
    public static void requireActive(Connection connection, UUID account) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT frozen FROM economy_accounts WHERE uuid = ?")) {
            statement.setString(1, account.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (result.next() && result.getInt(1) != 0) throw new IllegalStateException("La cuenta está bloqueada");
            }
        }
    }

    /** Registra una fila del libro de transacciones dentro de la transacción actual. */
    public static void ledger(Connection connection, String type, UUID source, UUID target, long amount, String reason) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO economy_transactions(transaction_type, source_uuid, target_uuid, amount_ac, reason) VALUES(?, ?, ?, ?, ?)")) {
            statement.setString(1, type);
            statement.setString(2, source == null ? null : source.toString());
            statement.setString(3, target == null ? null : target.toString());
            statement.setLong(4, amount);
            statement.setString(5, reason);
            statement.executeUpdate();
        }
    }
}

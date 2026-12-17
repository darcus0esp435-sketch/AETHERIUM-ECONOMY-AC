package com.aetherium.economy.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** SQLite storage foundation. Each operation should acquire and close its own connection. */
public final class SqliteStorage {
    private final File databaseFile;

    public SqliteStorage(File databaseFile) { this.databaseFile = databaseFile; }

    public void initialize() throws SQLException {
        File parent = databaseFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new SQLException("No se pudo crear el directorio de datos: " + parent);
        }
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("PRAGMA journal_mode=WAL");
            statement.executeUpdate("PRAGMA foreign_keys=ON");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS economy_accounts (uuid TEXT PRIMARY KEY, balance_ac INTEGER NOT NULL DEFAULT 0 CHECK(balance_ac >= 0), created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS economy_transactions (id INTEGER PRIMARY KEY AUTOINCREMENT, transaction_type TEXT NOT NULL, source_uuid TEXT, target_uuid TEXT, amount_ac INTEGER NOT NULL CHECK(amount_ac > 0), reason TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_economy_transactions_source ON economy_transactions(source_uuid)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_economy_transactions_target ON economy_transactions(target_uuid)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS economy_schema_version (version INTEGER NOT NULL)");
            statement.executeUpdate("INSERT INTO economy_schema_version(version) SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM economy_schema_version)");
        }
    }

    public Connection open() throws SQLException {
        // transaction_mode=IMMEDIATE: con setAutoCommit(false) cada transacción toma el bloqueo de escritura
        // al empezar (respetando busy_timeout). Con BEGIN diferido, una transacción que primero lee y luego
        // escribe puede fallar al instante con SQLITE_BUSY_SNAPSHOT si otra escribió entre medias.
        Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + databaseFile.getAbsolutePath() + "?transaction_mode=IMMEDIATE");
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=5000");
        }
        return connection;
    }
}

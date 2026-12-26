package com.aetherium.economy.storage;

import com.aetherium.economy.admin.IntegrityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaMigrationTest {
    @TempDir Path temp;

    /** Crea una base de datos tal como la dejaba la versión 0.4.x (esquema v1, saldos sin libro de emisión). */
    private File legacyDatabase() throws Exception {
        File file = temp.resolve("legacy.db").toFile();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath()); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE economy_accounts (uuid TEXT PRIMARY KEY, balance_ac INTEGER NOT NULL DEFAULT 0 CHECK(balance_ac >= 0), created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            s.executeUpdate("CREATE TABLE economy_transactions (id INTEGER PRIMARY KEY AUTOINCREMENT, transaction_type TEXT NOT NULL, source_uuid TEXT, target_uuid TEXT, amount_ac INTEGER NOT NULL CHECK(amount_ac > 0), reason TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            s.executeUpdate("CREATE TABLE economy_schema_version (version INTEGER NOT NULL)");
            s.executeUpdate("INSERT INTO economy_schema_version(version) VALUES(1)");
            s.executeUpdate("INSERT INTO economy_accounts(uuid, balance_ac) VALUES('00000000-0000-0000-0000-000000000001', 300)");
            s.executeUpdate("INSERT INTO economy_accounts(uuid, balance_ac) VALUES('00000000-0000-0000-0000-000000000002', 200)");
        }
        return file;
    }

    @Test void upgradesV1DatabaseKeepingBalancesAndRecordingLegacySupply() throws Exception {
        SqliteStorage storage = new SqliteStorage(legacyDatabase());
        storage.initialize();
        assertEquals(SqliteStorage.LATEST_SCHEMA_VERSION, storage.schemaVersion());
        var report = new IntegrityService(storage).check();
        assertEquals(500L, report.circulating());
        assertEquals(500L, report.minted());
        assertTrue(report.ok(), "tras migrar, el libro debe cuadrar con el suministro existente");
        try (Connection c = storage.open(); Statement s = c.createStatement()) {
            var r = s.executeQuery("SELECT balance_ac, frozen FROM economy_accounts WHERE uuid='00000000-0000-0000-0000-000000000001'");
            assertTrue(r.next());
            assertEquals(300L, r.getLong(1));
            assertEquals(0, r.getInt(2));
        }
    }

    @Test void migrationIsIdempotent() throws Exception {
        SqliteStorage storage = new SqliteStorage(legacyDatabase());
        storage.initialize();
        storage.initialize();
        assertEquals(500L, new IntegrityService(storage).check().minted(), "el suministro heredado se registra una sola vez");
    }

    @Test void freshDatabaseStartsAtLatestVersionWithEmptyLedger() throws Exception {
        SqliteStorage storage = new SqliteStorage(temp.resolve("fresh.db").toFile());
        storage.initialize();
        assertEquals(SqliteStorage.LATEST_SCHEMA_VERSION, storage.schemaVersion());
        var report = new IntegrityService(storage).check();
        assertEquals(0L, report.minted());
        assertTrue(report.ok());
    }

    @Test void refusesDatabaseFromANewerVersion() throws Exception {
        File file = temp.resolve("future.db").toFile();
        SqliteStorage storage = new SqliteStorage(file);
        storage.initialize();
        try (Connection c = storage.open(); Statement s = c.createStatement()) { s.executeUpdate("UPDATE economy_schema_version SET version = 99"); }
        assertThrows(SQLException.class, () -> new SqliteStorage(file).initialize());
    }

    @Test void backupIsAConsistentRestorableCopyAndNeverOverwrites() throws Exception {
        SqliteStorage storage = new SqliteStorage(legacyDatabase());
        storage.initialize();
        File backup = temp.resolve("backups/copy.db").toFile();
        storage.backupTo(backup);
        assertTrue(backup.isFile());
        assertThrows(SQLException.class, () -> storage.backupTo(backup));
        SqliteStorage restored = new SqliteStorage(backup);
        restored.initialize();
        assertEquals("ok", restored.integrityCheck());
        assertEquals(500L, new IntegrityService(restored).check().circulating());
    }
}

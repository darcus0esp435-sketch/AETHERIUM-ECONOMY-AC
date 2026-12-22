package com.aetherium.economy.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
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
        try (Connection connection = open()) { migrate(connection); }
    }

    /** Versión de esquema que esta versión del plugin sabe manejar. */
    public static final int LATEST_SCHEMA_VERSION = 8;

    /** Versión de esquema registrada en la base de datos. */
    public int schemaVersion() throws SQLException {
        try (Connection connection = open(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT MAX(version) FROM economy_schema_version")) {
            return result.next() ? result.getInt(1) : 1;
        }
    }

    private void migrate(Connection connection) throws SQLException {
        int version;
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT MAX(version) FROM economy_schema_version")) {
            version = result.next() ? result.getInt(1) : 1;
        }
        if (version > LATEST_SCHEMA_VERSION) {
            throw new SQLException("La base de datos usa el esquema v" + version + ", más nuevo que el soportado por este plugin (v"
                    + LATEST_SCHEMA_VERSION + "). No se modifica.");
        }
        if (version < 2) migrateToV2(connection);
        if (version < 3) migrateToV3(connection);
        if (version < 4) migrateToV4(connection);
        if (version < 5) migrateToV5(connection);
        if (version < 6) migrateToV6(connection);
        if (version < 7) migrateToV7(connection);
        if (version < 8) migrateToV8(connection);
    }

    /**
     * v2: cuentas bloqueables, monedas físicas, registro de auditoría administrativa, y una entrada
     * LEGACY_BASELINE que registra en el libro el dinero que ya existía antes de que hubiera libro de emisión,
     * para que la comprobación de integridad (circulante + monedas = emitido - destruido) sea válida.
     */
    private void migrateToV2(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            if (!hasColumn(connection, "economy_accounts", "frozen")) {
                statement.executeUpdate("ALTER TABLE economy_accounts ADD COLUMN frozen INTEGER NOT NULL DEFAULT 0");
            }
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS economy_coins (serial TEXT PRIMARY KEY, denomination TEXT NOT NULL, value_ac INTEGER NOT NULL CHECK(value_ac > 0), status TEXT NOT NULL CHECK(status IN ('ISSUED','REDEEMED')), issued_to TEXT NOT NULL, issued_at INTEGER NOT NULL, redeemed_by TEXT, redeemed_at INTEGER)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_economy_coins_status ON economy_coins(status)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS economy_audit (id INTEGER PRIMARY KEY AUTOINCREMENT, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, actor TEXT NOT NULL, action TEXT NOT NULL, target TEXT, amount_ac INTEGER NOT NULL DEFAULT 0, reason TEXT NOT NULL)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_economy_transactions_type ON economy_transactions(transaction_type, created_at)");
            statement.executeUpdate("INSERT INTO economy_transactions(transaction_type, source_uuid, target_uuid, amount_ac, reason) "
                    + "SELECT 'LEGACY_BASELINE', NULL, NULL, SUM(balance_ac), 'schema v2: suministro existente antes del libro de emisión' "
                    + "FROM economy_accounts HAVING SUM(balance_ac) > 0");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 2");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** v3: banco (cuentas de ahorro separadas del monedero, con control de intereses por día). */
    private void migrateToV3(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS bank_accounts (uuid TEXT PRIMARY KEY, balance_ac INTEGER NOT NULL DEFAULT 0 CHECK(balance_ac >= 0), last_interest_day INTEGER NOT NULL, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 3");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** v4: mercado de jugadores (ofertas con el objeto en custodia dentro de la base de datos). */
    private void migrateToV4(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS market_listings (id INTEGER PRIMARY KEY AUTOINCREMENT, seller_uuid TEXT NOT NULL, item_blob BLOB NOT NULL, item_label TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity > 0), price_ac INTEGER NOT NULL CHECK(price_ac > 0), status TEXT NOT NULL CHECK(status IN ('ACTIVE','SOLD','CANCELLED','EXPIRED')), buyer_uuid TEXT, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, closed_at INTEGER, item_claimed INTEGER NOT NULL DEFAULT 0)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_market_status ON market_listings(status, expires_at)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_market_seller ON market_listings(seller_uuid, status)");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 4");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** v5: subastas (objeto en custodia y puja máxima retenida dentro de la propia subasta). */
    private void migrateToV5(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS auctions (id INTEGER PRIMARY KEY AUTOINCREMENT, seller_uuid TEXT NOT NULL, item_blob BLOB NOT NULL, item_label TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity > 0), start_price_ac INTEGER NOT NULL CHECK(start_price_ac > 0), current_bid_ac INTEGER NOT NULL DEFAULT 0 CHECK(current_bid_ac >= 0), high_bidder TEXT, status TEXT NOT NULL CHECK(status IN ('ACTIVE','SOLD','UNSOLD','CANCELLED')), created_at INTEGER NOT NULL, ends_at INTEGER NOT NULL, closed_at INTEGER, item_claimed INTEGER NOT NULL DEFAULT 0)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_auctions_status ON auctions(status, ends_at)");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 5");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** v6: contratos entre jugadores (la recompensa queda retenida dentro del contrato). */
    private void migrateToV6(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS contracts (id INTEGER PRIMARY KEY AUTOINCREMENT, employer_uuid TEXT NOT NULL, worker_uuid TEXT, description TEXT NOT NULL, reward_ac INTEGER NOT NULL CHECK(reward_ac > 0), status TEXT NOT NULL CHECK(status IN ('OPEN','ACCEPTED','SUBMITTED','COMPLETED','CANCELLED','EXPIRED')), created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, deadline_at INTEGER, submitted_at INTEGER, rejections INTEGER NOT NULL DEFAULT 0, closed_at INTEGER)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_contracts_status ON contracts(status)");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 6");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** v7: empresas de jugadores (tesorería compartida, miembros, invitaciones y auditoría). */
    private void migrateToV7(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS companies (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, name_key TEXT NOT NULL, owner_uuid TEXT NOT NULL, treasury_ac INTEGER NOT NULL DEFAULT 0 CHECK(treasury_ac >= 0), status TEXT NOT NULL CHECK(status IN ('ACTIVE','DISSOLVED')), created_at INTEGER NOT NULL)");
            statement.executeUpdate("CREATE UNIQUE INDEX IF NOT EXISTS idx_companies_active_name ON companies(name_key) WHERE status = 'ACTIVE'");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS company_members (company_id INTEGER NOT NULL, player_uuid TEXT NOT NULL, role TEXT NOT NULL CHECK(role IN ('OWNER','MANAGER','MEMBER')), joined_at INTEGER NOT NULL, PRIMARY KEY(company_id, player_uuid))");
            statement.executeUpdate("CREATE UNIQUE INDEX IF NOT EXISTS idx_company_members_player ON company_members(player_uuid)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS company_invites (company_id INTEGER NOT NULL, player_uuid TEXT NOT NULL, expires_at INTEGER NOT NULL, PRIMARY KEY(company_id, player_uuid))");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS company_audit (id INTEGER PRIMARY KEY AUTOINCREMENT, company_id INTEGER NOT NULL, actor_uuid TEXT NOT NULL, kind TEXT NOT NULL, amount_ac INTEGER NOT NULL DEFAULT 0, target_uuid TEXT, created_at INTEGER NOT NULL)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_company_audit_actor ON company_audit(company_id, actor_uuid, kind, created_at)");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 7");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** v8: préstamos entre jugadores (el capital ofrecido queda retenido dentro de la oferta). */
    private void migrateToV8(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS loans (id INTEGER PRIMARY KEY AUTOINCREMENT, lender_uuid TEXT NOT NULL, borrower_uuid TEXT NOT NULL, principal_ac INTEGER NOT NULL CHECK(principal_ac > 0), total_due_ac INTEGER NOT NULL CHECK(total_due_ac >= principal_ac), repaid_ac INTEGER NOT NULL DEFAULT 0 CHECK(repaid_ac >= 0), term_days INTEGER NOT NULL, status TEXT NOT NULL CHECK(status IN ('OFFERED','ACTIVE','REPAID','DEFAULTED','CANCELLED')), created_at INTEGER NOT NULL, offer_expires_at INTEGER NOT NULL, accepted_at INTEGER, due_at INTEGER, closed_at INTEGER)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_loans_status ON loans(status)");
            statement.executeUpdate("UPDATE economy_schema_version SET version = 8");
            connection.commit();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    private static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM pragma_table_info(?) WHERE name = ?")) {
            statement.setString(1, table);
            statement.setString(2, column);
            try (ResultSet result = statement.executeQuery()) { return result.next(); }
        }
    }

    /** Copia consistente en caliente ({@code VACUUM INTO}). Nunca sobrescribe un archivo existente. */
    public void backupTo(File target) throws SQLException {
        File absolute = target.getAbsoluteFile();
        if (absolute.exists()) throw new SQLException("El destino de la copia ya existe: " + absolute);
        File parent = absolute.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new SQLException("No se pudo crear " + parent);
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.execute("VACUUM INTO '" + absolute.getPath().replace("'", "''") + "'");
        }
    }

    /** Resultado de {@code PRAGMA integrity_check}; "ok" si la base está sana. */
    public String integrityCheck() throws SQLException {
        try (Connection connection = open(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
            StringBuilder out = new StringBuilder();
            while (result.next()) { if (out.length() > 0) out.append("; "); out.append(result.getString(1)); }
            return out.toString();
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

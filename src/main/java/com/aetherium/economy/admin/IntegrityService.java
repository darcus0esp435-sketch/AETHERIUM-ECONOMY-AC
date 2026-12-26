package com.aetherium.economy.admin;

import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Verifica que el dinero existente coincide con el libro: saldos en cuentas, bancos y pujas y contratos retenidos + valor de monedas físicas sin
 * canjear == emitido (MINT, STARTING_BALANCE, LEGACY_BASELINE, BANK_INTEREST) - destruido (BURN, MARKET_TAX, COMPANY_FEE). Una diferencia indica dinero
 * creado o perdido fuera del Economy Core (por ejemplo, edición directa de la base de datos).
 */
public final class IntegrityService {
    public record Report(long accounts, long circulating, long outstandingCoins, long minted, long burned, long difference) {
        public boolean ok() { return difference == 0; }
    }

    private final SqliteStorage storage;

    public IntegrityService(SqliteStorage storage) { this.storage = storage; }

    public Report check() throws SQLException {
        try (Connection c = storage.open()) {
            long accounts = scalar(c, "SELECT COUNT(*) FROM economy_accounts");
            long circulating = scalar(c, "SELECT COALESCE(SUM(balance_ac), 0) FROM economy_accounts");
            long banked = scalar(c, "SELECT COALESCE(SUM(balance_ac), 0) FROM bank_accounts");
            long held = scalar(c, "SELECT COALESCE(SUM(current_bid_ac), 0) FROM auctions WHERE status = 'ACTIVE'")
                    + scalar(c, "SELECT COALESCE(SUM(reward_ac), 0) FROM contracts WHERE status IN ('OPEN', 'ACCEPTED', 'SUBMITTED')")
                    + scalar(c, "SELECT COALESCE(SUM(treasury_ac), 0) FROM companies")
                    + scalar(c, "SELECT COALESCE(SUM(principal_ac), 0) FROM loans WHERE status = 'OFFERED'");
            long outstanding = scalar(c, "SELECT COALESCE(SUM(value_ac), 0) FROM economy_coins WHERE status = 'ISSUED'");
            long minted = scalar(c, "SELECT COALESCE(SUM(amount_ac), 0) FROM economy_transactions WHERE transaction_type IN ('MINT', 'STARTING_BALANCE', 'LEGACY_BASELINE', 'BANK_INTEREST')");
            long burned = scalar(c, "SELECT COALESCE(SUM(amount_ac), 0) FROM economy_transactions WHERE transaction_type IN ('BURN', 'MARKET_TAX', 'COMPANY_FEE')");
            return new Report(accounts, circulating + banked + held, outstanding, minted, burned, (circulating + banked + held + outstanding) - (minted - burned));
        }
    }

    private static long scalar(Connection c, String sql) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql); ResultSet r = p.executeQuery()) { return r.next() ? r.getLong(1) : 0L; }
    }
}

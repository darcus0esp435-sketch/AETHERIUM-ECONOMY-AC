package com.aetherium.economy.coins;

import com.aetherium.economy.service.AccountGuard;
import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Monedas físicas respaldadas por el libro. Retirar debita el saldo y registra cada moneda (serie única) como
 * ISSUED en la misma transacción; depositar marca la serie como REDEEMED y acredita el valor registrado en el
 * libro (no el del objeto) en otra transacción atómica. Una copia de una moneda legítima solo puede canjearse
 * una vez, y un objeto sin firma válida jamás se acepta. Invocar desde un hilo asíncrono.
 */
public final class CoinService {
    public record Token(String serial, String denomination, long valueAc, String signature) {}

    private final SqliteStorage storage;
    private final CoinDenominations denominations;
    private final CoinSigner signer;
    private final long maxBalance;
    private final int maxCoinsPerWithdraw;

    public CoinService(SqliteStorage storage, CoinDenominations denominations, CoinSigner signer, long maxBalance, int maxCoinsPerWithdraw) {
        if (maxCoinsPerWithdraw < 1) throw new IllegalArgumentException("maxCoinsPerWithdraw debe ser >= 1");
        this.storage = storage;
        this.denominations = denominations;
        this.signer = signer;
        this.maxBalance = maxBalance;
        this.maxCoinsPerWithdraw = maxCoinsPerWithdraw;
    }

    public CoinDenominations denominations() { return denominations; }
    public boolean verify(Token token) { return signer.verify(token); }

    /** Convierte {@code amountAc} del saldo en monedas físicas (mínimo de unidades). */
    public List<Token> issue(UUID account, long amountAc) throws SQLException {
        if (amountAc <= 0) throw new IllegalArgumentException("La cantidad debe ser mayor que cero");
        CoinDenominations.Breakdown breakdown = denominations.breakdown(amountAc);
        if (breakdown.remainder() != 0) throw new IllegalArgumentException("La cantidad debe ser múltiplo de " + denominations.smallest().value() + " AC");
        if (breakdown.coinCount() > maxCoinsPerWithdraw) {
            throw new CoinException(CoinException.Reason.TOO_MANY_COINS, "Requeriría " + breakdown.coinCount() + " monedas; el máximo por retirada es " + maxCoinsPerWithdraw);
        }
        List<Token> tokens = new ArrayList<>();
        for (Map.Entry<CoinDenominations.Denomination, Long> entry : breakdown.counts().entrySet()) {
            for (long i = 0; i < entry.getValue(); i++) {
                String serial = UUID.randomUUID().toString();
                tokens.add(new Token(serial, entry.getKey().key(), entry.getKey().value(),
                        signer.sign(serial, entry.getKey().key(), entry.getKey().value())));
            }
        }
        try (Connection connection = storage.open()) {
            connection.setAutoCommit(false);
            try {
                AccountGuard.requireActive(connection, account);
                try (PreparedStatement debit = connection.prepareStatement("UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?")) {
                    debit.setLong(1, amountAc); debit.setString(2, account.toString()); debit.setLong(3, amountAc);
                    if (debit.executeUpdate() != 1) throw new IllegalStateException("Saldo insuficiente");
                }
                try (PreparedStatement insert = connection.prepareStatement("INSERT INTO economy_coins(serial, denomination, value_ac, status, issued_to, issued_at) VALUES(?, ?, ?, 'ISSUED', ?, ?)")) {
                    long now = System.currentTimeMillis();
                    for (Token t : tokens) {
                        insert.setString(1, t.serial()); insert.setString(2, t.denomination()); insert.setLong(3, t.valueAc());
                        insert.setString(4, account.toString()); insert.setLong(5, now); insert.executeUpdate();
                    }
                }
                AccountGuard.ledger(connection, "COIN_ISSUE", account, null, amountAc, "withdraw " + tokens.size() + " coin(s)");
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                rethrow(exception);
            } finally { connection.setAutoCommit(true); }
        }
        return List.copyOf(tokens);
    }

    /** Deposita una moneda: devuelve el valor acreditado. */
    public long redeem(UUID account, Token token) throws SQLException {
        if (!signer.verify(token)) throw new CoinException(CoinException.Reason.INVALID_COIN, "Moneda no válida o falsificada");
        try (Connection connection = storage.open()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement ensure = connection.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)")) {
                    ensure.setString(1, account.toString()); ensure.executeUpdate();
                }
                AccountGuard.requireActive(connection, account);
                long value;
                try (PreparedStatement select = connection.prepareStatement("SELECT denomination, value_ac FROM economy_coins WHERE serial = ?")) {
                    select.setString(1, token.serial());
                    try (ResultSet result = select.executeQuery()) {
                        if (!result.next()) throw new CoinException(CoinException.Reason.INVALID_COIN, "La moneda no existe en el libro");
                        value = result.getLong(2);
                        if (value != token.valueAc() || !result.getString(1).equals(token.denomination())) {
                            throw new CoinException(CoinException.Reason.INVALID_COIN, "Los datos de la moneda no coinciden con el libro");
                        }
                    }
                }
                try (PreparedStatement mark = connection.prepareStatement("UPDATE economy_coins SET status = 'REDEEMED', redeemed_by = ?, redeemed_at = ? WHERE serial = ? AND status = 'ISSUED'")) {
                    mark.setString(1, account.toString()); mark.setLong(2, System.currentTimeMillis()); mark.setString(3, token.serial());
                    if (mark.executeUpdate() != 1) throw new CoinException(CoinException.Reason.ALREADY_REDEEMED, "Esa moneda ya fue canjeada");
                }
                try (PreparedStatement credit = connection.prepareStatement("UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?")) {
                    credit.setLong(1, value); credit.setString(2, account.toString()); credit.setLong(3, maxBalance - value);
                    if (credit.executeUpdate() != 1) throw new IllegalStateException("El saldo alcanzaría el máximo permitido");
                }
                AccountGuard.ledger(connection, "COIN_REDEEM", null, account, value, "deposit coin " + token.serial());
                connection.commit();
                return value;
            } catch (Exception exception) {
                connection.rollback();
                rethrow(exception);
                return 0L;
            } finally { connection.setAutoCommit(true); }
        }
    }

    private static void rethrow(Exception exception) throws SQLException {
        if (exception instanceof SQLException sql) throw sql;
        if (exception instanceof RuntimeException runtime) throw runtime;
        throw new SQLException("Operación de monedas fallida", exception);
    }
}

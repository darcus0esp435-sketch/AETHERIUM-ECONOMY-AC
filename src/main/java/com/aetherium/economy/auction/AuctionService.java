package com.aetherium.economy.auction;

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
 * Subastas. El objeto está en custodia en la base de datos; la puja más alta queda retenida (debitada del postor)
 * dentro de la subasta y se devuelve en la misma transacción en que otro la supera, de modo que el dinero retenido
 * siempre cuenta para la integridad económica. Al cerrar, el vendedor cobra la puja menos el impuesto (destruido).
 * Antisniping: una puja en los últimos minutos alarga el cierre.
 */
public final class AuctionService {
    public record Auction(long id, UUID seller, String label, int quantity, long startPriceAc, long currentBidAc, UUID highBidder, long endsAt) {}
    public record Claimable(long id, byte[] blob, String label, int quantity) {}
    public record Closed(long id, UUID seller, UUID winner, long priceAc, long netToSeller, long taxAc) {}

    private final SqliteStorage storage;
    private final long maxBalance;
    private final int taxBps, minIncrementBps, maxActivePerSeller;
    private final long antiSnipeWindowMs, antiSnipeExtendMs;
    private final LongSupplier nowMillis;

    public AuctionService(SqliteStorage storage, long maxBalance, int taxBps, int minIncrementBps, int maxActivePerSeller,
                          long antiSnipeWindowMs, long antiSnipeExtendMs, LongSupplier nowMillis) {
        if (taxBps < 0 || taxBps > 5000) throw new IllegalArgumentException("Impuesto fuera de rango");
        if (minIncrementBps < 0 || minIncrementBps > 5000) throw new IllegalArgumentException("Incremento mínimo fuera de rango");
        if (maxActivePerSeller < 1) throw new IllegalArgumentException("Máximo de subastas activas inválido");
        this.storage = storage; this.maxBalance = maxBalance; this.taxBps = taxBps; this.minIncrementBps = minIncrementBps;
        this.maxActivePerSeller = maxActivePerSeller; this.antiSnipeWindowMs = antiSnipeWindowMs;
        this.antiSnipeExtendMs = antiSnipeExtendMs; this.nowMillis = nowMillis;
    }

    public int taxBps() { return taxBps; }
    public long taxFor(long price) { return price / 10_000 * taxBps + (price % 10_000) * taxBps / 10_000; }

    /** Puja mínima válida ahora para esta subasta. */
    public static long minimumBid(long startPrice, long currentBid, int minIncrementBps) {
        if (currentBid == 0) return startPrice;
        long step = Math.max(1, currentBid / 10_000 * minIncrementBps + (currentBid % 10_000) * minIncrementBps / 10_000);
        return Math.addExact(currentBid, step);
    }

    public long create(UUID seller, byte[] blob, String label, int quantity, long startPriceAc, long durationMillis) throws SQLException {
        if (blob == null || blob.length == 0) throw new IllegalArgumentException("Objeto vacío");
        if (quantity <= 0) throw new IllegalArgumentException("Cantidad inválida");
        if (startPriceAc <= 0 || startPriceAc > maxBalance) throw new IllegalArgumentException("Precio inicial inválido");
        if (durationMillis <= 0) throw new IllegalArgumentException("Duración inválida");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, seller);
                long now = nowMillis.getAsLong();
                if (scalar(c, "SELECT COUNT(*) FROM auctions WHERE seller_uuid = ? AND status = 'ACTIVE'", seller.toString()) >= maxActivePerSeller)
                    throw new IllegalStateException("Ya tienes el máximo de subastas activas (" + maxActivePerSeller + ")");
                long id;
                try (PreparedStatement p = c.prepareStatement("INSERT INTO auctions(seller_uuid, item_blob, item_label, quantity, start_price_ac, status, created_at, ends_at) VALUES(?, ?, ?, ?, ?, 'ACTIVE', ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                    p.setString(1, seller.toString()); p.setBytes(2, blob); p.setString(3, label); p.setInt(4, quantity);
                    p.setLong(5, startPriceAc); p.setLong(6, now); p.setLong(7, Math.addExact(now, durationMillis));
                    p.executeUpdate();
                    try (ResultSet k = p.getGeneratedKeys()) { k.next(); id = k.getLong(1); }
                }
                c.commit();
                return id;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Puja {@code amount} AC (queda retenida). Devuelve la hora de cierre vigente (puede haberse alargado). */
    public long bid(UUID bidder, long auctionId, long amount) throws SQLException {
        if (amount <= 0) throw new IllegalArgumentException("La puja debe ser mayor que cero");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                long now = nowMillis.getAsLong();
                UUID seller; long start, current, endsAt; UUID previous;
                try (PreparedStatement p = c.prepareStatement("SELECT seller_uuid, start_price_ac, current_bid_ac, high_bidder, ends_at FROM auctions WHERE id = ? AND status = 'ACTIVE' AND ends_at > ?")) {
                    p.setLong(1, auctionId); p.setLong(2, now);
                    try (ResultSet r = p.executeQuery()) {
                        if (!r.next()) throw new IllegalStateException("La subasta ya terminó o no existe");
                        seller = UUID.fromString(r.getString(1)); start = r.getLong(2); current = r.getLong(3);
                        previous = r.getString(4) == null ? null : UUID.fromString(r.getString(4)); endsAt = r.getLong(5);
                    }
                }
                if (seller.equals(bidder)) throw new IllegalStateException("No puedes pujar en tu propia subasta");
                AccountGuard.requireActive(c, bidder);
                long min = minimumBid(start, current, minIncrementBps);
                if (amount < min) throw new IllegalStateException("La puja mínima es " + min + " AC");
                // El postor paga la puja completa; si ya era el mejor postor se le devuelve primero la anterior.
                if (previous != null) refund(c, previous, current, auctionId);
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?",
                        amount, bidder.toString(), amount) != 1) throw new IllegalStateException("Saldo insuficiente");
                long newEnds = endsAt - now < antiSnipeWindowMs ? Math.max(endsAt, Math.addExact(now, antiSnipeExtendMs)) : endsAt;
                if (update(c, "UPDATE auctions SET current_bid_ac = ?, high_bidder = ?, ends_at = ? WHERE id = ? AND status = 'ACTIVE' AND current_bid_ac = ?",
                        amount, bidder.toString(), newEnds, auctionId, current) != 1) throw new IllegalStateException("La puja cambió; inténtalo de nuevo");
                AccountGuard.ledger(c, "AUCTION_BID_HOLD", bidder, null, amount, "auction " + auctionId + " bid held");
                c.commit();
                return newEnds;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    private void refund(Connection c, UUID account, long amount, long auctionId) throws SQLException {
        update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", account.toString());
        if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                amount, account.toString(), maxBalance - amount) != 1) throw new IllegalStateException("No se puede reembolsar al postor anterior");
        AccountGuard.ledger(c, "AUCTION_BID_REFUND", null, account, amount, "auction " + auctionId + " outbid refund");
    }

    /** Cancela una subasta propia que aún no tiene pujas. */
    public void cancel(UUID seller, long auctionId) throws SQLException {
        try (Connection c = storage.open()) {
            if (update(c, "UPDATE auctions SET status = 'CANCELLED', closed_at = ? WHERE id = ? AND seller_uuid = ? AND status = 'ACTIVE' AND current_bid_ac = 0",
                    nowMillis.getAsLong(), auctionId, seller.toString()) != 1)
                throw new IllegalStateException("Solo puedes cancelar tus subastas activas sin pujas");
        }
    }

    /**
     * Cierra las subastas vencidas: con postor se liquidan (vendedor cobra puja menos impuesto, que se destruye);
     * sin postor el objeto vuelve al vendedor. Si el vendedor superaría el saldo máximo esa subasta queda para la
     * próxima ejecución. Seguro de repetir.
     */
    public List<Closed> settleDue() throws SQLException {
        List<Closed> closed = new ArrayList<>();
        List<Long> due = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement("SELECT id FROM auctions WHERE status = 'ACTIVE' AND ends_at <= ? ORDER BY id LIMIT 200")) {
            p.setLong(1, nowMillis.getAsLong());
            try (ResultSet r = p.executeQuery()) { while (r.next()) due.add(r.getLong(1)); }
        }
        for (long id : due) {
            try (Connection c = storage.open()) {
                c.setAutoCommit(false);
                try {
                    UUID seller; long bid; UUID winner;
                    try (PreparedStatement p = c.prepareStatement("SELECT seller_uuid, current_bid_ac, high_bidder FROM auctions WHERE id = ? AND status = 'ACTIVE' AND ends_at <= ?")) {
                        p.setLong(1, id); p.setLong(2, nowMillis.getAsLong());
                        try (ResultSet r = p.executeQuery()) {
                            if (!r.next()) { c.rollback(); continue; }
                            seller = UUID.fromString(r.getString(1)); bid = r.getLong(2); winner = r.getString(3) == null ? null : UUID.fromString(r.getString(3));
                        }
                    }
                    if (winner == null) {
                        update(c, "UPDATE auctions SET status = 'UNSOLD', closed_at = ? WHERE id = ? AND status = 'ACTIVE'", nowMillis.getAsLong(), id);
                        c.commit(); closed.add(new Closed(id, seller, null, 0, 0, 0));
                        continue;
                    }
                    long tax = taxFor(bid), net = bid - tax;
                    update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", seller.toString());
                    if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                            net, seller.toString(), maxBalance - net) != 1) { c.rollback(); continue; }    // reintenta más tarde
                    if (update(c, "UPDATE auctions SET status = 'SOLD', closed_at = ? WHERE id = ? AND status = 'ACTIVE'", nowMillis.getAsLong(), id) != 1)
                        throw new IllegalStateException("Estado inesperado de la subasta " + id);
                    // El dinero deja de estar retenido al salir de ACTIVE (la integridad solo cuenta las ACTIVE): va al vendedor y el impuesto se destruye.
                    AccountGuard.ledger(c, "AUCTION_SALE", winner, seller, net, "auction " + id);
                    if (tax > 0) AccountGuard.ledger(c, "MARKET_TAX", winner, null, tax, "auction tax " + id);
                    c.commit(); closed.add(new Closed(id, seller, winner, bid, net, tax));
                } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
            }
        }
        return closed;
    }

    /** Busca una subasta activa para la pantalla de detalle. */
    public Auction findActive(long auctionId) throws SQLException {
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, seller_uuid, item_label, quantity, start_price_ac, current_bid_ac, high_bidder, ends_at "
                        + "FROM auctions WHERE id = ? AND status = 'ACTIVE' AND ends_at > ?")) {
            p.setLong(1, auctionId);
            p.setLong(2, nowMillis.getAsLong());
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) return null;
                return new Auction(r.getLong(1), UUID.fromString(r.getString(2)), r.getString(3), r.getInt(4),
                        r.getLong(5), r.getLong(6),
                        r.getString(7) == null ? null : UUID.fromString(r.getString(7)), r.getLong(8));
            }
        }
    }

    /** Incremento mínimo calculado con la configuración real de este servidor. */
    public long minimumBidFor(Auction auction) {
        return minimumBid(auction.startPriceAc(), auction.currentBidAc(), minIncrementBps);
    }

    public List<Auction> browse(int limit, int offset) throws SQLException {
        return query("status = 'ACTIVE' AND ends_at > ?", nowMillis.getAsLong(), Math.max(1, Math.min(limit, 50)), Math.max(0, offset));
    }

    public List<Auction> mine(UUID seller) throws SQLException {
        return query("status = 'ACTIVE' AND ends_at > ? AND seller_uuid = '" + seller + "'", nowMillis.getAsLong(), 50, 0);
    }

    private List<Auction> query(String where, long now, int limit, int offset) throws SQLException {
        List<Auction> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, seller_uuid, item_label, quantity, start_price_ac, current_bid_ac, high_bidder, ends_at FROM auctions WHERE " + where + " ORDER BY ends_at LIMIT ? OFFSET ?")) {
            p.setLong(1, now); p.setInt(2, limit); p.setInt(3, offset);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) out.add(new Auction(r.getLong(1), UUID.fromString(r.getString(2)), r.getString(3), r.getInt(4), r.getLong(5), r.getLong(6),
                        r.getString(7) == null ? null : UUID.fromString(r.getString(7)), r.getLong(8)));
            }
        }
        return out;
    }

    /** Objetos reclamables: ganados por el jugador, o suyos sin vender/cancelados. */
    public List<Claimable> pending(UUID player) throws SQLException {
        List<Claimable> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, item_blob, item_label, quantity FROM auctions WHERE item_claimed = 0 AND "
                        + "((status = 'SOLD' AND high_bidder = ?1) OR (status IN ('UNSOLD','CANCELLED') AND seller_uuid = ?1)) ORDER BY id")) {
            p.setString(1, player.toString());
            try (ResultSet r = p.executeQuery()) { while (r.next()) out.add(new Claimable(r.getLong(1), r.getBytes(2), r.getString(3), r.getInt(4))); }
        }
        return out;
    }

    public boolean claim(UUID player, long auctionId) throws SQLException {
        try (Connection c = storage.open()) {
            return update(c, "UPDATE auctions SET item_claimed = 1 WHERE id = ? AND item_claimed = 0 AND "
                    + "((status = 'SOLD' AND high_bidder = ?) OR (status IN ('UNSOLD','CANCELLED') AND seller_uuid = ?))",
                    auctionId, player.toString(), player.toString()) == 1;
        }
    }

    public void releaseClaim(UUID player, long auctionId) throws SQLException {
        try (Connection c = storage.open()) {
            if (update(c, "UPDATE auctions SET item_claimed = 0 WHERE id = ? AND item_claimed = 1 AND "
                    + "((status = 'SOLD' AND high_bidder = ?) OR (status IN ('UNSOLD','CANCELLED') AND seller_uuid = ?))",
                    auctionId, player.toString(), player.toString()) != 1) throw new IllegalStateException("No se pudo liberar el reclamo " + auctionId);
        }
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

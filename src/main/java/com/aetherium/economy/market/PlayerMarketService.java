package com.aetherium.economy.market;

import com.aetherium.economy.service.AccountGuard;
import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Mercado entre jugadores. El objeto vive en custodia (como bytes opacos) dentro de la base de datos mientras la
 * oferta está activa, así que no existe en ningún inventario y no puede duplicarse. Una compra es una sola
 * transacción: gana quien logre el cambio atómico ACTIVE→SOLD; el dinero se mueve y el impuesto se destruye
 * (MARKET_TAX) en esa misma transacción. La entrega del objeto es aparte y "claim-first" (una sola vez).
 */
public final class PlayerMarketService {
    public record Listing(long id, UUID seller, String label, int quantity, long priceAc, long expiresAt) {}
    public record Claimable(long id, byte[] blob, String label, int quantity) {}
    public record Sale(long id, UUID seller, long priceAc, long taxAc, long netToSeller) {}

    private final SqliteStorage storage;
    private final long maxBalance;
    private final int taxBps;
    private final int maxActivePerSeller;
    private final LongSupplier nowMillis;

    public PlayerMarketService(SqliteStorage storage, long maxBalance, int taxBps, int maxActivePerSeller, LongSupplier nowMillis) {
        if (taxBps < 0 || taxBps > 5000) throw new IllegalArgumentException("El impuesto debe estar entre 0 y 5000 puntos básicos");
        if (maxActivePerSeller < 1) throw new IllegalArgumentException("El máximo de ofertas activas debe ser al menos 1");
        this.storage = storage; this.maxBalance = maxBalance; this.taxBps = taxBps;
        this.maxActivePerSeller = maxActivePerSeller; this.nowMillis = nowMillis;
    }

    public int taxBps() { return taxBps; }

    /** Impuesto sobre un precio (redondeo hacia abajo, sin desbordar). */
    public long taxFor(long price) { return price / 10_000 * taxBps + (price % 10_000) * taxBps / 10_000; }

    /** Publica una oferta. El llamador debe haber retirado ya el objeto del inventario. Devuelve el id. */
    public long list(UUID seller, byte[] itemBlob, String label, int quantity, long priceAc, long durationMillis) throws SQLException {
        if (itemBlob == null || itemBlob.length == 0) throw new IllegalArgumentException("Objeto vacío");
        if (quantity <= 0) throw new IllegalArgumentException("Cantidad inválida");
        if (priceAc <= 0 || priceAc > maxBalance) throw new IllegalArgumentException("Precio inválido");
        if (durationMillis <= 0) throw new IllegalArgumentException("Duración inválida");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, seller);
                if (scalar(c, "SELECT COUNT(*) FROM market_listings WHERE seller_uuid = ? AND status = 'ACTIVE' AND expires_at > ?", seller.toString(), nowMillis.getAsLong()) >= maxActivePerSeller)
                    throw new IllegalStateException("Ya tienes el máximo de ofertas activas (" + maxActivePerSeller + ")");
                long now = nowMillis.getAsLong();
                long id;
                try (PreparedStatement p = c.prepareStatement("INSERT INTO market_listings(seller_uuid, item_blob, item_label, quantity, price_ac, status, created_at, expires_at) VALUES(?, ?, ?, ?, ?, 'ACTIVE', ?, ?)",
                        java.sql.Statement.RETURN_GENERATED_KEYS)) {
                    p.setString(1, seller.toString()); p.setBytes(2, itemBlob); p.setString(3, label); p.setInt(4, quantity);
                    p.setLong(5, priceAc); p.setLong(6, now); p.setLong(7, Math.addExact(now, durationMillis));
                    p.executeUpdate();
                    try (ResultSet keys = p.getGeneratedKeys()) { keys.next(); id = keys.getLong(1); }
                }
                c.commit();
                return id;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public Sale buy(UUID buyer, long listingId) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                UUID seller; long price;
                try (PreparedStatement p = c.prepareStatement("SELECT seller_uuid, price_ac FROM market_listings WHERE id = ? AND status = 'ACTIVE' AND expires_at > ?")) {
                    p.setLong(1, listingId); p.setLong(2, nowMillis.getAsLong());
                    try (ResultSet r = p.executeQuery()) {
                        if (!r.next()) throw new IllegalStateException("La oferta ya no está disponible");
                        seller = UUID.fromString(r.getString(1)); price = r.getLong(2);
                    }
                }
                if (seller.equals(buyer)) throw new IllegalStateException("No puedes comprar tu propia oferta");
                AccountGuard.requireActive(c, buyer);
                AccountGuard.requireActive(c, seller);
                // Cambio atómico: solo una compra puede pasar de ACTIVE a SOLD.
                if (update(c, "UPDATE market_listings SET status = 'SOLD', buyer_uuid = ?, closed_at = ? WHERE id = ? AND status = 'ACTIVE' AND expires_at > ?",
                        buyer.toString(), nowMillis.getAsLong(), listingId, nowMillis.getAsLong()) != 1)
                    throw new IllegalStateException("La oferta ya no está disponible");
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?",
                        price, buyer.toString(), price) != 1) throw new IllegalStateException("Saldo insuficiente");
                long tax = taxFor(price), net = price - tax;
                update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", seller.toString());
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?",
                        net, seller.toString(), maxBalance - net) != 1) throw new IllegalStateException("El vendedor superaría el saldo máximo");
                AccountGuard.ledger(c, "MARKET_SALE", buyer, seller, net, "market listing " + listingId);
                if (tax > 0) AccountGuard.ledger(c, "MARKET_TAX", buyer, null, tax, "market tax listing " + listingId);
                c.commit();
                return new Sale(listingId, seller, price, tax, net);
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Cancela una oferta propia activa; el objeto queda pendiente de reclamar por el vendedor. */
    public void cancel(UUID seller, long listingId) throws SQLException {
        try (Connection c = storage.open()) {
            if (update(c, "UPDATE market_listings SET status = 'CANCELLED', closed_at = ? WHERE id = ? AND seller_uuid = ? AND status = 'ACTIVE'",
                    nowMillis.getAsLong(), listingId, seller.toString()) != 1)
                throw new IllegalStateException("No tienes una oferta activa con ese id");
        }
    }

    /** Marca como vencidas las ofertas cuyo plazo terminó; los objetos vuelven a ser reclamables por su vendedor. */
    public int expireOverdue() throws SQLException {
        try (Connection c = storage.open()) {
            return update(c, "UPDATE market_listings SET status = 'EXPIRED', closed_at = ? WHERE status = 'ACTIVE' AND expires_at <= ?", nowMillis.getAsLong(), nowMillis.getAsLong());
        }
    }

    public List<Listing> browse(int limit, int offset) throws SQLException {
        return listings("status = 'ACTIVE' AND expires_at > ?", Math.max(1, Math.min(limit, 50)), Math.max(0, offset), nowMillis.getAsLong());
    }

    public List<Listing> mine(UUID seller) throws SQLException {
        return listings("status = 'ACTIVE' AND expires_at > ? AND seller_uuid = '" + seller + "'", 50, 0, nowMillis.getAsLong());
    }

    private List<Listing> listings(String where, int limit, int offset, long now) throws SQLException {
        List<Listing> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, seller_uuid, item_label, quantity, price_ac, expires_at FROM market_listings WHERE " + where + " ORDER BY id DESC LIMIT ? OFFSET ?")) {
            p.setLong(1, now); p.setInt(2, limit); p.setInt(3, offset);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) out.add(new Listing(r.getLong(1), UUID.fromString(r.getString(2)), r.getString(3), r.getInt(4), r.getLong(5), r.getLong(6)));
            }
        }
        return out;
    }

    /** Objetos que este jugador puede reclamar: comprados por él, o suyos cancelados/vencidos. */
    public List<Claimable> pending(UUID player) throws SQLException {
        expireOverdue();
        List<Claimable> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id, item_blob, item_label, quantity FROM market_listings WHERE item_claimed = 0 AND "
                        + "((status = 'SOLD' AND buyer_uuid = ?1) OR (status IN ('CANCELLED','EXPIRED') AND seller_uuid = ?1)) ORDER BY id")) {
            p.setString(1, player.toString());
            try (ResultSet r = p.executeQuery()) { while (r.next()) out.add(new Claimable(r.getLong(1), r.getBytes(2), r.getString(3), r.getInt(4))); }
        }
        return out;
    }

    /** Reclama (una sola vez) un objeto pendiente. Devuelve false si otro proceso ya lo reclamó o no es del jugador. */
    public boolean claim(UUID player, long listingId) throws SQLException {
        try (Connection c = storage.open()) {
            return update(c, "UPDATE market_listings SET item_claimed = 1 WHERE id = ? AND item_claimed = 0 AND "
                    + "((status = 'SOLD' AND buyer_uuid = ?) OR (status IN ('CANCELLED','EXPIRED') AND seller_uuid = ?))",
                    listingId, player.toString(), player.toString()) == 1;
        }
    }

    /** Deshace un claim si no se pudo entregar el objeto (inventario lleno, jugador desconectado). */
    public void releaseClaim(UUID player, long listingId) throws SQLException {
        try (Connection c = storage.open()) {
            if (update(c, "UPDATE market_listings SET item_claimed = 0 WHERE id = ? AND item_claimed = 1 AND "
                    + "((status = 'SOLD' AND buyer_uuid = ?) OR (status IN ('CANCELLED','EXPIRED') AND seller_uuid = ?))",
                    listingId, player.toString(), player.toString()) != 1) throw new IllegalStateException("No se pudo liberar el reclamo " + listingId);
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

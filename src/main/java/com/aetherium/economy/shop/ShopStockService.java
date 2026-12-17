package com.aetherium.economy.shop;

import com.aetherium.economy.storage.SqliteStorage;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Persistent stock ledger. Stock decrements are atomic and cannot become negative. */
public final class ShopStockService {
    public record Stock(String shopId, String itemKey, long quantity, long updatedAt) {}
    private final SqliteStorage storage;
    public ShopStockService(SqliteStorage storage) { this.storage = storage; }

    public void initialize() throws SQLException {
        try (Connection c = storage.open(); var s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS shop_stock (shop_id TEXT NOT NULL, item_key TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity >= 0), updated_at INTEGER NOT NULL, PRIMARY KEY(shop_id,item_key))");
        }
    }
    public void setStock(String shopId, String itemKey, long quantity) throws SQLException {
        validate(shopId, itemKey);
        if (quantity < 0) throw new IllegalArgumentException("El stock no puede ser negativo.");
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO shop_stock(shop_id,item_key,quantity,updated_at) VALUES(?,?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET quantity=excluded.quantity,updated_at=excluded.updated_at")) {
            p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, quantity); p.setLong(4, System.currentTimeMillis()); p.executeUpdate();
        }
    }
    public Stock get(String shopId, String itemKey) throws SQLException {
        validate(shopId, itemKey);
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement("SELECT quantity,updated_at FROM shop_stock WHERE shop_id=? AND item_key=?")) {
            p.setString(1, shopId); p.setString(2, itemKey);
            try (ResultSet r = p.executeQuery()) { return r.next() ? new Stock(shopId,itemKey,r.getLong(1),r.getLong(2)) : new Stock(shopId,itemKey,0,0); }
        }
    }
    /** Atomically reserves stock for a purchase; false means insufficient stock. */
    public boolean reserve(String shopId, String itemKey, long quantity) throws SQLException {
        validate(shopId, itemKey);
        if (quantity <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "UPDATE shop_stock SET quantity=quantity-?,updated_at=? WHERE shop_id=? AND item_key=? AND quantity>=?")) {
            p.setLong(1, quantity); p.setLong(2, System.currentTimeMillis()); p.setString(3, shopId); p.setString(4, itemKey); p.setLong(5, quantity);
            return p.executeUpdate() == 1;
        }
    }
    public void restock(String shopId, String itemKey, long quantity) throws SQLException {
        validate(shopId, itemKey);
        if (quantity <= 0) throw new IllegalArgumentException("La reposición debe ser positiva.");
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO shop_stock(shop_id,item_key,quantity,updated_at) VALUES(?,?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET quantity=quantity+excluded.quantity,updated_at=excluded.updated_at")) {
            p.setString(1,shopId); p.setString(2,itemKey); p.setLong(3,quantity); p.setLong(4,System.currentTimeMillis()); p.executeUpdate();
        }
    }
    private static void validate(String shop, String item) {
        if (shop == null || !shop.matches("[a-z0-9_.:-]{2,96}") || item == null || !item.matches("[A-Z0-9_]{1,64}"))
            throw new IllegalArgumentException("Identificador de tienda o artículo inválido.");
    }
}

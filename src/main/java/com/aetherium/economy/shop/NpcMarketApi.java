package com.aetherium.economy.shop;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** Stable Bukkit ServicesManager contract for NPC and off-world civilization markets. */
public interface NpcMarketApi {
    record Quote(String shopId, String itemKey, long unitPriceAc, long availableStock,
                 long quantity, long totalPriceAc, long quotedAt) {}
    record Purchase(UUID deliveryId, UUID buyer, String shopId, String itemKey,
                    long quantity, long totalPriceAc, UUID sellerAccount, String ownerEntityId) {}
    record Delivery(UUID deliveryId, String shopId, String itemKey, long quantity,
                    long totalPriceAc, long createdAt) {}
    record HistoryEntry(UUID deliveryId, String shopId, String itemKey, long quantity,
                        long totalPriceAc, long createdAt, boolean delivered) {}
    /** Public shop metadata for CONTROL/Visual catalog discovery; never exposes balances. */
    record ShopInfo(String shopId, UUID sellerAccount, String ownerEntityId,
                    long basePriceAc, long targetStock) {}

    /** Returns registered markets in stable order for UI discovery. Default keeps older/custom providers binary-friendly. */
    default List<ShopInfo> shops() throws SQLException { return List.of(); }
    void registerShop(String shopId, UUID sellerAccount, String ownerEntityId, long basePriceAc, long targetStock) throws SQLException;
    void setStock(String shopId, String itemKey, long quantity) throws SQLException;
    void setItemBasePrice(String shopId, String itemKey, long basePriceAc) throws SQLException;
    Long itemBasePrice(String shopId, String itemKey) throws SQLException;
    void replaceItemBasePrices(String shopId, java.util.Map<String, Long> prices) throws SQLException;
    java.util.Map<String, Long> stockSnapshot(String shopId) throws SQLException;
    Quote quote(String shopId, String itemKey, long quantity) throws SQLException;
    Purchase purchase(UUID buyer, String shopId, String itemKey, long quantity) throws SQLException;
    /** Checkout atómico de varias líneas; operationId hace idempotentes los reintentos. */
    List<Purchase> purchaseCart(UUID buyer, String shopId, java.util.Map<String, Long> quantities, UUID operationId) throws SQLException;
    List<Delivery> pendingDeliveries(UUID buyer) throws SQLException;
    List<HistoryEntry> purchaseHistory(UUID buyer, String shopId, int limit) throws SQLException;
    void setFavorite(UUID player, String itemKey, boolean favorite) throws SQLException;
    List<String> favoriteItems(UUID player) throws SQLException;
    /** Reclama atómicamente una entrega: solo una llamada puede ganar; las demás lanzan IllegalStateException. */
    void markDelivered(UUID buyer, UUID deliveryId) throws SQLException;
    /** Devuelve a pendiente una entrega reclamada que no pudo entregarse (inventario lleno, jugador desconectado). */
    default void releaseDelivery(UUID buyer, UUID deliveryId) throws SQLException {
        throw new UnsupportedOperationException("releaseDelivery no soportado por esta implementación");
    }
}

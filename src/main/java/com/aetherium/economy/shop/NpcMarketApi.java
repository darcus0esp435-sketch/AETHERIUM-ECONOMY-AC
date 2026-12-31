package com.aetherium.economy.shop;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Stable Bukkit ServicesManager contract for NPC and off-world civilization markets. */
public interface NpcMarketApi {
    record ShopInfo(String shopId, UUID sellerAccount, String ownerEntityId, long basePriceAc, long targetStock) {}
    record Quote(String shopId, String itemKey, long unitPriceAc, long availableStock,
                 long quantity, long totalPriceAc, long quotedAt) {}
    record Purchase(UUID deliveryId, UUID buyer, String shopId, String itemKey,
                    long quantity, long totalPriceAc, UUID sellerAccount, String ownerEntityId) {}
    record Delivery(UUID deliveryId, String shopId, String itemKey, long quantity,
                    long totalPriceAc, long createdAt) {}

    void registerShop(String shopId, UUID sellerAccount, String ownerEntityId, long basePriceAc, long targetStock) throws SQLException;
    void setStock(String shopId, String itemKey, long quantity) throws SQLException;
    void setItemBasePrice(String shopId, String itemKey, long basePriceAc) throws SQLException;
    void initializeCatalog(String shopId, Map<String, Long> basePrices, long initialStock) throws SQLException;
    java.util.Map<String, Long> stockSnapshot(String shopId) throws SQLException;
    List<ShopInfo> shops() throws SQLException;
    void restock(String shopId, String itemKey, long quantity) throws SQLException;
    Quote quote(String shopId, String itemKey, long quantity) throws SQLException;
    Purchase purchase(UUID buyer, String shopId, String itemKey, long quantity) throws SQLException;
    List<Delivery> pendingDeliveries(UUID buyer) throws SQLException;
    void markDelivered(UUID buyer, UUID deliveryId) throws SQLException;
}

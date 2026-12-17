package com.aetherium.economy.shop;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** Stable Bukkit ServicesManager contract for NPC and off-world civilization markets. */
public interface NpcMarketApi {
    record Quote(String shopId, String itemKey, long unitPriceAc, long availableStock,
                 long quantity, long totalPriceAc, long quotedAt) {}
    record Purchase(UUID deliveryId, UUID buyer, String shopId, String itemKey,
                    long quantity, long totalPriceAc, UUID sellerAccount) {}
    record Delivery(UUID deliveryId, String shopId, String itemKey, long quantity,
                    long totalPriceAc, long createdAt) {}

    void registerShop(String shopId, UUID sellerAccount, long basePriceAc, long targetStock) throws SQLException;
    void setStock(String shopId, String itemKey, long quantity) throws SQLException;
    java.util.Map<String, Long> stockSnapshot(String shopId) throws SQLException;
    Quote quote(String shopId, String itemKey, long quantity, long demand, long supply) throws SQLException;
    Purchase purchase(UUID buyer, String shopId, String itemKey, long quantity,
                      long demand, long supply) throws SQLException;
    List<Delivery> pendingDeliveries(UUID buyer) throws SQLException;
    void markDelivered(UUID buyer, UUID deliveryId) throws SQLException;
}

package com.aetherium.economy.bridge;

import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.shop.NpcMarketApi;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Optional Fabric client bridge. Paper remains authoritative for balances,
 * prices, stock, checkout and delivery. Wire formats are versioned and bounded.
 */
public final class VisualsEconomyBridge implements PluginMessageListener {
    public static final String BALANCE_REQUEST = "aetherium:ac_balance_request";
    public static final String BALANCE_RESPONSE = "aetherium:ac_balance";
    public static final String CATALOG_REQUEST = "aetherium:ac_market_catalog_request";
    public static final String CATALOG_RESPONSE = "aetherium:ac_market_catalog";
    public static final String MARKET_BUY = "aetherium:ac_market_buy";
    public static final String MARKET_RESULT = "aetherium:ac_market_result";
    private static final int PROTOCOL = 1;
    private static final int MAX_MESSAGE = 4096;

    private final JavaPlugin plugin;
    private final EconomyService economy;
    private final NpcMarketApi markets;

    public VisualsEconomyBridge(JavaPlugin plugin, EconomyService economy, NpcMarketApi markets) {
        this.plugin = plugin;
        this.economy = economy;
        this.markets = markets;
    }

    public void register() {
        var messenger = Bukkit.getMessenger();
        for (String channel : List.of(BALANCE_RESPONSE, CATALOG_RESPONSE, MARKET_RESULT))
            messenger.registerOutgoingPluginChannel(plugin, channel);
        for (String channel : List.of(BALANCE_REQUEST, CATALOG_REQUEST, MARKET_BUY))
            messenger.registerIncomingPluginChannel(plugin, channel, this);
    }

    public void unregister() {
        var messenger = Bukkit.getMessenger();
        messenger.unregisterIncomingPluginChannel(plugin);
        messenger.unregisterOutgoingPluginChannel(plugin);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (message == null || message.length == 0 || message.length > MAX_MESSAGE) return;
        if (BALANCE_REQUEST.equals(channel)) {
            if (!validEmptyRequest(message)) return;
            sendBalance(player);
        } else if (CATALOG_REQUEST.equals(channel)) {
            String shopId = readShopRequest(message);
            if (shopId != null) sendCatalog(player, shopId);
        } else if (MARKET_BUY.equals(channel)) {
            BuyRequest request = readBuyRequest(message);
            if (request != null) buy(player, request);
        }
    }

    private void sendBalance(Player player) {
        UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long balance;
            try {
                economy.ensureAccount(playerId, plugin.getConfig().getLong("limits.starting-balance", 0));
                balance = economy.getBalance(playerId);
            } catch (Exception ex) {
                plugin.getLogger().warning("No se pudo consultar el saldo AC de " + playerId + ": " + ex.getMessage());
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                send(player, BALANCE_RESPONSE, out -> { out.writeByte(PROTOCOL); out.writeLong(balance); });
            });
        });
    }

    private void sendCatalog(Player player, String shopId) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<CatalogItem> items = new ArrayList<>();
            try {
                Map<String, Long> stock = markets.stockSnapshot(shopId);
                for (Map.Entry<String, Long> entry : stock.entrySet()) {
                    String key = entry.getKey();
                    long quantity = entry.getValue();
                    if (key == null || !key.matches("[A-Z0-9_]{1,64}") || quantity < 0) continue;
                    long price = 0;
                    if (quantity > 0) {
                        try { price = markets.quote(shopId, key, 1).unitPriceAc(); }
                        catch (Exception ignored) { /* Out-of-stock/invalid entries remain visible at zero. */ }
                    }
                    items.add(new CatalogItem(key, quantity, Math.max(0, price)));
                }
            } catch (Exception ex) {
                String error = "No se pudo cargar el mercado: " + safeMessage(ex);
                Bukkit.getScheduler().runTask(plugin, () -> sendResult(player, false, error));
                return;
            }

            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                int offset = 0;
                do {
                    int end = Math.min(items.size(), offset + 54);
                    List<CatalogItem> batch = items.subList(offset, end);
                    send(player, CATALOG_RESPONSE, out -> {
                        out.writeByte(PROTOCOL);
                        out.writeUTF(shopId);
                        out.writeUTF(shopId);
                        out.writeByte(batch.size());
                        for (CatalogItem item : batch) {
                            out.writeUTF(item.key());
                            out.writeLong(item.stock());
                            out.writeLong(item.price());
                        }
                    });
                    offset = end;
                } while (offset < items.size());
            });
        });
    }

    private void buy(Player player, BuyRequest request) {
        UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String result;
            boolean success;
            try {
                NpcMarketApi.Purchase purchase = markets.purchase(
                        playerId, request.shopId(), request.itemKey(), request.quantity());
                success = true;
                result = "Compra confirmada por " + purchase.totalPriceAc()
                        + " AC. Reclama tu entrega con /tienda reclamar.";
            } catch (Exception ex) {
                success = false;
                result = "Compra cancelada: " + safeMessage(ex);
            }
            final boolean ok = success;
            final String message = result;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                sendResult(player, ok, message);
                if (ok) sendBalance(player);
            });
        });
    }

    private void sendResult(Player player, boolean success, String message) {
        if (!player.isOnline()) return;
        send(player, MARKET_RESULT, out -> {
            out.writeByte(PROTOCOL);
            out.writeBoolean(success);
            out.writeUTF(message.length() > 240 ? message.substring(0, 240) : message);
        });
    }

    private static boolean validEmptyRequest(byte[] message) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            return in.readUnsignedByte() == PROTOCOL && in.available() == 0;
        } catch (IOException ex) { return false; }
    }

    private static String readShopRequest(byte[] message) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readUnsignedByte() != PROTOCOL) return null;
            String shopId = in.readUTF();
            if (in.available() != 0 || !shopId.matches("[a-z0-9_.:-]{2,96}")) return null;
            return shopId;
        } catch (IOException ex) { return null; }
    }

    private static BuyRequest readBuyRequest(byte[] message) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readUnsignedByte() != PROTOCOL) return null;
            String shopId = in.readUTF();
            String itemKey = in.readUTF();
            long quantity = in.readLong();
            if (in.available() != 0 || !shopId.matches("[a-z0-9_.:-]{2,96}")
                    || !itemKey.matches("[A-Z0-9_]{1,64}") || quantity < 1 || quantity > 16) return null;
            return new BuyRequest(shopId, itemKey, quantity);
        } catch (IOException ex) { return null; }
    }

    private void send(Player player, String channel, Writer writer) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            writer.write(out);
            out.flush();
            byte[] data = bytes.toByteArray();
            if (data.length <= MAX_MESSAGE && player.isOnline()) player.sendPluginMessage(
                    plugin, channel, data);
        } catch (IOException ex) {
            // The message is discarded; no economic operation is rolled back here.
        }
    }

    private static String safeMessage(Exception ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) return "Error económico.";
        return message.length() > 180 ? message.substring(0, 180) : message;
    }

    private record CatalogItem(String key, long stock, long price) { }
    private record BuyRequest(String shopId, String itemKey, long quantity) { }
    @FunctionalInterface private interface Writer { void write(DataOutputStream out) throws IOException; }
}

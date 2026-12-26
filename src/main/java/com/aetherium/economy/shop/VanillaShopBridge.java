package com.aetherium.economy.shop;

import com.aetherium.economy.AetheriumEconomyPlugin;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

/** Fabric bridge for the global vanilla shop. Purchases and delivery receipts remain server-authoritative. */
public final class VanillaShopBridge implements PluginMessageListener {
    public static final String BUY = "aetherium:market_buy";
    public static final String CATALOG = "aetherium:market_catalog";
    public static final String RESULT = "aetherium:market_result";
    public static final String SHOP_ID = "aetherium:vanilla";
    private static final int PROTOCOL = 1;
    private static final int BATCH = 54;
    private static final long INFINITE_STOCK = Long.MAX_VALUE;
    private static final UUID TREASURY = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final AetheriumEconomyPlugin plugin;
    private final NpcMarketApi market;
    private volatile boolean seeded;
    private volatile java.util.Map<String, Long> approvedPrices = java.util.Map.of();

    public VanillaShopBridge(AetheriumEconomyPlugin plugin, NpcMarketApi market) {
        this.plugin = plugin;
        this.market = market;
    }

    public void register() {
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, BUY, this);
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, CATALOG);
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, RESULT);
        try {
            market.registerShop(SHOP_ID, TREASURY, "aetherium-vanilla-shop", 3L, INFINITE_STOCK);
            approvedPrices = new VanillaShopPriceCatalog(plugin, market).loadAndApply();
            // CONTROL's visual shop reads NpcMarketApi directly. Seed the vanilla catalog on startup,
            // not only after someone has opened the Paper inventory GUI with /tienda.
            Bukkit.getScheduler().runTaskAsynchronously(plugin, this::seedCatalog);
        } catch (Exception ex) {
            plugin.getLogger().severe("No se pudo registrar el Shop vanilla: " + ex.getMessage());
        }
    }

    public void unregister() {
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(plugin, BUY, this);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, CATALOG);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, RESULT);
    }

    private void seedCatalog() {
        if (seeded) return;
        synchronized (this) {
            if (seeded) return;
            try {
                var existing = market.stockSnapshot(SHOP_ID);
                for (Material material : materials()) {
                    if (!existing.containsKey(material.name())) {
                        plugin.shopStock().setStock(SHOP_ID, material.name(), INFINITE_STOCK);
                    }
                }
                seeded = true;
                plugin.getLogger().info("Catálogo vanilla disponible para CONTROL: " + materials().size() + " materiales.");
            } catch (Exception ex) {
                plugin.getLogger().warning("No se pudo preparar el catálogo vanilla: " + ex.getMessage());
            }
        }
    }

    public void open(Player player) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                seedCatalog();
                List<Material> all = materials();
                for (int start = 0; start < all.size(); start += BATCH) {
                    List<Material> batch = all.subList(start, Math.min(all.size(), start + BATCH));
                    byte[] packet = catalogPacket(batch);
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) player.sendPluginMessage(plugin, CATALOG, packet);
                    });
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("No se pudo abrir el catálogo vanilla: " + ex.getMessage());
                sendResult(player, false, "No se pudo cargar el catálogo. Inténtalo de nuevo.");
            }
        });
    }

    @Override public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!BUY.equals(channel) || message == null || message.length > 512) return;
        final String shop;
        final String item;
        final long quantity;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readUnsignedByte() != PROTOCOL) throw new IOException("Protocolo incompatible.");
            shop = in.readUTF();
            item = in.readUTF();
            quantity = in.readLong();
            if (in.available() != 0 || !SHOP_ID.equals(shop) || quantity < 1 || quantity > 16)
                throw new IOException("Solicitud de compra inválida.");
        } catch (IOException ex) {
            sendResult(player, false, "Solicitud de compra inválida.");
            return;
        }
        Material material = Material.matchMaterial(item);
        if (material == null || !material.isItem() || material.isAir() || material.isLegacy()
                || isAdminOnly(material) || isCreativeOnly(material)) {
            sendResult(player, false, "Ese material no está disponible en el Shop.");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var receipt = market.purchase(player.getUniqueId(), SHOP_ID, material.name(), quantity);
                sendResult(player, true, "Compra confirmada: " + quantity + "x " + material.name()
                        + " · " + receipt.totalPriceAc() + " AC. Usa /tienda reclamar para recibirla.");
            } catch (Exception ex) {
                String reason = ex.getMessage() == null ? "No se pudo completar la compra." : ex.getMessage();
                sendResult(player, false, reason);
            }
        });
    }

    private void sendResult(Player player, boolean success, String message) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(PROTOCOL);
            out.writeBoolean(success);
            out.writeUTF(message.length() > 240 ? message.substring(0, 240) : message);
            out.flush();
            byte[] packet = bytes.toByteArray();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) player.sendPluginMessage(plugin, RESULT, packet);
            });
        } catch (IOException ignored) { }
    }

    private byte[] catalogPacket(List<Material> materials) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(PROTOCOL);
        out.writeUTF(SHOP_ID);
        out.writeUTF("Shop general de AETHERIUM");
        out.writeByte(materials.size());
        for (Material material : materials) {
            out.writeUTF(material.name());
            out.writeLong(INFINITE_STOCK);
            out.writeLong(approvedPrices.getOrDefault(material.name(), 3L));
        }
        out.flush();
        return bytes.toByteArray();
    }

    private static boolean isAdminOnly(Material material) {
        return switch (material) {
            case BARRIER, COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, REPEATING_COMMAND_BLOCK,
                    STRUCTURE_BLOCK, JIGSAW, STRUCTURE_VOID, LIGHT, DEBUG_STICK,
                    SPAWNER, END_PORTAL_FRAME, BEDROCK, REINFORCED_DEEPSLATE,
                    KNOWLEDGE_BOOK, COMMAND_BLOCK_MINECART -> true;
            default -> false;
        };
    }

    /** Items obtainable only in creative mode; never sold by the Shop. Package-private for tests. */
    static boolean isCreativeOnly(Material material) {
        String n = material.name();
        if (n.endsWith("_SPAWN_EGG") || n.startsWith("INFESTED_")) return true;
        return switch (n) {
            case "DRAGON_EGG", "BUDDING_AMETHYST", "TRIAL_SPAWNER", "VAULT", "TRIAL_KEY",
                    "OMINOUS_TRIAL_KEY", "FROGSPAWN", "PETRIFIED_OAK_SLAB",
                    "SUSPICIOUS_SAND", "SUSPICIOUS_GRAVEL" -> true;
            default -> false;
        };
    }

    private static List<Material> materials() {
        List<Material> result = new ArrayList<>();
        for (Material material : Material.values()) {
            if (material.isItem() && !material.isAir() && !material.isLegacy()
                    && !isAdminOnly(material) && !isCreativeOnly(material)
                    && !material.name().startsWith("DEBUG_")
                    && !material.name().startsWith("LEGACY_")) result.add(material);
        }
        result.sort(Comparator.comparing(Material::name));
        return result;
    }
}

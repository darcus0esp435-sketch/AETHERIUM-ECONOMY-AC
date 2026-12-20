package com.aetherium.economy.shop;

import com.aetherium.economy.AetheriumEconomyPlugin;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/** Loads approved per-SKU prices. Draft catalog remains inert until activation.enabled is explicitly true. */
public final class VanillaShopPriceCatalog {
    private final AetheriumEconomyPlugin plugin;
    private final NpcMarketApi market;

    public VanillaShopPriceCatalog(AetheriumEconomyPlugin plugin, NpcMarketApi market) {
        this.plugin = plugin;
        this.market = market;
    }

    public Map<String, Long> loadAndApply() throws Exception {
        File file = new File(plugin.getDataFolder(), "vanilla-shop-prices.yml");
        if (!file.exists()) plugin.saveResource("vanilla-shop-prices.yml", false);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (!yaml.getBoolean("activation.enabled", false)) {
            plugin.getLogger().info("Catálogo de precios por SKU desactivado; se mantienen los precios actuales.");
            return Map.of();
        }
        if (!yaml.getBoolean("activation.approval_required", true)
                || !"approved".equalsIgnoreCase(yaml.getString("activation.mode", "draft"))) {
            throw new IllegalStateException("El catálogo SKU no tiene estado aprobado; no se activará.");
        }
        Map<String, Long> prices = new LinkedHashMap<>();
        for (Map<?, ?> row : yaml.getMapList("products")) {
            Object rawItem = row.get("item");
            Object rawPrice = row.get("approved_unit_price_ac");
            if (!(rawItem instanceof String item) || !(rawPrice instanceof Number number))
                throw new IllegalStateException("Cada producto aprobado requiere item y approved_unit_price_ac.");
            Material material = Material.matchMaterial(item);
            long price = number.longValue();
            if (material == null || !material.isItem() || material.isAir() || material.isLegacy()
                    || price <= 0 || price != number.doubleValue())
                throw new IllegalStateException("SKU o precio inválido en catálogo: " + item);
            if (prices.putIfAbsent(material.name(), price) != null)
                throw new IllegalStateException("SKU duplicado en catálogo: " + material.name());
        }
        if (prices.isEmpty()) throw new IllegalStateException("No se puede activar un catálogo SKU vacío.");
        for (Map.Entry<String, Long> entry : prices.entrySet())
            market.setItemBasePrice(VanillaShopBridge.SHOP_ID, entry.getKey(), entry.getValue());
        plugin.getLogger().info("Precios aprobados cargados: " + prices.size() + " SKU(s).");
        return Map.copyOf(prices);
    }
}

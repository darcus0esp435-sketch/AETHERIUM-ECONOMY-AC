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
        else upgradeInactiveDraft(file);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        // Limpia primero los precios persistidos: si el catálogo está desactivado o falla la validación,
        // nunca deben sobrevivir precios antiguos que el cliente ya no muestra.
        market.replaceItemBasePrices(VanillaShopBridge.SHOP_ID, Map.of());
        if (!yaml.getBoolean("activation.enabled", false)) {
            plugin.getLogger().info("Catálogo de precios por SKU desactivado; se mantienen los precios base actuales.");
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
            if (material == null || price <= 0 || price != number.doubleValue())
                throw new IllegalStateException("SKU o precio inválido en catálogo: " + item);
            // Los artículos creativos/administrativos se ignoran aunque aparezcan en un catálogo importado.
            if (!VanillaShopBridge.isShopEligible(material)) continue;
            if (prices.putIfAbsent(material.name(), price) != null)
                throw new IllegalStateException("SKU duplicado en catálogo: " + material.name());
        }
        if (prices.isEmpty()) throw new IllegalStateException("No se puede activar un catálogo SKU vacío.");
        market.replaceItemBasePrices(VanillaShopBridge.SHOP_ID, prices);
        plugin.getLogger().info("Precios aprobados cargados: " + prices.size() + " SKU(s).");
        return Map.copyOf(prices);
    }

    /**
     * saveResource(..., false) never overwrites, so servers keep an old draft forever. If the on-disk file is an
     * inactive draft with an older catalog_revision, back it up and replace it with the bundled one. Files that are
     * active/approved (i.e. possibly edited by an admin) are never touched.
     */
    private void upgradeInactiveDraft(File file) {
        try {
            YamlConfiguration disk = YamlConfiguration.loadConfiguration(file);
            if (disk.getBoolean("activation.enabled", false)) return;
            int diskRev = disk.getInt("catalog_revision", 0);
            int bundledRev;
            try (var in = plugin.getResource("vanilla-shop-prices.yml")) {
                if (in == null) return;
                bundledRev = YamlConfiguration.loadConfiguration(
                        new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))
                        .getInt("catalog_revision", 0);
            }
            if (bundledRev <= diskRev) return;
            File bak = new File(file.getParentFile(), "vanilla-shop-prices.yml.rev" + diskRev + ".bak");
            java.nio.file.Files.copy(file.toPath(), bak.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            plugin.saveResource("vanilla-shop-prices.yml", true);
            plugin.getLogger().info("Catálogo de precios actualizado a revisión " + bundledRev
                    + " (copia anterior: " + bak.getName() + ").");
        } catch (Exception ex) {
            plugin.getLogger().warning("No se pudo actualizar el borrador del catálogo: " + ex.getMessage());
        }
    }
}

package com.aetherium.economy.shop;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Offline tests deliberately avoid org.bukkit.Material: its registry requires a live Bukkit server.
 * Full registry coverage is enumerated by the running Paper server through Material.values().
 */
class FullPriceCatalogDraftTest {
    @SuppressWarnings("unchecked")
    @Test void legacyPriceRowsHaveUniqueNamesAndPositivePrices() throws Exception {
        Map<String, Object> yaml;
        try (InputStream in = new FileInputStream(new File("src/main/resources/vanilla-shop-prices.yml"))) {
            yaml = new Yaml().load(in);
        }
        List<Map<String, Object>> products = (List<Map<String, Object>>) yaml.get("products");
        assertTrue(products.size() > 1000, "expected the retained legacy price anchors");
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> row : products) {
            String item = (String) row.get("item");
            assertTrue(item != null && item.matches("[A-Z0-9_]+"), "invalid SKU syntax: " + item);
            assertTrue(seen.add(item), "duplicate SKU: " + item);
            Object price = row.get("approved_unit_price_ac");
            assertTrue(price instanceof Integer && (Integer) price > 0, "invalid price for " + item);
        }
    }

    @Test void everyNameReceivesAValidCategoryAndPositiveFallbackPrice() {
        List<String> representativeMaterials = List.of(
                "STONE", "OAK_PLANKS", "DIAMOND", "NETHERITE_INGOT", "IRON_SWORD",
                "DIAMOND_CHESTPLATE", "BOW", "MACE", "TORCH", "REDSTONE", "REPEATER",
                "GOLDEN_APPLE", "BAKED_POTATO", "WHEAT_SEEDS", "PINK_PETALS",
                "TROPICAL_FISH", "PRISMARINE_SHARD", "BLAZE_ROD", "END_STONE",
                "MANGROVE_PROPAGULE", "CRAFTER", "HEAVY_CORE", "PALE_OAK_PLANKS");
        Set<String> categories = Set.of("building", "combat", "tools", "food", "nature", "redstone",
                "transport", "brewing", "decoration", "minerals", "utility", "farming",
                "aquatic", "nether", "end", "misc");
        for (String name : representativeMaterials) {
            assertTrue(categories.contains(VanillaShopCatalogPolicy.categoryForName(name)),
                    "unmapped category: " + name);
            assertTrue(VanillaShopCatalogPolicy.defaultPriceForName(name) > 0,
                    "missing fallback price: " + name);
        }
    }

    @Test void eligibilityExcludesAdministrativeAndCreativeItemsWithoutBukkitInitialization() {
        assertFalse(VanillaShopBridge.isShopEligibleName("COMMAND_BLOCK", true, false, false));
        assertFalse(VanillaShopBridge.isShopEligibleName("ZOMBIE_SPAWN_EGG", true, false, false));
        assertFalse(VanillaShopBridge.isShopEligibleName("AIR", true, true, false));
        assertFalse(VanillaShopBridge.isShopEligibleName("STONE", false, false, false));
        assertTrue(VanillaShopBridge.isShopEligibleName("PALE_OAK_PLANKS", true, false, false));
    }

    @Test void explicitApprovedPriceOverridesDynamicFallback() {
        assertEquals(777L, VanillaShopCatalogPolicy.priceForName("DIAMOND", Map.of("DIAMOND", 777L)));
        assertTrue(VanillaShopCatalogPolicy.priceForName("DIAMOND", Map.of()) > 0);
    }
}

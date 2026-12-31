package com.aetherium.economy.shop;

import org.bukkit.Material;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class FullPriceCatalogDraftTest {
    @SuppressWarnings("unchecked")
    @Test void existingPriceRowsRemainValidAndUniqueOnTargetPaper() throws Exception {
        Map<String, Object> yaml;
        try (InputStream in = new FileInputStream(new File("src/main/resources/vanilla-shop-prices.yml"))) {
            yaml = new Yaml().load(in);
        }
        List<Map<String, Object>> products = (List<Map<String, Object>>) yaml.get("products");
        assertTrue(products.size() > 1000, "expected the retained legacy price anchors");
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> row : products) {
            String item = (String) row.get("item");
            Material material = Material.valueOf(item);
            assertTrue(seen.add(material.name()), "duplicate SKU: " + item);
            Object price = row.get("approved_unit_price_ac");
            assertTrue(price instanceof Integer && (Integer) price > 0, "invalid price for " + item);
        }
    }

    @Test void everySurvivalObtainablePaperMaterialHasCategoryAndPositivePrice() {
        int eligible = 0;
        for (Material material : Material.values()) {
            if (!VanillaShopBridge.isShopEligible(material)) continue;
            eligible++;
            String category = VanillaShopCatalogPolicy.categoryForName(material.name());
            assertTrue(Set.of("building", "combat", "tools", "food", "nature", "redstone",
                    "transport", "brewing", "decoration", "minerals", "utility", "farming",
                    "aquatic", "nether", "end", "misc").contains(category),
                    "unmapped category: " + material.name());
            assertTrue(VanillaShopCatalogPolicy.defaultPriceForName(material.name()) > 0,
                    "missing fallback price: " + material.name());
        }
        assertTrue(eligible > 1000, "Paper 26.4.1 material registry unexpectedly incomplete: " + eligible);
    }

    @Test void explicitApprovedPriceOverridesDynamicFallback() {
        assertEquals(777L, VanillaShopCatalogPolicy.priceFor(Material.DIAMOND, Map.of("DIAMOND", 777L)));
        assertTrue(VanillaShopCatalogPolicy.priceFor(Material.DIAMOND, Map.of()) > 0);
    }
}

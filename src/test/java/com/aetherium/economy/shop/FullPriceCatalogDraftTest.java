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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El borrador completo de precios debe ser válido contra los Material reales de Paper 1.21.4 y seguir inactivo. */
class FullPriceCatalogDraftTest {
    @SuppressWarnings("unchecked")
    @Test void draftIsValidAndInactive() throws Exception {
        Map<String, Object> yaml;
        try (InputStream in = new FileInputStream(new File("config/catalogs/vanilla-shop-prices.full-draft.yml"))) {
            yaml = new Yaml().load(in);
        }
        Map<String, Object> activation = (Map<String, Object>) yaml.get("activation");
        assertEquals(Boolean.FALSE, activation.get("enabled"), "el borrador no debe estar activo");
        assertEquals("draft", activation.get("mode"));
        List<Map<String, Object>> products = (List<Map<String, Object>>) yaml.get("products");
        assertTrue(products.size() > 1300, "se esperaban todos los ítems de 1.21.4, hay " + products.size());
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> row : products) {
            String item = (String) row.get("item");
            Material material = Material.valueOf(item);                     // falla si el nombre no existe en Paper
            assertFalse(item.startsWith("LEGACY_"), item);
            assertTrue(seen.add(material.name()), "SKU duplicado: " + item);
            Object price = row.get("proposed_unit_price_ac");
            assertTrue(price instanceof Integer && (Integer) price > 0, "precio inválido en " + item);
            assertTrue(row.containsKey("approved_unit_price_ac") == false, "el borrador no debe traer precios aprobados: " + item);
        }
    }
}

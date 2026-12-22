package com.aetherium.economy.shop;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaShopBridgeTest {
    @Test void shopEligibilityExcludesCreativeAndAdministrativeItems() {
        assertFalse(VanillaShopBridge.isShopEligible(Material.DRAGON_EGG));
        assertFalse(VanillaShopBridge.isShopEligible(Material.CREEPER_SPAWN_EGG));
        assertFalse(VanillaShopBridge.isShopEligible(Material.INFESTED_STONE));
        assertFalse(VanillaShopBridge.isShopEligible(Material.SPAWNER));
        assertFalse(VanillaShopBridge.isShopEligible(Material.BEDROCK));
    }

    @Test void shopEligibilityKeepsSurvivalObtainableItems() {
        assertTrue(VanillaShopBridge.isShopEligible(Material.DIAMOND));
        assertTrue(VanillaShopBridge.isShopEligible(Material.NETHERITE_INGOT));
        assertTrue(VanillaShopBridge.isShopEligible(Material.OAK_PLANKS));
    }
}

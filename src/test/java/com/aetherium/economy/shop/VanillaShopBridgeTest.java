package com.aetherium.economy.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaShopBridgeTest {
    private static boolean eligible(String name) {
        return VanillaShopBridge.isShopEligibleName(name, true, false, false);
    }

    @Test void shopEligibilityExcludesCreativeAndAdministrativeItems() {
        assertFalse(eligible("DRAGON_EGG"));
        assertFalse(eligible("CREEPER_SPAWN_EGG"));
        assertFalse(eligible("INFESTED_STONE"));
        assertFalse(eligible("SPAWNER"));
        assertFalse(eligible("BEDROCK"));
        assertFalse(eligible("COMMAND_BLOCK"));
    }

    @Test void shopEligibilityKeepsSurvivalObtainableItems() {
        assertTrue(eligible("DIAMOND"));
        assertTrue(eligible("NETHERITE_INGOT"));
        assertTrue(eligible("OAK_PLANKS"));
    }

    @Test void shopEligibilityRejectsNonItemsAndInvalidNames() {
        assertFalse(VanillaShopBridge.isShopEligibleName("DIAMOND", false, false, false));
        assertFalse(VanillaShopBridge.isShopEligibleName("AIR", true, true, false));
        assertFalse(VanillaShopBridge.isShopEligibleName("LEGACY_STONE", true, false, true));
        assertFalse(VanillaShopBridge.isShopEligibleName(null, true, false, false));
    }
}

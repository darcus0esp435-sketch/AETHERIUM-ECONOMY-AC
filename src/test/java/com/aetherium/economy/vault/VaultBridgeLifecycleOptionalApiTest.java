package com.aetherium.economy.vault;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Guards the optional-dependency contract: the lifecycle listener must load without either Vault API installed. */
class VaultBridgeLifecycleOptionalApiTest {
    @Test
    void lifecycleLoadsWhenVaultAndVaultUnlockedAreAbsent() {
        ClassLoader loader = getClass().getClassLoader();

        assertDoesNotThrow(() -> Class.forName(
                "com.aetherium.economy.vault.VaultBridgeLifecycle", true, loader));

        assertThrows(ClassNotFoundException.class, () -> Class.forName(
                "net.milkbowl.vault.economy.Economy", false, loader));
        assertThrows(ClassNotFoundException.class, () -> Class.forName(
                "net.milkbowl.vault2.economy.Economy", false, loader));
    }
}

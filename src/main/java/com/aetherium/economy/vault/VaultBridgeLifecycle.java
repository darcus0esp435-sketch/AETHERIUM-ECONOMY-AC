package com.aetherium.economy.vault;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.service.EconomyService;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Lifecycle-safe Vault bridge. The classic API is always exposed when available;
 * the VaultUnlocked 2.x provider is loaded only when its API is present at runtime.
 */
public final class VaultBridgeLifecycle implements Listener {
    private final JavaPlugin owner;
    private final EconomyService economy;
    private final AdminEconomyService admin;
    private final String currencyCode;
    private VaultEconomyProvider legacyProvider;
    private Object vault2Provider;
    private Class<?> vault2EconomyType;

    public VaultBridgeLifecycle(JavaPlugin owner, EconomyService economy,
                                AdminEconomyService admin, String currencyCode) {
        this.owner = owner;
        this.economy = economy;
        this.admin = admin;
        this.currencyCode = currencyCode;
    }

    public void register() {
        Bukkit.getPluginManager().registerEvents(this, owner);
        tryRegister();
    }

    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        if (isVault(event.getPlugin())) tryRegister();
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (isVault(event.getPlugin())) {
            unregisterProviders();
            owner.getLogger().warning("Vault/VaultUnlocked se deshabilitó; los puentes económicos quedaron desconectados sin detener Economy.");
        }
    }

    public void unregister() {
        unregisterProviders();
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void tryRegister() {
        Plugin vault = Bukkit.getPluginManager().getPlugin("Vault");
        if (vault == null) vault = Bukkit.getPluginManager().getPlugin("VaultUnlocked");
        if (vault == null || !vault.isEnabled() || !owner.isEnabled()) return;

        if (legacyProvider == null) {
            legacyProvider = new VaultEconomyProvider(owner, economy, admin, currencyCode);
            Bukkit.getServicesManager().register(Economy.class, legacyProvider, owner, ServicePriority.High);
            owner.getLogger().info("Vault bridge conectado: API clásica Vault 1.x disponible.");
        }

        if (vault2Provider == null) {
            try {
                Class<?> apiType = Class.forName("net.milkbowl.vault2.economy.Economy", true,
                        vault.getClass().getClassLoader());
                Vault2EconomyProvider modernProvider =
                        new Vault2EconomyProvider(owner, economy, admin, currencyCode);
                if (!apiType.isInstance(modernProvider)) {
                    throw new LinkageError("VaultUnlocked API fue cargada desde un classloader incompatible.");
                }
                Bukkit.getServicesManager().register((Class) apiType, modernProvider, owner, ServicePriority.High);
                vault2EconomyType = apiType;
                vault2Provider = modernProvider;
                owner.getLogger().info("VaultUnlocked bridge conectado: API nativa 2.x (moneda AC).");
            } catch (ClassNotFoundException | LinkageError ex) {
                owner.getLogger().info("API VaultUnlocked 2.x no disponible; se mantiene compatibilidad Vault clásica: " + ex.getMessage());
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void unregisterProviders() {
        if (legacyProvider != null) {
            Bukkit.getServicesManager().unregister(Economy.class, legacyProvider);
            legacyProvider = null;
        }
        if (vault2Provider != null && vault2EconomyType != null) {
            Bukkit.getServicesManager().unregister((Class) vault2EconomyType, vault2Provider);
            vault2Provider = null;
            vault2EconomyType = null;
        }
    }

    private static boolean isVault(Plugin plugin) {
        if (plugin == null) return false;
        String name = plugin.getName();
        return "Vault".equalsIgnoreCase(name) || "VaultUnlocked".equalsIgnoreCase(name);
    }
}

package com.aetherium.economy.vault;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.service.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Optional, lifecycle-safe Vault bridge. No Vault API type is linked from this class:
 * provider implementations are loaded reflectively only after the corresponding
 * Vault API is discovered from the enabled Vault plugin classloader.
 */
public final class VaultBridgeLifecycle implements Listener {
    private final JavaPlugin owner;
    private final EconomyService economy;
    private final AdminEconomyService admin;
    private final String currencyCode;

    private Object legacyProvider;
    private Class<?> legacyEconomyType;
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
            try {
                Class<?> apiType = Class.forName("net.milkbowl.vault.economy.Economy", true,
                        vault.getClass().getClassLoader());
                Object provider = instantiateProvider(
                        "com.aetherium.economy.vault.VaultEconomyProvider", apiType);
                Bukkit.getServicesManager().register((Class) apiType, provider, owner, ServicePriority.High);
                legacyEconomyType = apiType;
                legacyProvider = provider;
                owner.getLogger().info("Vault bridge conectado: API clásica Vault 1.x disponible.");
            } catch (ReflectiveOperationException | LinkageError ex) {
                owner.getLogger().info("API clásica Vault no disponible; Economy sigue operativa: " + ex.getMessage());
            }
        }

        if (vault2Provider == null) {
            try {
                Class<?> apiType = Class.forName("net.milkbowl.vault2.economy.Economy", true,
                        vault.getClass().getClassLoader());
                Object provider = instantiateProvider(
                        "com.aetherium.economy.vault.Vault2EconomyProvider", apiType);
                Bukkit.getServicesManager().register((Class) apiType, provider, owner, ServicePriority.High);
                vault2EconomyType = apiType;
                vault2Provider = provider;
                owner.getLogger().info("VaultUnlocked bridge conectado: API nativa 2.x (moneda AC).");
            } catch (ReflectiveOperationException | LinkageError ex) {
                owner.getLogger().info("API VaultUnlocked 2.x no disponible; se mantiene cualquier puente clásico compatible: " + ex.getMessage());
            }
        }
    }

    private Object instantiateProvider(String providerClassName, Class<?> apiType)
            throws ReflectiveOperationException {
        Class<?> providerType = Class.forName(providerClassName, true, owner.getClass().getClassLoader());
        Object provider = providerType.getConstructor(JavaPlugin.class, EconomyService.class,
                AdminEconomyService.class, String.class)
                .newInstance(owner, economy, admin, currencyCode);
        if (!apiType.isInstance(provider)) {
            throw new LinkageError("La API Vault y el proveedor AETHERIUM usan classloaders incompatibles: "
                    + apiType.getName());
        }
        return provider;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void unregisterProviders() {
        if (legacyProvider != null && legacyEconomyType != null) {
            Bukkit.getServicesManager().unregister((Class) legacyEconomyType, legacyProvider);
            legacyProvider = null;
            legacyEconomyType = null;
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

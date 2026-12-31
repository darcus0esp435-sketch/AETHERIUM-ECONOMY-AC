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
 * Lifecycle-safe Vault/VaultUnlocked provider registration.
 *
 * Compatibility is discovered from Bukkit's plugin/service registries. No Vault version
 * string is pinned: VaultUnlocked exposes the legacy Vault Economy API used by consumers
 * compiled against VaultAPI 1.x.
 */
public final class VaultBridgeLifecycle implements Listener {
    private final JavaPlugin owner;
    private final EconomyService economy;
    private final AdminEconomyService admin;
    private final String currencyCode;
    private VaultEconomyProvider provider;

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
        if (isVault(event.getPlugin())) {
            tryRegister();
        }
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (isVault(event.getPlugin())) {
            unregisterProvider();
            owner.getLogger().warning("Vault/VaultUnlocked se deshabilitó; el proveedor AC quedó desconectado sin detener Economy.");
        }
    }

    public void unregister() {
        unregisterProvider();
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    private void tryRegister() {
        Plugin vault = Bukkit.getPluginManager().getPlugin("Vault");
        if (vault == null || !vault.isEnabled() || provider != null || !owner.isEnabled()) {
            return;
        }

        provider = new VaultEconomyProvider(owner, economy, admin, currencyCode);
        Bukkit.getServicesManager().register(Economy.class, provider, owner, ServicePriority.High);
        owner.getLogger().info("Vault bridge conectado: proveedor AETHERIUM AC registrado (API clásica compatible con VaultUnlocked).");
    }

    private void unregisterProvider() {
        if (provider == null) return;
        Bukkit.getServicesManager().unregister(Economy.class, provider);
        provider = null;
    }

    private static boolean isVault(Plugin plugin) {
        return plugin != null && "Vault".equalsIgnoreCase(plugin.getName());
    }
}

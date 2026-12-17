package com.aetherium.economy;

import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.sql.SQLException;
import java.util.UUID;

public final class AetheriumEconomyPlugin extends JavaPlugin {
    private SqliteStorage storage;
    private EconomyService economy;

    @Override public void onEnable() {
        saveDefaultConfig();
        long maxBalance = getConfig().getLong("limits.max-balance", 9_000_000_000_000_000_000L);
        if (maxBalance <= 0) { getLogger().severe("limits.max-balance debe ser positivo."); getServer().getPluginManager().disablePlugin(this); return; }
        File database = new File(getDataFolder(), getConfig().getString("storage.sqlite-file", "economy.db"));
        storage = new SqliteStorage(database);
        try { storage.initialize(); }
        catch (SQLException exception) { getLogger().severe("No se pudo inicializar SQLite: " + exception.getMessage()); getServer().getPluginManager().disablePlugin(this); return; }
        economy = new EconomyService(storage, maxBalance);
        getLogger().info("AETHERIUM Economy 0.1.0 habilitado. Moneda: AC.");
    }

    @Override public void onDisable() { getLogger().info("AETHERIUM Economy detenido."); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("saldo")) {
            if (!(sender instanceof Player player)) { sender.sendMessage("Este comando es solo para jugadores."); return true; }
            UUID id = player.getUniqueId();
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    economy.ensureAccount(id, getConfig().getLong("limits.starting-balance", 0));
                    long balance = economy.getBalance(id);
                    Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§6AETHERIUM §8» §fTu saldo: §e" + balance + " AC"));
                } catch (Exception exception) {
                    getLogger().warning("Error consultando saldo de " + id + ": " + exception.getMessage());
                    Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§cNo se pudo consultar tu saldo. Inténtalo nuevamente."));
                }
            });
            return true;
        }
        if (command.getName().equalsIgnoreCase("economia")) {
            if (!sender.hasPermission("aetherium.economy.admin")) { sender.sendMessage("§cNo tienes permiso."); return true; }
            if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
                reloadConfig(); sender.sendMessage("§aConfiguración de AETHERIUM Economy recargada."); return true;
            }
            sender.sendMessage("§6AETHERIUM Economy §7v0.1.0 §8| §fMoneda: AC §8| §fAlmacenamiento: SQLite");
            sender.sendMessage("§7Uso: /economia info | /economia reload");
            return true;
        }
        return false;
    }
}

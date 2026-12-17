package com.aetherium.economy;

import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import com.aetherium.economy.shop.ShopPricingService;
import com.aetherium.economy.shop.ShopStockService;
import com.aetherium.economy.shop.NpcShopQuoteService;
import org.bukkit.Bukkit;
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
    private ShopStockService shopStock;
    private final ShopPricingService shopPricing = new ShopPricingService();
    private NpcShopQuoteService npcShopQuotes;

    @Override public void onEnable() {
        saveDefaultConfig();
        long maxBalance = getConfig().getLong("limits.max-balance", 9_000_000_000_000_000_000L);
        if (maxBalance <= 0) { getLogger().severe("limits.max-balance debe ser positivo."); getServer().getPluginManager().disablePlugin(this); return; }
        File database = new File(getDataFolder(), getConfig().getString("storage.sqlite-file", "economy.db"));
        storage = new SqliteStorage(database);
        try { storage.initialize(); shopStock = new ShopStockService(storage); shopStock.initialize(); }
        catch (SQLException exception) { getLogger().severe("No se pudo inicializar SQLite/stock: " + exception.getMessage()); getServer().getPluginManager().disablePlugin(this); return; }
        economy = new EconomyService(storage, maxBalance);
        npcShopQuotes = new NpcShopQuoteService(shopStock, shopPricing,
                getConfig().getDouble("shops.min-price-multiplier", 0.50),
                getConfig().getDouble("shops.max-price-multiplier", 2.50));
        getLogger().info("AETHERIUM Economy 0.4.1 habilitado. Moneda: AC.");
    }
    @Override public void onDisable() { getLogger().info("AETHERIUM Economy detenido."); }
    public EconomyService economy() { return economy; }
    public ShopStockService shopStock() { return shopStock; }
    public ShopPricingService shopPricing() { return shopPricing; }
    public NpcShopQuoteService npcShopQuotes() { return npcShopQuotes; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("saldo")) {
            if (!(sender instanceof Player player)) { sender.sendMessage("Este comando es solo para jugadores."); return true; }
            UUID id = player.getUniqueId();
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try { economy.ensureAccount(id, getConfig().getLong("limits.starting-balance", 0)); long balance = economy.getBalance(id);
                    Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§6AETHERIUM §8» §fTu saldo: §e" + balance + " AC"));
                } catch (Exception exception) { getLogger().warning("Error consultando saldo de " + id + ": " + exception.getMessage()); Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§cNo se pudo consultar tu saldo. Inténtalo nuevamente.")); }
            }); return true;
        }
        if (command.getName().equalsIgnoreCase("pagar")) {
            if (!(sender instanceof Player source)) { sender.sendMessage("Este comando es solo para jugadores."); return true; }
            if (args.length != 2) { sender.sendMessage("§cUso: /pagar <jugador> <cantidad_AC>"); return true; }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) { sender.sendMessage("§cEl destinatario debe estar conectado."); return true; }
            final long amount;
            try { amount = Long.parseLong(args[1]); } catch (NumberFormatException ex) { sender.sendMessage("§cCantidad inválida."); return true; }
            if (amount <= 0 || source.getUniqueId().equals(target.getUniqueId())) { sender.sendMessage("§cCantidad inválida o destinatario igual al emisor."); return true; }
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try { economy.ensureAccount(source.getUniqueId(), getConfig().getLong("limits.starting-balance", 0)); economy.ensureAccount(target.getUniqueId(), getConfig().getLong("limits.starting-balance", 0)); economy.transfer(source.getUniqueId(), target.getUniqueId(), amount, "player-transfer");
                    Bukkit.getScheduler().runTask(this, () -> { source.sendMessage("§aEnviaste §e" + amount + " AC §aa §f" + target.getName() + "§a."); target.sendMessage("§aRecibiste §e" + amount + " AC §ade §f" + source.getName() + "§a."); });
                } catch (Exception ex) { String message = ex.getMessage() == null ? "Error económico." : ex.getMessage(); Bukkit.getScheduler().runTask(this, () -> source.sendMessage("§cTransferencia cancelada: " + message)); }
            }); return true;
        }
        if (command.getName().equalsIgnoreCase("historial")) {
            if (!(sender instanceof Player player)) { sender.sendMessage("Este comando es solo para jugadores."); return true; }
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> { try { var records = economy.getRecentTransactions(player.getUniqueId(), 10);
                Bukkit.getScheduler().runTask(this, () -> { player.sendMessage("§6§lAETHERIUM §8» §fÚltimos movimientos:"); if (records.isEmpty()) { player.sendMessage("§7Todavía no tienes movimientos registrados."); return; }
                    for (var tx : records) { boolean sent = player.getUniqueId().equals(tx.source()); player.sendMessage((sent ? "§cEnviado" : "§aRecibido") + " §e" + tx.amount() + " AC §8· §7" + tx.reason() + " §8· §f#" + tx.id()); } });
            } catch (Exception ex) { Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§cNo se pudo consultar el historial.")); } }); return true;
        }
        if (command.getName().equalsIgnoreCase("tienda")) {
            if (!sender.hasPermission("aetherium.economy.admin")) { sender.sendMessage("§cNo tienes permiso."); return true; }
            if (args.length == 4 && args[0].equalsIgnoreCase("stock")) {
                try { long quantity=Long.parseLong(args[3]); Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                    try { shopStock.setStock(args[1],args[2].toUpperCase(java.util.Locale.ROOT),quantity); Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§aStock guardado.")); }
                    catch(Exception ex){ Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§cNo se pudo guardar stock: "+ex.getMessage())); }
                }); } catch(NumberFormatException ex){sender.sendMessage("§cCantidad inválida.");} return true;
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("ver")) {
                Bukkit.getScheduler().runTaskAsynchronously(this,()->{try{var stock=shopStock.get(args[1],args[2].toUpperCase(java.util.Locale.ROOT)); Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§6Stock §e"+stock.shopId()+"/"+stock.itemKey()+"§7: §f"+stock.quantity()));}catch(Exception ex){Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§cError consultando stock."));}});return true;
            }
            if (args.length != 6 || !args[0].equalsIgnoreCase("precio")) { sender.sendMessage("§eUso: /tienda precio <base_AC> <stock> <stock_objetivo> <demanda> <oferta> | stock <tienda> <MATERIAL> <cantidad> | ver <tienda> <MATERIAL>"); return true; }
            try { long base=Long.parseLong(args[1]),stock=Long.parseLong(args[2]),target=Long.parseLong(args[3]),demand=Long.parseLong(args[4]),supply=Long.parseLong(args[5]);
                var market=new ShopPricingService.MarketSnapshot(base,stock,target,demand,supply,getConfig().getDouble("shops.min-price-multiplier",0.50),getConfig().getDouble("shops.max-price-multiplier",2.50));
                sender.sendMessage("§6AETHERIUM Mercado §8» §fPrecio calculado: §e"+shopPricing.calculatePrice(market)+" AC");
            } catch(IllegalArgumentException ex){sender.sendMessage("§cDatos de mercado inválidos: "+ex.getMessage());} return true;
        }
        if (command.getName().equalsIgnoreCase("economia")) {
            if (!sender.hasPermission("aetherium.economy.admin")) { sender.sendMessage("§cNo tienes permiso."); return true; }
            if(args.length==1 && args[0].equalsIgnoreCase("reload")){reloadConfig();sender.sendMessage("§aConfiguración recargada.");return true;}
            sender.sendMessage("§6AETHERIUM Economy §7v0.4.1 §8| §fAC · SQLite + stock persistente"); sender.sendMessage("§7Uso: /economia info | /economia reload"); return true;
        }
        return false;
    }
}

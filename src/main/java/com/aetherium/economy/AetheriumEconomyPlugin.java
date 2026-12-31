package com.aetherium.economy;

import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.vault.VaultBridgeLifecycle;
import com.aetherium.economy.bridge.VisualsEconomyBridge;
import org.bukkit.plugin.ServicePriority;
import com.aetherium.economy.storage.SqliteStorage;
import com.aetherium.economy.shop.ShopPricingService;
import com.aetherium.economy.shop.ShopStockService;
import com.aetherium.economy.shop.NpcShopQuoteService;
import com.aetherium.economy.shop.NpcMarketApi;
import com.aetherium.economy.shop.SqliteNpcMarketService;
import com.aetherium.economy.shop.VanillaShopBridge;
import com.aetherium.economy.shop.VanillaShopGui;
import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.admin.IntegrityService;
import com.aetherium.economy.coins.CoinDenominations;
import com.aetherium.economy.coins.CoinService;
import com.aetherium.economy.coins.CoinSigner;
import com.aetherium.economy.bank.BankService;
import com.aetherium.economy.paper.BankCommands;
import com.aetherium.economy.api.EconomyApi;
import com.aetherium.economy.paper.CommandCompleter;
import com.aetherium.economy.market.PlayerMarketService;
import com.aetherium.economy.paper.MarketCommands;
import com.aetherium.economy.auction.AuctionService;
import com.aetherium.economy.paper.AuctionCommands;
import com.aetherium.economy.paper.AuctionNetworkBridge;
import com.aetherium.economy.company.CompanyService;
import com.aetherium.economy.contract.ContractService;
import com.aetherium.economy.paper.CompanyCommands;
import com.aetherium.economy.loan.LoanService;
import com.aetherium.economy.paper.LoanCommands;
import com.aetherium.economy.paper.ContractCommands;
import com.aetherium.economy.paper.CoinItems;
import com.aetherium.economy.service.EconomyApiImpl;
import com.aetherium.economy.paper.CoinProtectionListener;
import com.aetherium.economy.paper.CoinSecretStore;
import com.aetherium.economy.paper.ExtendedCommands;
import com.aetherium.economy.service.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import java.lang.reflect.Method;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.sql.SQLException;
import java.util.UUID;

public final class AetheriumEconomyPlugin extends JavaPlugin {
    private SqliteStorage storage;
    private EconomyService economy;
    private VaultBridgeLifecycle vaultBridgeLifecycle;
    private VisualsEconomyBridge visualsEconomyBridge;
    private ShopStockService shopStock;
    private final ShopPricingService shopPricing = new ShopPricingService();
    private NpcShopQuoteService npcShopQuotes;
    private SqliteNpcMarketService npcMarket;
    private VanillaShopBridge vanillaShopBridge;
    private VanillaShopGui vanillaShopGui;
    private NamespacedKey deliveryKey;
    private CoinService coinService;
    private AdminEconomyService adminService;
    private IntegrityService integrityService;
    private ExtendedCommands extended;
    private BankService bankService;
    private BankCommands bankCommands;
    private EconomyApi economyApi;
    private PlayerMarketService playerMarket;
    private MarketCommands marketCommands;
    private AuctionCommands auctionCommands;
    private AuctionNetworkBridge auctionNetworkBridge;
    private ContractCommands contractCommands;
    private CompanyCommands companyCommands;
    private LoanCommands loanCommands;
    private final CommandCompleter completer = new CommandCompleter();
    private File backupDir;

    @Override public void onEnable() {
        saveDefaultConfig();
        long maxBalance = getConfig().getLong("limits.max-balance", 9_000_000_000_000_000_000L);
        if (maxBalance <= 0) { getLogger().severe("limits.max-balance debe ser positivo."); getServer().getPluginManager().disablePlugin(this); return; }
        File database = new File(getDataFolder(), getConfig().getString("storage.sqlite-file", "economy.db"));
        storage = new SqliteStorage(database);
        try {
            storage.initialize();
            shopStock = new ShopStockService(storage); shopStock.initialize();
            economy = new EconomyService(storage, maxBalance);
            npcShopQuotes = new NpcShopQuoteService(shopStock, shopPricing,
                    getConfig().getDouble("shops.min-price-multiplier", 0.50),
                    getConfig().getDouble("shops.max-price-multiplier", 2.50));
            npcMarket = new SqliteNpcMarketService(storage,maxBalance,shopPricing,
                    getConfig().getDouble("shops.min-price-multiplier",0.50),
                    getConfig().getDouble("shops.max-price-multiplier",2.50));
            npcMarket.initialize();
            wireCoinsAndAdmin(maxBalance);
        } catch (SQLException | java.io.IOException | RuntimeException exception) {
            getLogger().severe("No se pudo inicializar SQLite/mercados: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this); return;
        }
        deliveryKey = new NamespacedKey(this,"market_delivery");
        npcMarket.setPurchaseListener(purchase -> Bukkit.getScheduler().runTask(this, () -> recordDivinityMarketPurchase(purchase)));
        vanillaShopBridge = new VanillaShopBridge(this, npcMarket);
        vanillaShopBridge.register();
        vanillaShopGui = new VanillaShopGui(this, npcMarket);
        getServer().getPluginManager().registerEvents(vanillaShopGui, this);
        getServer().getServicesManager().register(NpcMarketApi.class,npcMarket,this,ServicePriority.Normal);
        visualsEconomyBridge = new VisualsEconomyBridge(this, economy, npcMarket);
        visualsEconomyBridge.register();
        vaultBridgeLifecycle = new VaultBridgeLifecycle(this, economy, adminService,
                getConfig().getString("currency.code", "AC"));
        vaultBridgeLifecycle.register();

        economyApi = new EconomyApiImpl(getConfig().getString("currency.code", "AC"), economy, bankService);
        getServer().getServicesManager().register(EconomyApi.class, economyApi, this, ServicePriority.Normal);
        scheduleBackups();
        scheduleInterest();
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> auctionCommands.settleAndNotify(), 600L, 600L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> contractCommands.settleAndNotify(), 1200L, 1200L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> loanCommands.settleAndNotify(), 1200L, 1200L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> {
            try { playerMarket.expireOverdue(); } catch (Exception ex) { getLogger().warning("No se pudieron vencer ofertas: " + ex.getMessage()); }
        }, 1200L, 6000L);
        getLogger().info("AETHERIUM Economy "+getPluginMeta().getVersion()+" habilitado. Checkout NPC transaccional y API de mercados.");
    }
    @Override public void onDisable() {
        if(vanillaShopBridge!=null) vanillaShopBridge.unregister();
        if(visualsEconomyBridge!=null) visualsEconomyBridge.unregister();
        if(vaultBridgeLifecycle!=null) vaultBridgeLifecycle.unregister();
        if(auctionNetworkBridge!=null) auctionNetworkBridge.unregister();
        if(npcMarket!=null)getServer().getServicesManager().unregister(NpcMarketApi.class,npcMarket);
        if(economyApi!=null)getServer().getServicesManager().unregister(EconomyApi.class,economyApi);
        getLogger().info("AETHERIUM Economy detenido.");
    }
    private void wireCoinsAndAdmin(long maxBalance) throws SQLException, java.io.IOException {
        java.util.Map<String, Long> configured = new java.util.LinkedHashMap<>();
        var section = getConfig().getConfigurationSection("currency.physical-denominations");
        if (section != null) for (String key : section.getKeys(false)) configured.put(key, section.getLong(key));
        CoinDenominations denominations = CoinDenominations.defaults();
        java.util.Map<String, Long> official = new java.util.LinkedHashMap<>();
        for (var denomination : denominations.descending()) official.put(denomination.key(), denomination.value());
        if (!configured.equals(official)) {
            getConfig().set("currency.physical-denominations", official);
            saveConfig();
            getLogger().info("Escala monetaria AC migrada a las siete denominaciones oficiales (x1.000).");
        }
        byte[] secret = CoinSecretStore.loadOrCreate(new File(getDataFolder(), "coin-secret.key").toPath());
        coinService = new CoinService(storage, denominations, new CoinSigner(secret), maxBalance,
                getConfig().getInt("coins.max-per-withdraw", 36));
        adminService = new AdminEconomyService(storage, maxBalance,
                getConfig().getLong("emission.max-per-operation", 1_000_000_000_000L),
                getConfig().getLong("emission.max-per-day", 10_000_000_000_000L));
        integrityService = new IntegrityService(storage);
        bankService = new BankService(storage, maxBalance, () -> java.time.LocalDate.now(java.time.ZoneOffset.UTC).toEpochDay());
        bankCommands = new BankCommands(this, bankService, economy);
        backupDir = new File(getDataFolder(), getConfig().getString("backup.directory", "backups"));
        CoinItems items = new CoinItems(this);
        getServer().getPluginManager().registerEvents(new CoinProtectionListener(items), this);
        playerMarket = new PlayerMarketService(storage, maxBalance, getConfig().getInt("market.tax-bps", 500),
                getConfig().getInt("market.max-active-per-player", 10), System::currentTimeMillis);
        marketCommands = new MarketCommands(this, playerMarket, items, getConfig().getLong("market.duration-hours", 72));
        AuctionService auctionService = new AuctionService(storage, maxBalance, getConfig().getInt("auctions.tax-bps", 500),
                getConfig().getInt("auctions.min-increment-bps", 500), getConfig().getInt("auctions.max-active-per-player", 5),
                getConfig().getLong("auctions.anti-snipe-window-seconds", 120) * 1000L,
                getConfig().getLong("auctions.anti-snipe-extend-seconds", 120) * 1000L, System::currentTimeMillis);
        auctionCommands = new AuctionCommands(this, auctionService, items, getConfig().getLong("auctions.default-hours", 24),
                getConfig().getLong("auctions.max-hours", 168));
        auctionNetworkBridge = new AuctionNetworkBridge(this, auctionService, items,
                getConfig().getLong("auctions.max-hours", 168));
        auctionNetworkBridge.register();
        contractCommands = new ContractCommands(this, new ContractService(storage, maxBalance, getConfig().getInt("contracts.tax-bps", 500),
                getConfig().getInt("contracts.max-active-per-player", 5),
                getConfig().getLong("contracts.delivery-hours", 48) * 3_600_000L,
                getConfig().getLong("contracts.review-hours", 24) * 3_600_000L, System::currentTimeMillis));
        companyCommands = new CompanyCommands(this, new CompanyService(storage, maxBalance,
                getConfig().getLong("companies.founding-fee-ac", 10_000L),
                getConfig().getInt("companies.max-members", 20),
                getConfig().getLong("companies.manager-payout-limit-24h-ac", 100_000L),
                getConfig().getLong("companies.invite-minutes", 10) * 60_000L, System::currentTimeMillis));
        loanCommands = new LoanCommands(this, new LoanService(storage, maxBalance,
                getConfig().getInt("loans.max-interest-bps", 3000),
                getConfig().getInt("loans.max-days", 30),
                getConfig().getInt("loans.max-active-as-borrower", 3),
                getConfig().getLong("loans.offer-hours", 24) * 3_600_000L, System::currentTimeMillis));
        extended = new ExtendedCommands(this, coinService, adminService, integrityService, items, backupDir);
        var report = integrityService.check();
        if (report.ok()) getLogger().info("Integridad económica correcta al iniciar (" + report.accounts() + " cuentas).");
        else getLogger().severe("¡INTEGRIDAD ECONÓMICA ROTA! Diferencia de " + report.difference() + " AC. Revisa /economia integridad y la auditoría.");
    }

    /** Crea un respaldo consistente (VACUUM INTO) y aplica la retención configurada. Llamar fuera del hilo principal. */
    public File runBackup() throws SQLException {
        if (!backupDir.exists() && !backupDir.mkdirs()) throw new SQLException("No se pudo crear " + backupDir);
        File target = new File(backupDir, ExtendedCommands.backupName());
        storage.backupTo(target);
        File[] existing = backupDir.listFiles((d, n) -> n.startsWith("economy-") && n.endsWith(".db"));
        int keep = Math.max(1, getConfig().getInt("backup.keep", 10));
        if (existing != null && existing.length > keep) {
            java.util.Arrays.sort(existing, java.util.Comparator.comparing(File::getName));
            for (int i = 0; i < existing.length - keep; i++)
                if (!existing[i].delete()) getLogger().warning("No se pudo borrar el respaldo antiguo " + existing[i].getName());
        }
        return target;
    }

    /** Interés bancario: desactivado por defecto (bank.interest-bps-per-day: 0). La operación es idempotente por día. */
    private void scheduleInterest() {
        long bps = getConfig().getLong("bank.interest-bps-per-day", 0);
        if (bps <= 0 || bankService == null) return;
        long perAccount = getConfig().getLong("bank.interest-max-per-account-per-day", 1_000_000L);
        long total = getConfig().getLong("bank.interest-max-total-per-day", 100_000_000L);
        long ticks = 10L * 60L * 20L;
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> {
            try {
                var r = bankService.applyInterest(bps, perAccount, total);
                if (r.totalAc() > 0) getLogger().info("Interés bancario abonado: " + r.totalAc() + " AC a " + r.accounts() + " cuenta(s).");
            } catch (Exception ex) { getLogger().severe("Interés bancario fallido: " + ex.getMessage()); }
        }, 200L, ticks);
    }

    private void scheduleBackups() {
        long minutes = getConfig().getLong("backup.interval-minutes", 360);
        if (minutes <= 0 || backupDir == null) return;
        long ticks = minutes * 60L * 20L;
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> {
            try { runBackup(); } catch (Exception ex) { getLogger().severe("Respaldo automático fallido: " + ex.getMessage()); }
        }, ticks, ticks);
    }

    public EconomyService economy() { return economy; }
    public ShopStockService shopStock() { return shopStock; }
    public ShopPricingService shopPricing() { return shopPricing; }
    public NpcShopQuoteService npcShopQuotes() { return npcShopQuotes; }
    public NpcMarketApi npcMarket() { return npcMarket; }

    @Override public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return completer.complete(sender, command, args);
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (extended != null && extended.handle(sender, command, args)) return true;
        if (bankCommands != null && bankCommands.handle(sender, command, args)) return true;
        if (marketCommands != null && marketCommands.handle(sender, command, args)) return true;
        if (auctionCommands != null && auctionCommands.handle(sender, command, args)) return true;
        if (contractCommands != null && contractCommands.handle(sender, command, args)) return true;
        if (companyCommands != null && companyCommands.handle(sender, command, args)) return true;
        if (loanCommands != null && loanCommands.handle(sender, command, args)) return true;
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
            try { amount = AmountParser.parse(args[1]); } catch (NumberFormatException ex) { sender.sendMessage("§cCantidad inválida."); return true; }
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
            if (args.length == 0 || (args.length == 1 && args[0].equalsIgnoreCase("abrir"))) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
                if (vanillaShopBridge == null) { player.sendMessage("§cEl Shop vanilla no está disponible."); return true; }
                // Route to the Fabric catalogue when the client has registered its receiver.
                // Keep the native Paper inventory as a fallback for players without AETHERIUM-VISUAL.
                if (player.getListeningPluginChannels().contains(VanillaShopBridge.CATALOG)) {
                    vanillaShopBridge.open(player);
                } else {
                    vanillaShopGui.open(player);
                }
                return true;
            }
            if (args.length == 1 && args[0].equalsIgnoreCase("carrito")) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
                vanillaShopGui.openCart(player);
                return true;
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("buscar")) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
                vanillaShopGui.openSearch(player, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
                return true;
            }
            if (args.length == 1 && args[0].equalsIgnoreCase("favoritos")) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
                vanillaShopGui.openFavorites(player);
                return true;
            }
            if (args.length == 1 && args[0].equalsIgnoreCase("historial")) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
                vanillaShopGui.openHistory(player);
                return true;
            }
            if(args.length>=1 && args[0].equalsIgnoreCase("comprar")) {
                if(!(sender instanceof Player player)){sender.sendMessage("Solo jugadores pueden comprar.");return true;}
                if(args.length!=4){player.sendMessage("§eUso: /tienda comprar <tienda> <MATERIAL> <cantidad>");return true;}
                final Material material=Material.matchMaterial(args[2]);
                final long quantity;
                try{quantity=Long.parseLong(args[3]);}
                catch(NumberFormatException ex){player.sendMessage("§cCantidad inválida.");return true;}
                if(material==null||material.isAir()||quantity<1||quantity>material.getMaxStackSize()){player.sendMessage("§cArtículo o parámetros inválidos. La cantidad máxima por compra es "+(material==null?64:material.getMaxStackSize())+".");return true;}
                Bukkit.getScheduler().runTaskAsynchronously(this,()->{
                    try{var purchase=npcMarket.purchase(player.getUniqueId(),args[1],material.name(),quantity);
                        Bukkit.getScheduler().runTask(this,()->player.sendMessage("§aCompra confirmada por §e"+purchase.totalPriceAc()+" AC§a. Entrega pendiente: §f"+purchase.deliveryId()+"§a. Usa §e/tienda reclamar§a."));
                    }catch(Exception ex){String msg=ex.getMessage()==null?"Error de compra.":ex.getMessage();Bukkit.getScheduler().runTask(this,()->player.sendMessage("§cCompra cancelada: "+msg));}
                });return true;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("reclamar")){
                if(!(sender instanceof Player player)){sender.sendMessage("Solo jugadores pueden reclamar entregas.");return true;}
                claimDeliveries(player);return true;
            }
            if (!sender.hasPermission("aetherium.economy.admin")) { sender.sendMessage("§cNo tienes permiso para administrar tiendas."); return true; }
            if (args.length == 4 && args[0].equalsIgnoreCase("stock")) {
                try { long quantity=Long.parseLong(args[3]); Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                    try { shopStock.setStock(args[1],args[2].toUpperCase(java.util.Locale.ROOT),quantity); Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§aStock guardado.")); }
                    catch(Exception ex){ Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§cNo se pudo guardar stock: "+ex.getMessage())); }
                }); } catch(NumberFormatException ex){sender.sendMessage("§cCantidad inválida.");} return true;
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("ver")) {
                Bukkit.getScheduler().runTaskAsynchronously(this,()->{try{var stock=shopStock.get(args[1],args[2].toUpperCase(java.util.Locale.ROOT)); Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§6Stock §e"+stock.shopId()+"/"+stock.itemKey()+"§7: §f"+stock.quantity()));}catch(Exception ex){Bukkit.getScheduler().runTask(this,()->sender.sendMessage("§cError consultando stock."));}});return true;
            }
            if (args.length != 6 || !args[0].equalsIgnoreCase("precio")) { sender.sendMessage("§eUso: /tienda precio <base_AC> <stock> <stock_objetivo> <demanda> <oferta> | stock <tienda> <MATERIAL> <cantidad> | ver <tienda> <MATERIAL> | comprar <tienda> <MATERIAL> <cantidad> | reclamar"); return true; }
            try { long base=Long.parseLong(args[1]),stock=Long.parseLong(args[2]),target=Long.parseLong(args[3]),demand=Long.parseLong(args[4]),supply=Long.parseLong(args[5]);
                var market=new ShopPricingService.MarketSnapshot(base,stock,target,demand,supply,getConfig().getDouble("shops.min-price-multiplier",0.50),getConfig().getDouble("shops.max-price-multiplier",2.50));
                sender.sendMessage("§6AETHERIUM Mercado §8» §fPrecio calculado: §e"+shopPricing.calculatePrice(market)+" AC");
            } catch(IllegalArgumentException ex){sender.sendMessage("§cDatos de mercado inválidos: "+ex.getMessage());} return true;
        }
        if (command.getName().equalsIgnoreCase("economia")) {
            if (!sender.hasPermission("aetherium.economy.admin")) { sender.sendMessage("§cNo tienes permiso."); return true; }
            if(args.length==1 && args[0].equalsIgnoreCase("reload")){reloadConfig();sender.sendMessage("§aConfiguración recargada.");return true;}
            sender.sendMessage("§6AETHERIUM Economy §7v"+getPluginMeta().getVersion()+" §8| §fAC · SQLite + mercados NPC transaccionales"); sender.sendMessage("§7Uso: /economia info | reload | dar | quitar | bloquear | desbloquear | auditoria | integridad | respaldo"); return true;
        }
        return false;
    }

    private void recordDivinityMarketPurchase(NpcMarketApi.Purchase purchase) {
        if (purchase.ownerEntityId() == null || purchase.ownerEntityId().isBlank()) return;
        var divinities = Bukkit.getPluginManager().getPlugin("AETHERIUM-DIVINIDADES");
        if (divinities == null || !divinities.isEnabled()) return;
        try {
            Class<?> bridgeType = Class.forName("com.aetherium.divinidades.DivinityWorldEventBridge", true,
                    divinities.getClass().getClassLoader());
            RegisteredServiceProvider<?> registration = Bukkit.getServicesManager().getRegistration(bridgeType);
            if (registration == null) return;
            Method marketPurchase = bridgeType.getMethod("marketPurchase", String.class, UUID.class,
                    String.class, String.class, long.class);
            marketPurchase.invoke(registration.getProvider(), purchase.ownerEntityId(), purchase.buyer(),
                    purchase.shopId(), purchase.itemKey(), purchase.totalPriceAc());
        } catch (ReflectiveOperationException ex) {
            getLogger().warning("La compra se confirmó, pero no se pudo registrar la memoria divina: " + ex.getMessage());
        }
    }

    /**
     * Entrega de compras NPC sin duplicación: primero se RECLAMA la entrega en la base de datos (operación
     * atómica: solo una ejecución puede ganar, aunque el jugador repita el comando), y solo después se da
     * el objeto en el hilo principal. Si no se puede entregar (inventario lleno, desconexión, artículo
     * inválido) la entrega se libera y vuelve a estar pendiente. Un corte del servidor entre reclamar y
     * entregar nunca duplica: como máximo deja una entrega reclamada sin objeto, recuperable por un admin.
     */
    private void claimDeliveries(Player player){
        final UUID buyer=player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(this,()->{
            try{
                var pending=npcMarket.pendingDeliveries(buyer);
                java.util.List<NpcMarketApi.Delivery> claimed=new java.util.ArrayList<>();
                for(var delivery:pending){
                    try{npcMarket.markDelivered(buyer,delivery.deliveryId());claimed.add(delivery);}
                    catch(IllegalStateException alreadyClaimed){/* otra ejecución la reclamó primero */}
                }
                Bukkit.getScheduler().runTask(this,()->giveClaimed(player,pending.isEmpty(),claimed));
            }catch(Exception ex){Bukkit.getScheduler().runTask(this,()->player.sendMessage("§cNo se pudieron consultar tus entregas."));}
        });
    }
    private void giveClaimed(Player player,boolean nothingPending,java.util.List<NpcMarketApi.Delivery> claimed){
        if(player.isOnline()&&nothingPending){player.sendMessage("§7No tienes entregas pendientes.");return;}
        for(var delivery:claimed){
            Material material=Material.matchMaterial(delivery.itemKey());
            boolean invalid=material==null||material.isAir()||delivery.quantity()>material.getMaxStackSize();
            if(invalid){
                if(player.isOnline())player.sendMessage("§cEntrega "+delivery.deliveryId()+" requiere revisión administrativa.");
                releaseDelivery(player.getUniqueId(),delivery.deliveryId());continue;
            }
            // El objeto lleva el id de entrega en su PDC, por lo que nunca se fusiona con otras pilas: addItem
            // ocupa un hueco libre entero o no hace nada.
            if(!player.isOnline()||player.getInventory().firstEmpty()==-1){
                if(player.isOnline())player.sendMessage("§cLibera espacio para reclamar "+delivery.itemKey()+".");
                releaseDelivery(player.getUniqueId(),delivery.deliveryId());continue;
            }
            ItemStack stack=new ItemStack(material,(int)delivery.quantity());
            var meta=stack.getItemMeta();meta.getPersistentDataContainer().set(deliveryKey,PersistentDataType.STRING,delivery.deliveryId().toString());stack.setItemMeta(meta);
            if(!player.getInventory().addItem(stack).isEmpty()){
                releaseDelivery(player.getUniqueId(),delivery.deliveryId());continue;
            }
            player.sendMessage("§aEntrega recibida: §e"+delivery.quantity()+"x "+delivery.itemKey()+" §7(compra "+delivery.deliveryId()+")");
        }
    }
    private void releaseDelivery(UUID buyer,UUID deliveryId){
        Bukkit.getScheduler().runTaskAsynchronously(this,()->{
            try{npcMarket.releaseDelivery(buyer,deliveryId);}
            catch(Exception ex){getLogger().severe("No se pudo liberar la entrega "+deliveryId+" de "+buyer+": "+ex.getMessage()+" (revisión administrativa necesaria)");}
        });
    }
}

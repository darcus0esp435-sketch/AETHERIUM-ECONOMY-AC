package com.aetherium.economy;

import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;
import com.aetherium.economy.shop.ShopPricingService;
import com.aetherium.economy.shop.ShopStockService;
import com.aetherium.economy.shop.NpcShopQuoteService;
import com.aetherium.economy.shop.NpcMarketApi;
import com.aetherium.economy.shop.SqliteNpcMarketService;
import com.aetherium.economy.network.AuctionNetworkBridge;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.RegisteredServiceProvider;
import java.lang.reflect.Method;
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
    private SqliteNpcMarketService npcMarket;
    private NamespacedKey deliveryKey;
    private AuctionNetworkBridge auctionNetwork;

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
            setupVanillaShop();
            auctionNetwork = new AuctionNetworkBridge(this, storage, maxBalance);
            auctionNetwork.register();
        } catch (SQLException exception) {
            getLogger().severe("No se pudo inicializar SQLite/mercados: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this); return;
        }
        deliveryKey = new NamespacedKey(this,"market_delivery");
        npcMarket.setPurchaseListener(purchase -> Bukkit.getScheduler().runTask(this, () -> recordDivinityMarketPurchase(purchase)));
        getServer().getServicesManager().register(NpcMarketApi.class,npcMarket,this,ServicePriority.Normal);
        getLogger().info("AETHERIUM Economy 0.5.0 habilitado. Catálogo vanilla, mercados de jugadores y subastas.");
    }
    private void setupVanillaShop() throws SQLException {
        if (!getConfig().getBoolean("shops.vanilla.enabled", true)) return;
        String shopId = getConfig().getString("shops.vanilla.id", "aetherium:vanilla");
        UUID treasury;
        try {
            treasury = UUID.fromString(getConfig().getString("shops.vanilla.seller-account",
                    "00000000-0000-0000-0000-000000000001"));
        } catch (IllegalArgumentException ex) {
            throw new SQLException("shops.vanilla.seller-account no contiene un UUID válido.", ex);
        }
        long targetStock = Math.max(1L, getConfig().getLong("shops.vanilla.target-stock", 1_000_000_000_000L));
        long basePrice = Math.max(1L, getConfig().getLong("shops.vanilla.base-price-ac", 1L));
        long initialStock = Math.max(0L, getConfig().getLong("shops.vanilla.initial-stock", targetStock));
        npcMarket.registerShop(shopId, treasury, "", basePrice, targetStock);
        java.util.Map<String, Long> existing = npcMarket.stockSnapshot(shopId);
        var configuredPrices = getConfig().getConfigurationSection("shops.vanilla.item-prices");
        int registered = 0;
        for (Material material : Material.values()) {
            if (!material.isItem() || material.isAir()) continue;
            String key = material.name();
            if (!existing.containsKey(key)) npcMarket.setStock(shopId, key, initialStock);
            long price = configuredPrices != null && configuredPrices.contains(key)
                    ? configuredPrices.getLong(key, defaultVanillaPrice(material))
                    : defaultVanillaPrice(material);
            npcMarket.setItemBasePrice(shopId, key, Math.max(1L, price));
            registered++;
        }
        getLogger().info("Catálogo vanilla preparado: " + registered + " artículos en " + shopId + ".");
    }

    private long defaultVanillaPrice(Material material) {
        String name = material.name();
        if (name.contains("NETHERITE") || name.equals("ELYTRA") || name.equals("TOTEM_OF_UNDYING")) return 500;
        if (name.contains("DIAMOND")) return 150;
        if (name.contains("EMERALD")) return 100;
        if (name.contains("ANCIENT_DEBRIS") || name.contains("NETHER_STAR")) return 750;
        if (name.contains("GOLDEN") || name.contains("GOLD_")) return 35;
        if (name.contains("IRON") || name.contains("COPPER")) return 12;
        if (name.contains("REDSTONE") || name.contains("LAPIS") || name.contains("QUARTZ")) return 8;
        if (material.isEdible()) return name.contains("GOLDEN") ? 40 : 4;
        if (name.contains("WOOD") || name.contains("LOG") || name.contains("PLANK")
                || name.contains("STONE") || name.contains("COBBLE") || name.contains("DIRT")
                || name.contains("SAND") || name.contains("GRAVEL")) return 2;
        if (material.isBlock()) return 3;
        if (name.contains("SWORD") || name.contains("PICKAXE") || name.contains("AXE")
                || name.contains("SHOVEL") || name.contains("HOE") || name.contains("HELMET")
                || name.contains("CHESTPLATE") || name.contains("LEGGINGS") || name.contains("BOOTS")) return 20;
        return 5;
    }

    @Override public void onDisable() {
        if(npcMarket!=null)getServer().getServicesManager().unregister(NpcMarketApi.class,npcMarket);
        if(auctionNetwork!=null)auctionNetwork.unregister();
        getLogger().info("AETHERIUM Economy detenido.");
    }
    public EconomyService economy() { return economy; }
    public ShopStockService shopStock() { return shopStock; }
    public ShopPricingService shopPricing() { return shopPricing; }
    public NpcShopQuoteService npcShopQuotes() { return npcShopQuotes; }
    public NpcMarketApi npcMarket() { return npcMarket; }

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
            if (args.length >= 1 && args[0].equalsIgnoreCase("crear")) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores pueden crear mercados."); return true; }
                if (args.length != 3) { player.sendMessage("§eUso: /tienda crear <precio_base_AC> <stock_objetivo>"); return true; }
                try {
                    long base = Long.parseLong(args[1]);
                    long target = Long.parseLong(args[2]);
                    if (base <= 0 || target <= 0) throw new NumberFormatException();
                    String shopId = "player:" + player.getUniqueId();
                    Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                        try {
                            npcMarket.registerShop(shopId, player.getUniqueId(), "", base, target);
                            Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§aMercado creado. Publica artículos con §e/tienda publicar <MATERIAL> <cantidad>§a."));
                        } catch (Exception ex) {
                            Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§cNo se pudo crear el mercado: " + ex.getMessage()));
                        }
                    });
                } catch (NumberFormatException ex) { player.sendMessage("§cEl precio y el stock objetivo deben ser números positivos."); }
                return true;
            }
            if (args.length >= 1 && args[0].equalsIgnoreCase("publicar")) {
                if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores pueden publicar artículos."); return true; }
                if (args.length != 3) { player.sendMessage("§eUso: /tienda publicar <MATERIAL> <cantidad>"); return true; }
                Material material = Material.matchMaterial(args[1]);
                long quantity;
                try { quantity = Long.parseLong(args[2]); } catch (NumberFormatException ex) { quantity = -1; }
                if (material == null || !material.isItem() || material.isAir() || quantity < 1 || quantity > 2304) {
                    player.sendMessage("§cArtículo o cantidad inválidos (máximo 2304 unidades)."); return true;
                }
                final long amount = quantity;
                final String shopId = "player:" + player.getUniqueId();
                Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                    try {
                        boolean owns = npcMarket.shops().stream().anyMatch(info -> info.shopId().equals(shopId)
                                && info.sellerAccount().equals(player.getUniqueId()));
                        Bukkit.getScheduler().runTask(this, () -> {
                            if (!player.isOnline()) return;
                            if (!owns) { player.sendMessage("§cPrimero crea tu mercado con §e/tienda crear <precio_base_AC> <stock_objetivo>§c."); return; }
                            long available = java.util.Arrays.stream(player.getInventory().getStorageContents())
                                    .filter(java.util.Objects::nonNull).filter(stack -> stack.getType() == material)
                                    .mapToLong(ItemStack::getAmount).sum();
                            if (available < amount) { player.sendMessage("§cNo tienes suficientes unidades de " + material.name() + "."); return; }
                            long remaining = amount;
                            for (int slot = 0; slot < player.getInventory().getStorageContents().length && remaining > 0; slot++) {
                                ItemStack stack = player.getInventory().getItem(slot);
                                if (stack == null || stack.getType() != material) continue;
                                int take = (int) Math.min(remaining, stack.getAmount());
                                stack.setAmount(stack.getAmount() - take);
                                remaining -= take;
                                if (stack.getAmount() <= 0) player.getInventory().setItem(slot, null);
                            }
                            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                                try {
                                    npcMarket.setItemBasePrice(shopId, material.name(), defaultVanillaPrice(material));
                                    npcMarket.restock(shopId, material.name(), amount);
                                    Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§aPublicaste §e" + amount + "x " + material.name() + "§a en tu mercado."));
                                } catch (Exception ex) {
                                    Bukkit.getScheduler().runTask(this, () -> {
                                        if (!player.isOnline()) return;
                                        ItemStack refund = new ItemStack(material, (int) amount);
                                        var leftovers = player.getInventory().addItem(refund);
                                        leftovers.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
                                        player.sendMessage("§cNo se pudo publicar el artículo; se devolvió tu inventario: " + ex.getMessage());
                                    });
                                }
                            });
                        });
                    } catch (Exception ex) {
                        Bukkit.getScheduler().runTask(this, () -> player.sendMessage("§cNo se pudo verificar tu mercado."));
                    }
                });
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
            sender.sendMessage("§6AETHERIUM Economy §7v0.4.2 §8| §fAC · SQLite + mercados NPC transaccionales"); sender.sendMessage("§7Uso: /economia info | /economia reload"); return true;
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

    private void claimDeliveries(Player player){
        Bukkit.getScheduler().runTaskAsynchronously(this,()->{
            try{
                var deliveries=npcMarket.pendingDeliveries(player.getUniqueId());
                Bukkit.getScheduler().runTask(this,()->{
                    if(!player.isOnline())return;
                    if(deliveries.isEmpty()){player.sendMessage("§7No tienes entregas pendientes.");return;}
                    for(var delivery:deliveries){
                        Material material=Material.matchMaterial(delivery.itemKey());
                        if(material==null||material.isAir()||delivery.quantity()>material.getMaxStackSize()){player.sendMessage("§cEntrega "+delivery.deliveryId()+" requiere revisión administrativa.");continue;}
                        boolean already=java.util.Arrays.stream(player.getInventory().getContents()).filter(java.util.Objects::nonNull)
                                .anyMatch(stack->delivery.deliveryId().toString().equals(stack.getItemMeta().getPersistentDataContainer().get(deliveryKey,PersistentDataType.STRING)));
                        if(already){markDelivery(player,delivery.deliveryId());continue;}
                        ItemStack stack=new ItemStack(material,(int)delivery.quantity());
                        var meta=stack.getItemMeta();meta.getPersistentDataContainer().set(deliveryKey,PersistentDataType.STRING,delivery.deliveryId().toString());stack.setItemMeta(meta);
                        if(!player.getInventory().addItem(stack).isEmpty()){player.sendMessage("§cLibera espacio para reclamar "+delivery.itemKey()+".");continue;}
                        markDelivery(player,delivery.deliveryId());
                        player.sendMessage("§aEntrega recibida: §e"+delivery.quantity()+"x "+delivery.itemKey()+" §7(compra "+delivery.deliveryId()+")");
                    }
                });
            }catch(Exception ex){Bukkit.getScheduler().runTask(this,()->player.sendMessage("§cNo se pudieron consultar tus entregas."));}
        });
    }
    private void markDelivery(Player player,UUID deliveryId){
        Bukkit.getScheduler().runTaskAsynchronously(this,()->{
            try{npcMarket.markDelivered(player.getUniqueId(),deliveryId);}
            catch(Exception ex){getLogger().warning("No se pudo confirmar entrega "+deliveryId+": "+ex.getMessage());}
        });
    }
}

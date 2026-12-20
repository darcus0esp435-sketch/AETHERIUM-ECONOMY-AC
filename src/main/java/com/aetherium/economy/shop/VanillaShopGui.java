package com.aetherium.economy.shop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/** Native Paper inventory GUI for the vanilla shop; all prices and checkout decisions remain server-side. */
public final class VanillaShopGui implements Listener {
    private static final String SHOP = "aetherium:vanilla";
    private static final int PAGE_SIZE = 45;
    private final JavaPlugin plugin;
    private final NpcMarketApi market;
    private final Map<UUID, CartState> carts = new ConcurrentHashMap<>();
    private final List<Material> catalog;
    private volatile boolean seeded;

    public VanillaShopGui(JavaPlugin plugin, NpcMarketApi market) {
        this.plugin = plugin;
        this.market = market;
        this.catalog = java.util.Arrays.stream(Material.values())
                .filter(m -> m.isItem() && !m.isAir() && !m.isLegacy() && !m.name().startsWith("DEBUG_") && !m.name().startsWith("LEGACY_") && !adminOnly(m))
                .sorted(Comparator.comparing(Material::name)).toList();
    }

    public void open(Player player) {
        carts.putIfAbsent(player.getUniqueId(), new CartState());
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                if (!seeded) {
                    synchronized (this) {
                        if (!seeded) {
                            Map<String, Long> existing = market.stockSnapshot(SHOP);
                            for (Material material : catalog) {
                                if (!existing.containsKey(material.name())) market.setStock(SHOP, material.name(), Long.MAX_VALUE);
                                if (market.itemBasePrice(SHOP, material.name()) == null) market.setItemBasePrice(SHOP, material.name(), 3L);
                            }
                            seeded = true;
                        }
                    }
                }
                Bukkit.getScheduler().runTask(plugin, () -> { if (player.isOnline()) openCatalog(player, 0); });
            } catch (Exception ex) {
                Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage("§cNo se pudo cargar la tienda: " + safe(ex.getMessage())));
            }
        });
    }

    private void openCatalog(Player player, int page) { openCatalog(player, page, "all", "", false); }

    public void openSearch(Player player, String query) {
        String normalized = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.isBlank()) { player.sendMessage("§eUso: /tienda buscar <texto>"); return; }
        openCatalog(player, 0, "all", normalized, false);
    }

    public void openFavorites(Player player) { openCatalog(player, 0, "all", "", true); }

    private void openCatalog(Player player, int page, String category, String query, boolean favoritesOnly) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Set<String> favorites = new HashSet<>(market.favoriteItems(player.getUniqueId()));
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    List<Material> filtered = catalog.stream()
                            .filter(m -> category.equals("all") || inCategory(m, category))
                            .filter(m -> query.isBlank() || m.name().toLowerCase(java.util.Locale.ROOT).contains(query) || pretty(m).toLowerCase(java.util.Locale.ROOT).contains(query))
                            .filter(m -> !favoritesOnly || favorites.contains(m.name())).toList();
                    int pages = Math.max(1, (filtered.size() + PAGE_SIZE - 1) / PAGE_SIZE);
                    int safePage = Math.max(0, Math.min(page, pages - 1));
                    Holder holder = new Holder("catalog", safePage, category, query, favoritesOnly);
                    holder.favoriteSnapshot = Set.copyOf(favorites);
                    Inventory inv = Bukkit.createInventory(holder, 54, "§5AETHERIUM §8» §0Tienda vanilla");
                    holder.inventory = inv;
                    int start = safePage * PAGE_SIZE;
                    for (int i = 0; i < PAGE_SIZE && start + i < filtered.size(); i++) {
                        Material material = filtered.get(start + i);
                        boolean favorite = favorites.contains(material.name());
                        inv.setItem(i, item(material, "§f" + pretty(material), List.of(
                                "§7Categoría: §f" + categoryName(category),
                                favorite ? "§d★ Favorito" : "§7☆ No favorito",
                                "§eClic izquierdo: §f+1 al carrito",
                                "§eMayús + clic: §f+16 al carrito",
                                "§dClic central: §fmarcar favorito")));
                    }
                    inv.setItem(45, button(Material.ARROW, "§ePágina anterior", List.of("§7" + (safePage + 1) + " / " + pages)));
                    inv.setItem(46, button(Material.BOOK, "§bCategorías", List.of("§7Filtra por tipo de objeto")));
                    inv.setItem(47, button(Material.NETHER_STAR, "§dFavoritos", List.of("§7Ver tus objetos guardados")));
                    inv.setItem(48, button(Material.COMPASS, "§eBuscar", List.of("§7Usa §f/tienda buscar <texto>")));
                    inv.setItem(49, button(Material.CHEST, "§6Ver carrito", List.of("§7Artículos: " + carts.get(player.getUniqueId()).lines.size(),
                            "§ePulsa para revisar y confirmar")));
                    inv.setItem(50, button(Material.WRITABLE_BOOK, "§aHistorial", List.of("§7Tus últimas compras")));
                    inv.setItem(53, button(Material.ARROW, "§ePágina siguiente", List.of("§7" + (safePage + 1) + " / " + pages)));
                    player.openInventory(inv);
                    player.sendMessage("§7Tienda: §f" + filtered.size() + " objetos §8· §7" + categoryName(category)
                            + (query.isBlank() ? "" : " · búsqueda: " + query)
                            + (favoritesOnly ? " · favoritos" : ""));
                });
            } catch (Exception ex) {
                Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage("§cNo se pudo cargar la tienda: " + safe(ex.getMessage())));
            }
        });
    }

    private void openCategories(Player player, Holder previous) {
        Holder holder = new Holder("categories", previous.page, previous.category, previous.query, previous.favoritesOnly);
        holder.favoriteSnapshot = previous.favoriteSnapshot;
        Inventory inv = Bukkit.createInventory(holder, 54, "§5AETHERIUM §8» §0Categorías");
        holder.inventory = inv;
        String[][] categories = {
                {"building","Construcción","BRICKS"}, {"combat","Combate","IRON_SWORD"},
                {"tools","Herramientas","DIAMOND_PICKAXE"}, {"food","Comida","GOLDEN_CARROT"},
                {"nature","Naturaleza","OAK_SAPLING"}, {"redstone","Redstone","REDSTONE"},
                {"transport","Transporte","MINECART"}, {"brewing","Alquimia","POTION"},
                {"decoration","Decoración","PAINTING"}, {"minerals","Minerales","DIAMOND"},
                {"utility","Utilidad","CHEST"}, {"farming","Agricultura","WHEAT"},
                {"aquatic","Acuáticos","TROPICAL_FISH"}, {"nether","Nether","NETHERRACK"},
                {"end","El End","END_STONE"}, {"misc","Otros","ENDER_PEARL"}
        };
        for (int i=0;i<categories.length;i++) {
            Material icon = Material.matchMaterial(categories[i][2]);
            inv.setItem(i, button(icon == null ? Material.CHEST : icon, "§b"+categories[i][1],
                    List.of("§7Ver objetos de esta categoría")));
        }
        inv.setItem(49, button(Material.BARRIER, "§cTodas las categorías", List.of("§7Volver al catálogo completo")));
        player.openInventory(inv);
    }

    public void openHistory(Player player) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<NpcMarketApi.HistoryEntry> history = market.purchaseHistory(player.getUniqueId(), SHOP, 45);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    Holder holder = new Holder("history", 0);
                    Inventory inv = Bukkit.createInventory(holder, 54, "§5AETHERIUM §8» §0Historial de compras");
                    holder.inventory = inv;
                    int slot=0;
                    for (NpcMarketApi.HistoryEntry entry : history) {
                        Material material = Material.matchMaterial(entry.itemKey());
                        if (material == null) continue;
                        inv.setItem(slot++, item(material, "§f"+pretty(material)+" §7x"+entry.quantity(),
                                List.of("§7Total: §e"+entry.totalPriceAc()+" AC",
                                        "§7Estado: "+(entry.delivered()?"§aEntregado":"§ePendiente de reclamar"),
                                        "§8"+java.time.Instant.ofEpochMilli(entry.createdAt()).toString())));
                        if (slot>=45) break;
                    }
                    inv.setItem(49, button(Material.ARROW, "§eVolver a la tienda", List.of()));
                    player.openInventory(inv);
                });
            } catch (Exception ex) {
                Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage("§cNo se pudo cargar el historial: "+safe(ex.getMessage())));
            }
        });
    }

    private static boolean inCategory(Material m, String category) {
        String n=m.name();
        return switch(category) {
            case "building" -> containsAny(n,"_PLANKS","_LOG","_WOOD","_STAIRS","_SLAB","_WALL","_FENCE","_DOOR","_TRAPDOOR","_GLASS","_BRICKS","_CONCRETE","_TERRACOTTA","_WOOL","_CARPET","_STONE","_ORE","_BLOCK","_BUTTON","_PRESSURE_PLATE");
            case "combat" -> containsAny(n,"SWORD","AXE","BOW","CROSSBOW","TRIDENT","SHIELD","HELMET","CHESTPLATE","LEGGINGS","BOOTS","ARROW","MACE","SPEAR");
            case "tools" -> containsAny(n,"PICKAXE","SHOVEL","HOE","SHEARS","FLINT_AND_STEEL","FISHING_ROD","BRUSH","COMPASS","CLOCK","SPYGLASS");
            case "food" -> containsAny(n,"APPLE","BREAD","BEEF","PORKCHOP","CHICKEN","MUTTON","RABBIT","COD","SALMON","CARROT","POTATO","BEETROOT","COOKIE","CAKE","PIE","STEW","SOUP","MELON_SLICE","BERRY","HONEY_BOTTLE","GOLDEN_CARROT","GOLDEN_APPLE");
            case "nature" -> containsAny(n,"SAPLING","LEAVES","FLOWER","TULIP","DAISY","ORCHID","FERN","GRASS","VINE","MOSS","SEAGRASS","KELP","CORAL","MUSHROOM","ROOTS","LILY_PAD","AZALEA","CACTUS");
            case "redstone" -> containsAny(n,"REDSTONE","REPEATER","COMPARATOR","PISTON","OBSERVER","HOPPER","DISPENSER","DROPPER","LEVER","DAYLIGHT_DETECTOR","NOTE_BLOCK","TARGET","TRIPWIRE","SCULK_SENSOR");
            case "transport" -> containsAny(n,"MINECART","RAIL","BOAT","CHEST_BOAT","SADDLE","HORSE_ARMOR","ELYTRA","LEAD");
            case "brewing" -> containsAny(n,"POTION","BREWING_STAND","BLAZE_POWDER","GHAST_TEAR","FERMENTED_SPIDER_EYE","NETHER_WART","DRAGON_BREATH");
            case "decoration" -> containsAny(n,"BANNER","CANDLE","PAINTING","ITEM_FRAME","FLOWER_POT","HEAD","SKULL","CARPET","GLOW_INK_SAC","ARMOR_STAND");
            case "minerals" -> containsAny(n,"INGOT","NUGGET","DIAMOND","EMERALD","LAPIS","QUARTZ","RAW_","COAL","COPPER","IRON_ORE","GOLD_ORE","ANCIENT_DEBRIS","AMETHYST","PRISMARINE_SHARD");
            case "utility" -> containsAny(n,"CHEST","BARREL","SHULKER_BOX","BOOK","MAP","PAPER","NAME_TAG","BUCKET","BUNDLE","ENDER_PEARL","ENDER_CHEST","ANVIL","GRINDSTONE","SMITHING_TABLE","ENCHANTING_TABLE");
            case "farming" -> containsAny(n,"SEEDS","WHEAT","FARMLAND","COMPOSTER","BONE_MEAL","SHEARS","SUGAR_CANE","PUMPKIN","MELON","HAY_BLOCK","EGG","MILK_BUCKET");
            case "aquatic" -> containsAny(n,"FISH","COD","SALMON","PUFFERFISH","TROPICAL","PRISMARINE","NAUTILUS","HEART_OF_THE_SEA","CONDUIT","CORAL","KELP","SEAGRASS","SPONGE");
            case "nether" -> containsAny(n,"NETHER","BLAZE","GHAST","MAGMA","PIGLIN","WITHER","SOUL_SAND","SOUL_SOIL","CRIMSON","WARPED","QUARTZ");
            case "end" -> containsAny(n,"END_STONE","END_CRYSTAL","CHORUS","PURPUR","SHULKER","ELYTRA","DRAGON");
            case "misc" -> !inCategory(m,"building") && !inCategory(m,"combat") && !inCategory(m,"tools")
                    && !inCategory(m,"food") && !inCategory(m,"nature") && !inCategory(m,"redstone")
                    && !inCategory(m,"transport") && !inCategory(m,"brewing") && !inCategory(m,"decoration")
                    && !inCategory(m,"minerals") && !inCategory(m,"utility") && !inCategory(m,"farming")
                    && !inCategory(m,"aquatic") && !inCategory(m,"nether") && !inCategory(m,"end");
            default -> true;
        };
    }
    private static boolean containsAny(String value, String... tokens) {
        for(String token:tokens) if(value.contains(token)) return true;
        return false;
    }
    private static String categoryName(String category) {
        return switch(category) {
            case "building" -> "Construcción"; case "combat" -> "Combate"; case "tools" -> "Herramientas";
            case "food" -> "Comida"; case "nature" -> "Naturaleza"; case "redstone" -> "Redstone";
            case "transport" -> "Transporte"; case "brewing" -> "Alquimia"; case "decoration" -> "Decoración";
            case "minerals" -> "Minerales"; case "utility" -> "Utilidad"; case "farming" -> "Agricultura";
            case "aquatic" -> "Acuáticos"; case "nether" -> "Nether"; case "end" -> "El End";
            case "misc" -> "Otros"; default -> "Todas";
        };
    }

    public void openCart(Player player) {
        CartState state = carts.computeIfAbsent(player.getUniqueId(), ignored -> new CartState());
        Holder holder = new Holder("cart", 0);
        Inventory inv = Bukkit.createInventory(holder, 54, "§5AETHERIUM §8» §0Tu carrito");
        holder.inventory = inv;
        int slot = 0;
        for (var entry : state.lines.entrySet()) {
            Material material = Material.matchMaterial(entry.getKey());
            if (material == null || material.isAir()) continue;
            inv.setItem(slot++, item(material, "§f" + pretty(material) + " §7x" + entry.getValue(),
                    List.of("§7Cantidad: §f" + entry.getValue(),
                            "§eClic izquierdo: §f+1",
                            "§eMayús + clic: §f+16",
                            "§cClic derecho: §f-1")));
        }
        inv.setItem(45, button(Material.ARROW, "§eVolver a la tienda", List.of()));
        inv.setItem(49, button(Material.EMERALD, "§aConfirmar compra", List.of(
                "§7El servidor recalculará todos los precios.",
                "§7El cobro y las entregas se guardan juntos.",
                "§ePulsa para pagar el carrito completo")));
        inv.setItem(53, button(Material.BARRIER, "§cVaciar carrito", List.of()));
        player.openInventory(inv);
        refreshCartTotal(player, holder);
    }

    private void refreshCartTotal(Player player, Holder holder) {
        Map<String, Long> snapshot = new LinkedHashMap<>(carts.get(player.getUniqueId()).lines);
        if (snapshot.isEmpty()) return;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long total = 0;
            try {
                for (var line : snapshot.entrySet()) total = Math.addExact(total,
                        market.quote(SHOP, line.getKey(), line.getValue()).totalPriceAc());
                long finalTotal = total;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder() != holder) return;
                    holder.inventory.setItem(49, button(Material.EMERALD, "§aConfirmar compra · " + finalTotal + " AC",
                            List.of("§7Total calculado por el servidor", "§7Saldo y stock se validan al pagar",
                                    "§ePulsa para confirmar")));
                });
            } catch (Exception ex) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == holder)
                        holder.inventory.setItem(49, button(Material.REDSTONE, "§cNo se pudo cotizar",
                                List.of("§7" + safe(ex.getMessage()), "§eVuelve a abrir el carrito")));
                });
            }
        });
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder holder)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        int slot = event.getRawSlot();
        CartState state = carts.computeIfAbsent(player.getUniqueId(), ignored -> new CartState());
        if (holder.mode.equals("categories")) {
            String[] keys={"building","combat","tools","food","nature","redstone","transport","brewing","decoration","minerals","utility","farming","aquatic","nether","end","misc"};
            if(slot>=0&&slot<keys.length){openCatalog(player,0,keys[slot],"",false);return;}
            if(slot==49){openCatalog(player,0);return;}
            return;
        }
        if (holder.mode.equals("history")) { if(slot==49) openCatalog(player,0); return; }
        if (holder.mode.equals("catalog")) {
            if (slot == 45) { openCatalog(player, holder.page - 1, holder.category, holder.query, holder.favoritesOnly); return; }
            if (slot == 46) { openCategories(player, holder); return; }
            if (slot == 47) { openFavorites(player); return; }
            if (slot == 48) { player.closeInventory(); player.sendMessage("§eBusca objetos con §f/tienda buscar <texto>§e."); return; }
            if (slot == 49) { openCart(player); return; }
            if (slot == 50) { openHistory(player); return; }
            if (slot == 53) { openCatalog(player, holder.page + 1, holder.category, holder.query, holder.favoritesOnly); return; }
            if (slot < 0 || slot >= PAGE_SIZE) return;
            List<Material> filtered = catalog.stream()
                    .filter(m -> holder.category.equals("all") || inCategory(m, holder.category))
                    .filter(m -> holder.query.isBlank() || m.name().toLowerCase(java.util.Locale.ROOT).contains(holder.query) || pretty(m).toLowerCase(java.util.Locale.ROOT).contains(holder.query))
                    .filter(m -> !holder.favoritesOnly || holder.favoriteSnapshot.contains(m.name())).toList();
            int index = holder.page * PAGE_SIZE + slot;
            if (index >= filtered.size()) return;
            Material material = filtered.get(index);
            if (event.getClick() == ClickType.MIDDLE) {
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        boolean wasFavorite = holder.favoriteSnapshot.contains(material.name());
                        market.setFavorite(player.getUniqueId(), material.name(), !wasFavorite);
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if(player.isOnline()) player.sendMessage(!wasFavorite?"§d★ Añadido a favoritos.":"§7Quitado de favoritos.");
                            openCatalog(player,holder.page,holder.category,holder.query,holder.favoritesOnly);
                        });
                    } catch(Exception ex) { Bukkit.getScheduler().runTask(plugin,()->player.sendMessage("§cNo se pudo guardar el favorito.")); }
                });
                return;
            }
            adjust(state, material, event.getClick(), player);
            return;
        }
        if (slot == 45) { openCatalog(player, 0); return; }
        if (slot == 53) { state.lines.clear(); state.operationId=null; openCart(player); return; }
        if (slot == 49) { checkout(player, state); return; }
        if (slot >= 0 && slot < PAGE_SIZE) {
            List<String> keys = new ArrayList<>(state.lines.keySet());
            if (slot < keys.size()) {
                Material material = Material.matchMaterial(keys.get(slot));
                if (material != null) adjust(state, material, event.getClick(), player);
                openCart(player);
            }
        }
    }

    private void adjust(CartState state, Material material, ClickType click, Player player) {
        long current = state.lines.getOrDefault(material.name(), 0L);
        long delta = click.isRightClick() ? -1 : click.isShiftClick() ? 16 : 1;
        long next = Math.max(0, Math.min(material.getMaxStackSize(), current + delta));
        if (next == 0) state.lines.remove(material.name()); else state.lines.put(material.name(), next);
        player.sendMessage("§7Carrito: §f" + pretty(material) + " x" + next + " §8(" + state.lines.size() + " tipos)");
    }

    private void checkout(Player player, CartState state) {
        if (state.lines.isEmpty()) { player.sendMessage("§7Tu carrito está vacío."); return; }
        Map<String, Long> lines = new LinkedHashMap<>(state.lines);
        if (state.operationId == null) state.operationId = UUID.randomUUID();
        UUID operationId = state.operationId;
        player.closeInventory();
        player.sendMessage("§eProcesando tu carrito de " + lines.size() + " tipos de objetos...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<NpcMarketApi.Purchase> receipts = market.purchaseCart(player.getUniqueId(), SHOP, lines, operationId);
                long total = receipts.stream().mapToLong(NpcMarketApi.Purchase::totalPriceAc).reduce(0L, Math::addExact);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    state.lines.clear();
                    state.operationId = null;
                    if (player.isOnline()) player.sendMessage("§aCompra completa: §e" + receipts.size()
                            + " artículos · " + total + " AC§a. Usa §e/tienda reclamar§a para recibirlos.");
                });
            } catch (Exception ex) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) {
                        player.sendMessage("§cCarrito no comprado: " + safe(ex.getMessage()));
                        openCart(player);
                    }
                });
            }
        });
    }

    @EventHandler public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player && event.getInventory().getHolder() instanceof Holder holder) {
            // Cart persists when switching between catalog and cart; it is cleared only after checkout success.
        }
    }

    private static ItemStack button(Material material, String name, List<String> lore) { return item(material, name, lore); }
    private static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) { meta.setDisplayName(name); meta.setLore(lore); stack.setItemMeta(meta); }
        return stack;
    }
    private static String pretty(Material material) {
        String[] words = material.name().toLowerCase(java.util.Locale.ROOT).split("_");
        StringBuilder out = new StringBuilder();
        for (String word : words) { if (out.length() > 0) out.append(' '); out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1)); }
        return out.toString();
    }
    private static String safe(String message) { return message == null ? "Error inesperado." : message.substring(0, Math.min(100, message.length())); }
    private static boolean adminOnly(Material material) {
        return switch (material) {
            case BARRIER, COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, REPEATING_COMMAND_BLOCK, STRUCTURE_BLOCK,
                    JIGSAW, STRUCTURE_VOID, LIGHT, DEBUG_STICK, SPAWNER, END_PORTAL_FRAME, BEDROCK,
                    REINFORCED_DEEPSLATE, KNOWLEDGE_BOOK, COMMAND_BLOCK_MINECART -> true;
            default -> false;
        };
    }
    private static final class CartState { private final Map<String, Long> lines = new LinkedHashMap<>(); private UUID operationId; }
    private static final class Holder implements InventoryHolder {
        private final String mode; private final int page; private final String category; private final String query;
        private final boolean favoritesOnly; private Set<String> favoriteSnapshot = Set.of(); private Inventory inventory;
        private Holder(String mode, int page) { this(mode, page, "all", "", false); }
        private Holder(String mode, int page, String category, String query, boolean favoritesOnly) {
            this.mode = mode; this.page = page; this.category = category; this.query = query; this.favoritesOnly = favoritesOnly;
        }
        @Override public Inventory getInventory() { return inventory; }
    }
}

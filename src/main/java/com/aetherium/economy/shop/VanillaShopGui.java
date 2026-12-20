package com.aetherium.economy.shop;

import java.util.ArrayList;
import java.util.Comparator;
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

    private void openCatalog(Player player, int page) {
        int pages = Math.max(1, (catalog.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, pages - 1));
        Holder holder = new Holder("catalog", safePage);
        Inventory inv = Bukkit.createInventory(holder, 54, "§5AETHERIUM §8» §0Tienda vanilla");
        holder.inventory = inv;
        int start = safePage * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE && start + i < catalog.size(); i++) {
            Material material = catalog.get(start + i);
            inv.setItem(i, item(material, "§f" + pretty(material), List.of(
                    "§7Artículo vanilla de Minecraft",
                    "§eClic izquierdo: §f+1 al carrito",
                    "§eMayús + clic: §f+16 al carrito",
                    "§cClic derecho: §fquitar 1 del carrito")));
        }
        inv.setItem(45, button(Material.ARROW, "§ePágina anterior", List.of("§7" + (safePage + 1) + " / " + pages)));
        inv.setItem(49, button(Material.CHEST, "§6Ver carrito", List.of("§7Artículos: " + carts.get(player.getUniqueId()).lines.size(),
                "§ePulsa para revisar y confirmar")));
        inv.setItem(53, button(Material.ARROW, "§ePágina siguiente", List.of("§7" + (safePage + 1) + " / " + pages)));
        player.openInventory(inv);
    }

    private void openCart(Player player) {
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
        if (holder.mode.equals("catalog")) {
            if (slot == 45) { openCatalog(player, holder.page - 1); return; }
            if (slot == 49) { openCart(player); return; }
            if (slot == 53) { openCatalog(player, holder.page + 1); return; }
            if (slot < 0 || slot >= PAGE_SIZE) return;
            int index = holder.page * PAGE_SIZE + slot;
            if (index >= catalog.size()) return;
            adjust(state, catalog.get(index), event.getClick(), player);
            return;
        }
        if (slot == 45) { openCatalog(player, 0); return; }
        if (slot == 53) { state.lines.clear(); openCart(player); return; }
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
        private final String mode; private final int page; private Inventory inventory;
        private Holder(String mode, int page) { this.mode = mode; this.page = page; }
        @Override public Inventory getInventory() { return inventory; }
    }
}

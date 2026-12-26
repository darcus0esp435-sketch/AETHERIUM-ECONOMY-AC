package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.market.PlayerMarketService;
import com.aetherium.economy.service.AmountParser;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * /mercado vender <precio_total> | ver [página] | mis | comprar <id> | cancelar <id> | reclamar.
 * El objeto se saca de la mano ANTES de tocar la base de datos y vuelve al jugador si algo falla.
 */
public final class MarketCommands {
    private final AetheriumEconomyPlugin plugin;
    private final PlayerMarketService market;
    private final CoinItems coinItems;
    private final long durationMillis;

    public MarketCommands(AetheriumEconomyPlugin plugin, PlayerMarketService market, CoinItems coinItems, long durationHours) {
        this.plugin = plugin; this.market = market; this.coinItems = coinItems; this.durationMillis = durationHours * 3_600_000L;
    }

    public boolean handle(CommandSender sender, Command command, String[] args) {
        if (!command.getName().equalsIgnoreCase("mercado")) return false;
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
        String sub = args.length == 0 ? "ver" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "vender" -> sell(player, args);
            case "ver" -> {
                int page = 1;
                if (args.length >= 2) { try { page = Math.max(1, Integer.parseInt(args[1])); } catch (NumberFormatException ignored) { } }
                final int p = page;
                run(player, () -> list(market.browse(8, (p - 1) * 8), "§6Mercado §7(página " + p + ", /mercado ver " + (p + 1) + ")"));
            }
            case "mis" -> run(player, () -> list(market.mine(player.getUniqueId()), "§6Tus ofertas activas"));
            case "comprar", "cancelar" -> {
                if (args.length != 2) { player.sendMessage("§eUso: /mercado " + sub + " <id>"); return true; }
                final long id;
                try { id = Long.parseLong(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cId inválido."); return true; }
                UUID me = player.getUniqueId();
                if (sub.equals("comprar")) run(player, () -> {
                    var sale = market.buy(me, id);
                    return "§aComprado por §e" + sale.priceAc() + " AC§a. Usa §f/mercado reclamar §apara recibir el objeto.";
                });
                else run(player, () -> { market.cancel(me, id); return "§aOferta cancelada. Usa §f/mercado reclamar §apara recuperar el objeto."; });
            }
            case "reclamar" -> claim(player);
            default -> player.sendMessage("§eUso: /mercado vender <precio_total> | ver [página] | mis | comprar <id> | cancelar <id> | reclamar");
        }
        return true;
    }

    private String list(List<PlayerMarketService.Listing> listings, String title) {
        if (listings.isEmpty()) return title + "\n§7No hay ofertas.";
        StringBuilder sb = new StringBuilder(title);
        for (var l : listings) sb.append("\n§8#").append(l.id()).append(" §f").append(l.label()).append(" x").append(l.quantity())
                .append(" §8- §e").append(l.priceAc()).append(" AC");
        return sb.toString();
    }

    private void sell(Player player, String[] args) {
        if (args.length != 2) { player.sendMessage("§eUso: /mercado vender <precio_total_AC>  (vende lo que llevas en la mano)"); return; }
        final long price;
        try { price = AmountParser.parse(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cPrecio inválido."); return; }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.getType().isAir()) { player.sendMessage("§cTienes que llevar el objeto en la mano."); return; }
        if (coinItems.isCoin(hand)) { player.sendMessage("§cLas monedas físicas no se venden en el mercado: se canjean con /depositar."); return; }
        final ItemStack item = hand.clone();
        final byte[] blob = item.serializeAsBytes();
        final String label = labelOf(item);
        final UUID id = player.getUniqueId();
        player.getInventory().setItemInMainHand(null);          // el objeto sale del inventario antes de publicar
        async(() -> {
            try {
                long listing = market.list(id, blob, label, item.getAmount(), price, durationMillis);
                sync(() -> player.sendMessage("§aOferta §f#" + listing + " §apublicada por §e" + price + " AC §7(impuesto " + market.taxBps() / 100.0 + " % al vender)."));
            } catch (Exception ex) {
                String msg = ex instanceof IllegalStateException || ex instanceof IllegalArgumentException ? ex.getMessage() : "error del mercado";
                if (!(ex instanceof IllegalStateException || ex instanceof IllegalArgumentException)) plugin.getLogger().warning("Error al publicar oferta de " + id + ": " + ex.getMessage());
                sync(() -> { giveOrDrop(player, item); player.sendMessage("§cNo se publicó: " + msg + ". Se te devolvió el objeto."); });
            }
        });
    }

    private void claim(Player player) {
        final UUID id = player.getUniqueId();
        async(() -> {
            try {
                var pending = market.pending(id);
                if (pending.isEmpty()) { sync(() -> player.sendMessage("§7No tienes objetos pendientes.")); return; }
                List<PlayerMarketService.Claimable> won = new ArrayList<>();
                for (var c : pending) if (market.claim(id, c.id())) won.add(c);     // claim-first: solo una entrega por objeto
                sync(() -> deliver(player, won));
            } catch (Exception ex) {
                plugin.getLogger().warning("Error al reclamar del mercado " + id + ": " + ex.getMessage());
                sync(() -> player.sendMessage("§cError del mercado. Inténtalo nuevamente."));
            }
        });
    }

    /** Hilo principal. Lo que no cabe se libera en la base de datos para reclamarlo luego. */
    private void deliver(Player player, List<PlayerMarketService.Claimable> claimed) {
        List<Long> release = new ArrayList<>();
        int given = 0;
        for (var c : claimed) {
            boolean ok = false;
            try {
                ItemStack item = ItemStack.deserializeBytes(c.blob());
                if (player.isOnline() && player.getInventory().firstEmpty() != -1) { player.getInventory().addItem(item); ok = true; }
            } catch (RuntimeException ex) {
                plugin.getLogger().severe("Objeto de mercado ilegible (listing " + c.id() + "): " + ex.getMessage());
            }
            if (ok) given++; else release.add(c.id());
        }
        if (player.isOnline()) player.sendMessage(given > 0 ? "§aRecibiste " + given + " objeto(s) del mercado." : "§7No se pudo entregar nada ahora.");
        if (!release.isEmpty()) {
            if (player.isOnline()) player.sendMessage("§e" + release.size() + " objeto(s) siguen pendientes (inventario lleno). Haz espacio y usa /mercado reclamar.");
            UUID id = player.getUniqueId();
            async(() -> { for (long listing : release) { try { market.releaseClaim(id, listing); } catch (Exception ex) {
                plugin.getLogger().severe("No se pudo liberar el reclamo " + listing + ": " + ex.getMessage()); } } });
        }
    }

    private static void giveOrDrop(Player player, ItemStack item) {
        if (!player.isOnline()) return;
        player.getInventory().addItem(item).values().forEach(rest -> player.getWorld().dropItemNaturally(player.getLocation(), rest));
    }

    private static String labelOf(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName())
            return PlainTextComponentSerializer.plainText().serialize(item.getItemMeta().displayName());
        return item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private interface Action { String call() throws Exception; }

    private void run(Player player, Action action) {
        async(() -> {
            String message;
            try { message = action.call(); }
            catch (IllegalArgumentException | IllegalStateException ex) { message = "§cNo se pudo: " + ex.getMessage(); }
            catch (Exception ex) { plugin.getLogger().warning("Error de mercado: " + ex.getMessage()); message = "§cError del mercado. Inténtalo nuevamente."; }
            final String out = message;
            sync(() -> player.sendMessage(out));
        });
    }

    private void async(Runnable r) { Bukkit.getScheduler().runTaskAsynchronously(plugin, r); }
    private void sync(Runnable r) { Bukkit.getScheduler().runTask(plugin, r); }
}

package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.auction.AuctionService;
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

/** /subasta crear <precio_inicial> [horas] | ver [página] | mis | pujar <id> <cantidad> | cancelar <id> | reclamar. */
public final class AuctionCommands {
    private final AetheriumEconomyPlugin plugin;
    private final AuctionService auctions;
    private final CoinItems coinItems;
    private final long defaultHours, maxHours;

    public AuctionCommands(AetheriumEconomyPlugin plugin, AuctionService auctions, CoinItems coinItems, long defaultHours, long maxHours) {
        this.plugin = plugin; this.auctions = auctions; this.coinItems = coinItems; this.defaultHours = defaultHours; this.maxHours = maxHours;
    }

    public boolean handle(CommandSender sender, Command command, String[] args) {
        if (!command.getName().equalsIgnoreCase("subasta")) return false;
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
        String sub = args.length == 0 ? "ver" : args[0].toLowerCase(Locale.ROOT);
        UUID me = player.getUniqueId();
        switch (sub) {
            case "crear" -> create(player, args);
            case "ver" -> {
                int page = 1;
                if (args.length >= 2) { try { page = Math.max(1, Integer.parseInt(args[1])); } catch (NumberFormatException ignored) { } }
                final int p = page;
                run(player, () -> render(auctions.browse(8, (p - 1) * 8), "§6Subastas §7(página " + p + ")"));
            }
            case "mis" -> run(player, () -> render(auctions.mine(me), "§6Tus subastas activas"));
            case "pujar" -> {
                if (args.length != 3) { player.sendMessage("§eUso: /subasta pujar <id> <cantidad_AC>"); return true; }
                final long id, amount;
                try { id = Long.parseLong(args[1]); amount = AmountParser.parse(args[2]); } catch (NumberFormatException ex) { player.sendMessage("§cId o cantidad inválidos."); return true; }
                run(player, () -> { auctions.bid(me, id, amount); return "§aPuja de §e" + amount + " AC §aregistrada (retenida hasta que te superen o termine)."; });
            }
            case "cancelar" -> {
                if (args.length != 2) { player.sendMessage("§eUso: /subasta cancelar <id>"); return true; }
                final long id;
                try { id = Long.parseLong(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cId inválido."); return true; }
                run(player, () -> { auctions.cancel(me, id); return "§aSubasta cancelada. Usa §f/subasta reclamar §apara recuperar el objeto."; });
            }
            case "reclamar" -> claim(player);
            default -> player.sendMessage("§eUso: /subasta crear <precio_inicial> [horas] | ver [página] | mis | pujar <id> <cantidad> | cancelar <id> | reclamar");
        }
        return true;
    }

    private String render(List<AuctionService.Auction> list, String title) {
        if (list.isEmpty()) return title + "\n§7No hay subastas.";
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder(title);
        for (var a : list) {
            long minutes = Math.max(0, (a.endsAt() - now) / 60_000L);
            long next = AuctionService.minimumBid(a.startPriceAc(), a.currentBidAc(), 0);
            sb.append("\n§8#").append(a.id()).append(" §f").append(a.label()).append(" x").append(a.quantity()).append(" §8- ")
              .append(a.currentBidAc() == 0 ? "§7sin pujas, desde §e" + next : "§7puja actual §e" + a.currentBidAc()).append(" AC §8- §7termina en ")
              .append(minutes / 60).append("h ").append(minutes % 60).append("m");
        }
        return sb.toString();
    }

    private void create(Player player, String[] args) {
        if (args.length < 2 || args.length > 3) { player.sendMessage("§eUso: /subasta crear <precio_inicial_AC> [horas]  (subasta lo que llevas en la mano)"); return; }
        final long price; long hours = defaultHours;
        try { price = AmountParser.parse(args[1]); if (args.length == 3) hours = Long.parseLong(args[2]); }
        catch (NumberFormatException ex) { player.sendMessage("§cPrecio u horas inválidos."); return; }
        if (hours < 1 || hours > maxHours) { player.sendMessage("§cLa duración debe estar entre 1 y " + maxHours + " horas."); return; }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.getType().isAir()) { player.sendMessage("§cTienes que llevar el objeto en la mano."); return; }
        if (coinItems.isCoin(hand)) { player.sendMessage("§cLas monedas físicas no se subastan: se canjean con /depositar."); return; }
        final ItemStack item = hand.clone();
        final byte[] blob = item.serializeAsBytes();
        final String label = item.hasItemMeta() && item.getItemMeta().hasDisplayName()
                ? PlainTextComponentSerializer.plainText().serialize(item.getItemMeta().displayName())
                : item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        final UUID id = player.getUniqueId(); final long millis = hours * 3_600_000L;
        player.getInventory().setItemInMainHand(null);
        async(() -> {
            try {
                long auction = auctions.create(id, blob, label, item.getAmount(), price, millis);
                sync(() -> player.sendMessage("§aSubasta §f#" + auction + " §acreada desde §e" + price + " AC §7(impuesto " + auctions.taxBps() / 100.0 + " % al cobrar)."));
            } catch (Exception ex) {
                boolean expected = ex instanceof IllegalStateException || ex instanceof IllegalArgumentException;
                if (!expected) plugin.getLogger().warning("Error al crear subasta de " + id + ": " + ex.getMessage());
                String msg = expected ? ex.getMessage() : "error de subastas";
                sync(() -> { if (player.isOnline()) player.getInventory().addItem(item).values().forEach(r -> player.getWorld().dropItemNaturally(player.getLocation(), r));
                    player.sendMessage("§cNo se creó: " + msg + ". Se te devolvió el objeto."); });
            }
        });
    }

    private void claim(Player player) {
        final UUID id = player.getUniqueId();
        async(() -> {
            try {
                var pending = auctions.pending(id);
                if (pending.isEmpty()) { sync(() -> player.sendMessage("§7No tienes objetos pendientes de subastas.")); return; }
                List<AuctionService.Claimable> won = new ArrayList<>();
                for (var c : pending) if (auctions.claim(id, c.id())) won.add(c);
                sync(() -> deliver(player, won));
            } catch (Exception ex) {
                plugin.getLogger().warning("Error al reclamar subasta " + id + ": " + ex.getMessage());
                sync(() -> player.sendMessage("§cError de subastas. Inténtalo nuevamente."));
            }
        });
    }

    private void deliver(Player player, List<AuctionService.Claimable> claimed) {
        List<Long> release = new ArrayList<>(); int given = 0;
        for (var c : claimed) {
            boolean ok = false;
            try {
                ItemStack item = ItemStack.deserializeBytes(c.blob());
                if (player.isOnline() && player.getInventory().firstEmpty() != -1) { player.getInventory().addItem(item); ok = true; }
            } catch (RuntimeException ex) { plugin.getLogger().severe("Objeto de subasta ilegible (id " + c.id() + "): " + ex.getMessage()); }
            if (ok) given++; else release.add(c.id());
        }
        if (player.isOnline()) player.sendMessage(given > 0 ? "§aRecibiste " + given + " objeto(s) de subastas." : "§7No se pudo entregar nada ahora.");
        if (!release.isEmpty()) {
            if (player.isOnline()) player.sendMessage("§e" + release.size() + " objeto(s) siguen pendientes. Haz espacio y usa /subasta reclamar.");
            UUID id = player.getUniqueId();
            async(() -> { for (long a : release) { try { auctions.releaseClaim(id, a); } catch (Exception ex) { plugin.getLogger().severe("No se pudo liberar el reclamo " + a + ": " + ex.getMessage()); } } });
        }
    }

    /** Tarea periódica (asíncrona): cierra subastas vencidas y avisa a vendedor y ganador si están conectados. */
    public void settleAndNotify() {
        try {
            for (var closed : auctions.settleDue()) sync(() -> {
                Player seller = Bukkit.getPlayer(closed.seller());
                if (closed.winner() == null) { if (seller != null) seller.sendMessage("§7Tu subasta #" + closed.id() + " terminó sin pujas. /subasta reclamar para recuperar el objeto."); return; }
                if (seller != null) seller.sendMessage("§aTu subasta #" + closed.id() + " se vendió: cobraste §e" + closed.netToSeller() + " AC §7(impuesto " + closed.taxAc() + ").");
                Player winner = Bukkit.getPlayer(closed.winner());
                if (winner != null) winner.sendMessage("§aGanaste la subasta #" + closed.id() + " por §e" + closed.priceAc() + " AC§a. Usa /subasta reclamar.");
            });
        } catch (Exception ex) { plugin.getLogger().warning("Error al cerrar subastas: " + ex.getMessage()); }
    }

    private interface Action { String call() throws Exception; }

    private void run(Player player, Action action) {
        async(() -> {
            String message;
            try { message = action.call(); }
            catch (IllegalArgumentException | IllegalStateException ex) { message = "§cNo se pudo: " + ex.getMessage(); }
            catch (Exception ex) { plugin.getLogger().warning("Error de subastas: " + ex.getMessage()); message = "§cError de subastas. Inténtalo nuevamente."; }
            final String out = message;
            sync(() -> player.sendMessage(out));
        });
    }
    private void async(Runnable r) { Bukkit.getScheduler().runTaskAsynchronously(plugin, r); }
    private void sync(Runnable r) { Bukkit.getScheduler().runTask(plugin, r); }
}

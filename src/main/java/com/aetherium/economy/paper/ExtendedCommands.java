package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.admin.EconomyPermissions;
import com.aetherium.economy.admin.IntegrityService;
import com.aetherium.economy.coins.CoinException;
import com.aetherium.economy.coins.CoinService;
import com.aetherium.economy.service.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Comandos de monedas físicas y administración. Toda E/S de base de datos ocurre fuera del hilo principal. */
public final class ExtendedCommands {
    private final AetheriumEconomyPlugin plugin;
    private final CoinService coins;
    private final AdminEconomyService admin;
    private final IntegrityService integrity;
    private final CoinItems items;
    private final File backupDir;

    public ExtendedCommands(AetheriumEconomyPlugin plugin, CoinService coins, AdminEconomyService admin,
                            IntegrityService integrity, CoinItems items, File backupDir) {
        this.plugin = plugin; this.coins = coins; this.admin = admin; this.integrity = integrity;
        this.items = items; this.backupDir = backupDir;
    }

    /** @return true si el comando fue gestionado aquí. */
    public boolean handle(CommandSender sender, Command command, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        switch (name) {
            case "retirar": withdraw(sender, args); return true;
            case "depositar": deposit(sender); return true;
            case "economia":
                if (args.length == 0) return false;
                return switch (args[0].toLowerCase(Locale.ROOT)) {
                    case "dar" -> { adjust(sender, args, true); yield true; }
                    case "quitar" -> { adjust(sender, args, false); yield true; }
                    case "bloquear" -> { freeze(sender, args, true); yield true; }
                    case "desbloquear" -> { freeze(sender, args, false); yield true; }
                    case "auditoria" -> { audit(sender, args); yield true; }
                    case "integridad" -> { integrity(sender); yield true; }
                    case "respaldo" -> { backup(sender); yield true; }
                    default -> false;
                };
            default: return false;
        }
    }

    private void sync(Runnable task) { Bukkit.getScheduler().runTask(plugin, task); }
    private void async(Runnable task) { Bukkit.getScheduler().runTaskAsynchronously(plugin, task); }
    private static AdminEconomyService.Actor actor(CommandSender sender) {
        String id = sender instanceof Player p ? "player:" + p.getName() + ":" + p.getUniqueId() : "console:" + sender.getName();
        return new AdminEconomyService.Actor(id, sender::hasPermission);
    }
    private static String message(Exception ex) { return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(); }

    // ---------------------------------------------------------------- /retirar
    private void withdraw(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return; }
        if (args.length != 1) { player.sendMessage("§eUso: /retirar <cantidad_AC>  (admite sufijos enteros: 1k, 10m, 3b)"); return; }
        final long amount;
        try { amount = AmountParser.parse(args[0]); } catch (NumberFormatException ex) { player.sendMessage("§cCantidad inválida."); return; }
        if (amount <= 0) { player.sendMessage("§cCantidad inválida."); return; }
        final UUID id = player.getUniqueId();
        async(() -> {
            try {
                List<CoinService.Token> tokens = coins.issue(id, amount);
                sync(() -> giveCoins(player, tokens));
            } catch (CoinException ex) {
                sync(() -> player.sendMessage(ex.reason() == CoinException.Reason.TOO_MANY_COINS
                        ? "§cEsa cantidad requiere demasiadas monedas; retira un monto más redondo o menor."
                        : "§cNo se pudo retirar: " + message(ex)));
            } catch (Exception ex) {
                sync(() -> player.sendMessage("§cRetiro cancelado: " + message(ex)));
            }
        });
    }

    /** Hilo principal. Si no caben (o el jugador se fue) las monedas se devuelven al saldo: nunca se pierden. */
    private void giveCoins(Player player, List<CoinService.Token> tokens) {
        int free = 0;
        if (player.isOnline()) for (ItemStack s : player.getInventory().getStorageContents()) if (s == null || s.getType().isAir()) free++;
        if (!player.isOnline() || free < tokens.size()) {
            if (player.isOnline()) player.sendMessage("§cNo tienes espacio (" + tokens.size() + " huecos). Se devolvió el dinero a tu saldo.");
            refund(player.getUniqueId(), tokens);
            return;
        }
        long total = 0;
        for (CoinService.Token token : tokens) {
            var leftover = player.getInventory().addItem(items.create(token));
            if (!leftover.isEmpty()) { refund(player.getUniqueId(), List.of(token)); continue; }
            total += token.valueAc();
        }
        player.sendMessage("§aRetiraste §e" + total + " AC §aen monedas físicas.");
    }

    private void refund(UUID account, List<CoinService.Token> tokens) {
        async(() -> {
            for (CoinService.Token token : tokens) {
                try { coins.redeem(account, token); }
                catch (Exception ex) { plugin.getLogger().severe("No se pudo devolver la moneda " + token.serial() + " (" + token.valueAc()
                        + " AC) a " + account + ": " + message(ex) + " — revisión administrativa necesaria"); }
            }
        });
    }

    // -------------------------------------------------------------- /depositar
    private void deposit(CommandSender sender) {
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return; }
        PlayerInventory inv = player.getInventory();
        List<ItemStack> taken = new ArrayList<>();
        List<CoinService.Token> tokens = new ArrayList<>();
        // Se retiran del inventario ANTES de tocar la base de datos: si algo falla se devuelven; así el mismo
        // objeto no puede canjearse y conservarse a la vez.
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack stack = inv.getItem(slot);
            var token = items.read(stack);
            if (token.isPresent()) { taken.add(stack); tokens.add(token.get()); inv.setItem(slot, null); }
        }
        if (tokens.isEmpty()) { player.sendMessage("§7No llevas monedas del sistema."); return; }
        final UUID id = player.getUniqueId();
        async(() -> {
            long credited = 0; int rejected = 0;
            List<ItemStack> giveBack = new ArrayList<>();
            for (int i = 0; i < tokens.size(); i++) {
                try { credited += coins.redeem(id, tokens.get(i)); }
                catch (Exception ex) { rejected++; giveBack.add(taken.get(i)); }
            }
            final long total = credited; final int bad = rejected;
            sync(() -> {
                if (!player.isOnline()) {
                    giveBack.forEach(s -> plugin.getLogger().warning("Moneda rechazada devuelta al suelo no posible (jugador desconectado): " + id));
                    return;
                }
                for (ItemStack s : giveBack) player.getInventory().addItem(s).values()
                        .forEach(rest -> player.getWorld().dropItemNaturally(player.getLocation(), rest));
                if (total > 0) player.sendMessage("§aDepositaste §e" + total + " AC§a.");
                if (bad > 0) player.sendMessage("§c" + bad + " objeto(s) no se pudieron canjear (inválidos, ya canjeados o cuenta bloqueada); se te devolvieron.");
            });
        });
    }

    // --------------------------------------------------------------- admin
    private OfflinePlayer resolve(CommandSender sender, String name) {
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(name);
        if (target == null) sender.sendMessage("§cJugador desconocido: " + name + " (debe haber entrado antes al servidor).");
        return target;
    }

    private void adjust(CommandSender sender, String[] args, boolean mint) {
        if (args.length < 4) { sender.sendMessage("§eUso: /economia " + (mint ? "dar" : "quitar") + " <jugador> <cantidad> <motivo...>"); return; }
        OfflinePlayer target = resolve(sender, args[1]); if (target == null) return;
        final long amount;
        try { amount = AmountParser.parse(args[2]); } catch (NumberFormatException ex) { sender.sendMessage("§cCantidad inválida."); return; }
        String reason = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
        var who = actor(sender);
        async(() -> {
            try {
                if (mint) admin.mint(who, target.getUniqueId(), amount, reason); else admin.burn(who, target.getUniqueId(), amount, reason);
                sync(() -> sender.sendMessage("§a" + (mint ? "Emitidos " : "Destruidos ") + "§e" + amount + " AC §a" + (mint ? "para " : "de ") + args[1] + " (auditado)."));
            } catch (SecurityException ex) { sync(() -> sender.sendMessage("§cNo tienes permiso para esta operación."));
            } catch (Exception ex) { sync(() -> sender.sendMessage("§cOperación rechazada: " + message(ex))); }
        });
    }

    private void freeze(CommandSender sender, String[] args, boolean frozen) {
        if (args.length < 3) { sender.sendMessage("§eUso: /economia " + (frozen ? "bloquear" : "desbloquear") + " <jugador> <motivo...>"); return; }
        OfflinePlayer target = resolve(sender, args[1]); if (target == null) return;
        String reason = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        var who = actor(sender);
        async(() -> {
            try { admin.setFrozen(who, target.getUniqueId(), frozen, reason);
                sync(() -> sender.sendMessage("§aCuenta de " + args[1] + (frozen ? " bloqueada." : " desbloqueada.")));
            } catch (SecurityException ex) { sync(() -> sender.sendMessage("§cNo tienes permiso para esta operación."));
            } catch (Exception ex) { sync(() -> sender.sendMessage("§cOperación rechazada: " + message(ex))); }
        });
    }

    private void audit(CommandSender sender, String[] args) {
        int limit = 10;
        if (args.length >= 2) { try { limit = Math.max(1, Math.min(50, Integer.parseInt(args[1]))); } catch (NumberFormatException ignored) { } }
        final int n = limit; var who = actor(sender);
        async(() -> {
            try { var entries = admin.auditLog(who, n);
                sync(() -> { sender.sendMessage("§6Auditoría económica (últimas " + entries.size() + "):");
                    for (var e : entries) sender.sendMessage("§7#" + e.id() + " §f" + e.createdAt() + " §e" + e.action() + " §f" + e.amountAc() + " AC §7por " + e.actor() + " §8— " + e.reason()); });
            } catch (SecurityException ex) { sync(() -> sender.sendMessage("§cNo tienes permiso para esta operación."));
            } catch (Exception ex) { sync(() -> sender.sendMessage("§cError: " + message(ex))); }
        });
    }

    private void integrity(CommandSender sender) {
        if (!sender.hasPermission(EconomyPermissions.INTEGRITY) && !sender.hasPermission(EconomyPermissions.ADMIN)) { sender.sendMessage("§cNo tienes permiso."); return; }
        async(() -> {
            try { var r = integrity.check();
                sync(() -> { sender.sendMessage((r.ok() ? "§aIntegridad correcta" : "§c¡DISCREPANCIA DETECTADA!") + " §7(diferencia " + r.difference() + " AC)");
                    sender.sendMessage("§7Cuentas: " + r.accounts() + " · En saldos: " + r.circulating() + " · En monedas físicas: " + r.outstandingCoins()
                            + " · Emitido: " + r.minted() + " · Destruido: " + r.burned()); });
            } catch (Exception ex) { sync(() -> sender.sendMessage("§cError: " + message(ex))); }
        });
    }

    private void backup(CommandSender sender) {
        if (!sender.hasPermission(EconomyPermissions.BACKUP) && !sender.hasPermission(EconomyPermissions.ADMIN)) { sender.sendMessage("§cNo tienes permiso."); return; }
        async(() -> {
            try { File file = plugin.runBackup();
                sync(() -> sender.sendMessage("§aRespaldo creado: §f" + file.getName()));
            } catch (Exception ex) { sync(() -> sender.sendMessage("§cRespaldo fallido: " + message(ex))); }
        });
    }

    public static String backupName() {
        return "economy-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".db";
    }
}

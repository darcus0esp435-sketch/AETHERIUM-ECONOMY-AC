package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.bank.BankService;
import com.aetherium.economy.service.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.UUID;

/** /banco [saldo] | depositar <cantidad> | retirar <cantidad>. La E/S de base de datos va fuera del hilo principal. */
public final class BankCommands {
    private final AetheriumEconomyPlugin plugin;
    private final BankService bank;
    private final com.aetherium.economy.service.EconomyService economy;

    public BankCommands(AetheriumEconomyPlugin plugin, BankService bank, com.aetherium.economy.service.EconomyService economy) { this.plugin = plugin; this.bank = bank; this.economy = economy; }

    public boolean handle(CommandSender sender, Command command, String[] args) {
        boolean wealth = command.getName().equalsIgnoreCase("patrimonio");
        if (!wealth && !command.getName().equalsIgnoreCase("banco")) return false;
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
        if (wealth) {
            UUID me = player.getUniqueId();
            run(player, () -> {
                long wallet = economy.getBalance(me), saved = bank.balance(me);
                return "§6Patrimonio §8» §fMonedero: §e" + wallet + " AC §8| §fBanco: §e" + saved + " AC §8| §fTotal: §a" + Math.addExact(wallet, saved) + " AC";
            });
            return true;
        }
        String sub = args.length == 0 ? "saldo" : args[0].toLowerCase(Locale.ROOT);
        UUID id = player.getUniqueId();
        switch (sub) {
            case "saldo" -> run(player, () -> {
                long balance = bank.balance(id);
                return "§6Banco §8» §fAhorros: §e" + balance + " AC";
            });
            case "depositar", "retirar" -> {
                if (args.length != 2) { player.sendMessage("§eUso: /banco " + sub + " <cantidad_AC>"); return true; }
                final long amount;
                try { amount = AmountParser.parse(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cCantidad inválida."); return true; }
                if (amount <= 0) { player.sendMessage("§cCantidad inválida."); return true; }
                boolean deposit = sub.equals("depositar");
                run(player, () -> {
                    long now = deposit ? bank.deposit(id, amount) : bank.withdraw(id, amount);
                    return "§a" + (deposit ? "Depositaste " : "Retiraste ") + "§e" + amount + " AC§a. Ahorros: §e" + now + " AC";
                });
            }
            default -> player.sendMessage("§eUso: /banco [saldo] | depositar <cantidad> | retirar <cantidad>");
        }
        return true;
    }

    private interface Action { String call() throws Exception; }

    private void run(Player player, Action action) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String message;
            try { message = action.call(); }
            catch (IllegalArgumentException | IllegalStateException ex) { message = "§cOperación rechazada: " + ex.getMessage(); }
            catch (Exception ex) { plugin.getLogger().warning("Error bancario de " + player.getUniqueId() + ": " + ex.getMessage()); message = "§cError del banco. Inténtalo nuevamente."; }
            final String out = message;
            Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage(out));
        });
    }
}

package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.company.CompanyService;
import com.aetherium.economy.service.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/** /empresa crear|info|lista|invitar|aceptar|salir|expulsar|ascender|degradar|depositar|retirar|pagar|disolver. */
public final class CompanyCommands {
    private final AetheriumEconomyPlugin plugin;
    private final CompanyService companies;

    public CompanyCommands(AetheriumEconomyPlugin plugin, CompanyService companies) { this.plugin = plugin; this.companies = companies; }

    private interface Action { String call() throws Exception; }

    public boolean handle(CommandSender sender, Command command, String[] args) {
        if (!command.getName().equalsIgnoreCase("empresa")) return false;
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        UUID me = player.getUniqueId();
        switch (sub) {
            case "crear" -> {
                if (args.length < 2) { player.sendMessage("§eUso: /empresa crear <nombre>"); return true; }
                String name = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                run(player, () -> { companies.create(me, name);
                    return "§aEmpresa §f" + name + " §afundada. Tarifa de fundación: §e" + companies.foundingFeeAc() + " AC §a(destruida)."; });
            }
            case "info" -> run(player, () -> {
                var c = companies.of(me);
                if (c == null) return "§7No perteneces a ninguna empresa. Crea una con §f/empresa crear <nombre>§7.";
                StringBuilder sb = new StringBuilder("§6Empresa §f" + c.name() + " §8- §7tesorería §e" + c.treasuryAc() + " AC §8- §7miembros " + c.members());
                for (var m : companies.members(me)) {
                    String n = Bukkit.getOfflinePlayer(m.player()).getName();
                    sb.append("\n§8 • §f").append(n == null ? m.player().toString().substring(0, 8) : n).append(" §7").append(m.role().name().toLowerCase(Locale.ROOT));
                }
                return sb.toString();
            });
            case "lista" -> run(player, () -> {
                var list = companies.list(10);
                if (list.isEmpty()) return "§7Todavía no hay empresas.";
                StringBuilder sb = new StringBuilder("§6Empresas recientes");
                for (var c : list) sb.append("\n§8 • §f").append(c.name()).append(" §7(").append(c.members()).append(" miembros)");
                return sb.toString();
            });
            case "invitar" -> withTarget(player, args, (t) -> { companies.invite(me, t.getUniqueId());
                var c = companies.of(me);
                Bukkit.getScheduler().runTask(plugin, () -> t.sendMessage("§6" + player.getName() + " §ete invitó a la empresa §f" + c.name() + "§e. Acepta con §f/empresa aceptar " + c.name()));
                return "§aInvitación enviada a " + t.getName() + "."; });
            case "aceptar" -> {
                if (args.length < 2) { player.sendMessage("§eUso: /empresa aceptar <nombre>"); return true; }
                String name = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                run(player, () -> "§aTe uniste a §f" + companies.accept(me, name).name() + "§a.");
            }
            case "salir" -> run(player, () -> { companies.leave(me); return "§7Saliste de la empresa."; });
            case "expulsar" -> withTarget(player, args, t -> { companies.kick(me, t.getUniqueId()); return "§7" + t.getName() + " fue expulsado."; });
            case "ascender" -> withTarget(player, args, t -> { companies.setRole(me, t.getUniqueId(), CompanyService.Role.MANAGER); return "§a" + t.getName() + " ahora es gerente."; });
            case "degradar" -> withTarget(player, args, t -> { companies.setRole(me, t.getUniqueId(), CompanyService.Role.MEMBER); return "§7" + t.getName() + " vuelve a ser miembro."; });
            case "depositar", "retirar" -> {
                if (args.length != 2) { player.sendMessage("§eUso: /empresa " + sub + " <cantidad>"); return true; }
                final long amount;
                try { amount = AmountParser.parse(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cCantidad inválida."); return true; }
                boolean dep = sub.equals("depositar");
                run(player, () -> { long t = dep ? companies.deposit(me, amount) : companies.withdraw(me, amount);
                    return (dep ? "§aDepositaste §e" : "§aRetiraste §e") + amount + " AC§a. Tesorería: §e" + t + " AC§a."; });
            }
            case "pagar" -> {
                if (args.length != 3) { player.sendMessage("§eUso: /empresa pagar <jugador> <cantidad>"); return true; }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) { player.sendMessage("§cEse jugador no está conectado."); return true; }
                final long amount;
                try { amount = AmountParser.parse(args[2]); } catch (NumberFormatException ex) { player.sendMessage("§cCantidad inválida."); return true; }
                run(player, () -> { companies.pay(me, target.getUniqueId(), amount);
                    Bukkit.getScheduler().runTask(plugin, () -> target.sendMessage("§aTu empresa te pagó §e" + amount + " AC§a."));
                    return "§aPagaste §e" + amount + " AC §aa " + target.getName() + " desde la tesorería."; });
            }
            case "disolver" -> {
                if (args.length != 2 || !args[1].equalsIgnoreCase("confirmar")) { player.sendMessage("§eEsto borra la empresa y te devuelve la tesorería. Confirma con §f/empresa disolver confirmar"); return true; }
                run(player, () -> "§7Empresa disuelta. Recuperaste §e" + companies.dissolve(me) + " AC§7.");
            }
            default -> player.sendMessage("§eUso: /empresa crear|info|lista|invitar|aceptar|salir|expulsar|ascender|degradar|depositar|retirar|pagar|disolver");
        }
        return true;
    }

    private interface TargetAction { String call(Player target) throws Exception; }

    private void withTarget(Player player, String[] args, TargetAction action) {
        if (args.length != 2) { player.sendMessage("§eUso: /empresa " + args[0].toLowerCase(Locale.ROOT) + " <jugador>"); return; }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) { player.sendMessage("§cEse jugador no está conectado."); return; }
        run(player, () -> action.call(target));
    }

    private void run(Player player, Action action) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String message;
            try { message = action.call(); }
            catch (IllegalArgumentException | IllegalStateException ex) { message = "§cNo se pudo: " + ex.getMessage(); }
            catch (Exception ex) { plugin.getLogger().warning("Error de empresas: " + ex.getMessage()); message = "§cError de empresas. Inténtalo nuevamente."; }
            final String out = message;
            Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage(out));
        });
    }
}

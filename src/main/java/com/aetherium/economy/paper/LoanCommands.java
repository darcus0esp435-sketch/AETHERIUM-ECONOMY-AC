package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.loan.LoanService;
import com.aetherium.economy.service.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.UUID;

/** /prestamo ofrecer <jugador> <monto> <interés%> <días> | mis | aceptar|rechazar|cancelar <id> | pagar <id> <monto> | cobrar <id>. */
public final class LoanCommands {
    private final AetheriumEconomyPlugin plugin;
    private final LoanService loans;

    public LoanCommands(AetheriumEconomyPlugin plugin, LoanService loans) { this.plugin = plugin; this.loans = loans; }

    private interface Action { String call() throws Exception; }

    public boolean handle(CommandSender sender, Command command, String[] args) {
        if (!command.getName().equalsIgnoreCase("prestamo")) return false;
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
        String sub = args.length == 0 ? "mis" : args[0].toLowerCase(Locale.ROOT);
        UUID me = player.getUniqueId();
        try {
            switch (sub) {
                case "ofrecer" -> {
                    if (args.length != 5) { player.sendMessage("§eUso: /prestamo ofrecer <jugador> <monto_AC> <interés_%> <días>"); return true; }
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) { player.sendMessage("§cEse jugador no está conectado."); return true; }
                    long amount = AmountParser.parse(args[2]);
                    int bps = Math.toIntExact(Math.round(Double.parseDouble(args[3].replace(',', '.')) * 100));
                    int days = Integer.parseInt(args[4]);
                    run(player, () -> { long id = loans.offer(me, target.getUniqueId(), amount, bps, days);
                        long total = amount + LoanService.interestFor(amount, bps);
                        Bukkit.getScheduler().runTask(plugin, () -> target.sendMessage("§6" + player.getName() + " §ete ofrece un préstamo §f#" + id + "§e: recibes §f" + amount
                                + " AC §ey devuelves §f" + total + " AC §een " + days + " días. §7/prestamo aceptar " + id + " §8| §7/prestamo rechazar " + id));
                        return "§aOferta §f#" + id + " §aenviada. Retuvimos §e" + amount + " AC §ade tu saldo hasta que responda (o venza)."; });
                }
                case "mis" -> run(player, () -> {
                    var list = loans.mine(me);
                    if (list.isEmpty()) return "§7No tienes préstamos activos.";
                    StringBuilder sb = new StringBuilder("§6Tus préstamos");
                    long now = System.currentTimeMillis();
                    for (var l : list) {
                        String role = l.lender().equals(me) ? "§b[prestaste]" : "§d[debes]";
                        sb.append("\n§8#").append(l.id()).append(' ').append(role).append(" §e").append(l.principalAc()).append(" AC §7→ pendiente §e")
                                .append(l.status().equals("OFFERED") ? l.totalDueAc() : l.remainingAc()).append(" AC §7").append(l.status().toLowerCase(Locale.ROOT));
                        if (l.dueAt() > 0) sb.append(l.dueAt() <= now ? " §c(vencido)" : " §7(vence en " + Math.max(1, (l.dueAt() - now) / 3_600_000L) + " h)");
                    }
                    return sb.toString();
                });
                case "aceptar" -> byId(player, args, id -> { loans.accept(me, id); return "§aPréstamo aceptado: ya tienes el capital. Págalo con §f/prestamo pagar " + id + " <monto>§a."; });
                case "rechazar", "cancelar" -> byId(player, args, id -> { loans.closeOffer(me, id); return "§7Oferta cerrada; el capital volvió al prestamista."; });
                case "pagar" -> {
                    if (args.length != 3) { player.sendMessage("§eUso: /prestamo pagar <id> <monto>"); return true; }
                    long id = Long.parseLong(args[1]), amount = AmountParser.parse(args[2]);
                    run(player, () -> { long left = loans.repay(me, id, amount); return left == 0 ? "§aDeuda saldada." : "§aPago hecho. Te quedan §e" + left + " AC§a por pagar."; });
                }
                case "cobrar" -> byId(player, args, id -> "§aCobraste §e" + loans.collect(me, id) + " AC §adel saldo del deudor.");
                default -> player.sendMessage("§eUso: /prestamo ofrecer|mis|aceptar|rechazar|cancelar|pagar|cobrar");
            }
        } catch (NumberFormatException | ArithmeticException ex) { player.sendMessage("§cNúmero inválido."); }
        return true;
    }

    private interface IdAction { String call(long id) throws Exception; }

    private void byId(Player player, String[] args, IdAction action) {
        if (args.length != 2) { player.sendMessage("§eUso: /prestamo " + args[0].toLowerCase(Locale.ROOT) + " <id>"); return; }
        final long id;
        try { id = Long.parseLong(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cId inválido."); return; }
        run(player, () -> action.call(id));
    }

    /** Tarea periódica (asíncrona): vence ofertas sin respuesta y avisa al prestamista si está conectado. */
    public void settleAndNotify() {
        try {
            for (var e : loans.settleDue()) Bukkit.getScheduler().runTask(plugin, () -> {
                Player lender = Bukkit.getPlayer(e.lender());
                if (lender != null) lender.sendMessage("§7Tu oferta de préstamo #" + e.id() + " venció sin respuesta; se te devolvieron §e" + e.amountAc() + " AC§7.");
            });
        } catch (Exception ex) { plugin.getLogger().warning("Error al procesar préstamos: " + ex.getMessage()); }
    }

    private void run(Player player, Action action) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String message;
            try { message = action.call(); }
            catch (IllegalArgumentException | IllegalStateException ex) { message = "§cNo se pudo: " + ex.getMessage(); }
            catch (Exception ex) { plugin.getLogger().warning("Error de préstamos: " + ex.getMessage()); message = "§cError de préstamos. Inténtalo nuevamente."; }
            final String out = message;
            Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage(out));
        });
    }
}

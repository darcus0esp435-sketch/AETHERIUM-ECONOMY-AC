package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.contract.ContractService;
import com.aetherium.economy.service.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /contrato crear <recompensa> <descripción...> | ver [pág] | mis | aceptar|entregar|abandonar|aprobar|rechazar|cancelar <id>. */
public final class ContractCommands {
    private static final long OPEN_HOURS = 168;
    private final AetheriumEconomyPlugin plugin;
    private final ContractService contracts;

    public ContractCommands(AetheriumEconomyPlugin plugin, ContractService contracts) { this.plugin = plugin; this.contracts = contracts; }

    private interface Action { String call() throws Exception; }
    private interface IdAction { String call(UUID me, long id) throws Exception; }

    public boolean handle(CommandSender sender, Command command, String[] args) {
        if (!command.getName().equalsIgnoreCase("contrato")) return false;
        if (!(sender instanceof Player player)) { sender.sendMessage("Solo jugadores."); return true; }
        String sub = args.length == 0 ? "ver" : args[0].toLowerCase(Locale.ROOT);
        UUID me = player.getUniqueId();
        switch (sub) {
            case "crear" -> {
                if (args.length < 3) { player.sendMessage("§eUso: /contrato crear <recompensa_AC> <descripción...>"); return true; }
                final long reward;
                try { reward = AmountParser.parse(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cRecompensa inválida."); return true; }
                String text = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                run(player, () -> { long id = contracts.create(me, text, reward, OPEN_HOURS * 3_600_000L);
                    return "§aContrato §f#" + id + " §apublicado. Retuvimos §e" + reward + " AC §ade tu saldo; se devuelve si nadie lo cumple."; });
            }
            case "ver" -> {
                int page = 1;
                if (args.length >= 2) { try { page = Math.max(1, Integer.parseInt(args[1])); } catch (NumberFormatException ignored) { } }
                final int p = page;
                run(player, () -> render(contracts.browse(8, (p - 1) * 8), "§6Contratos abiertos §7(página " + p + ")", me));
            }
            case "mis" -> run(player, () -> render(contracts.mine(me), "§6Tus contratos activos", me));
            case "aceptar" -> byId(player, args, (u, id) -> { contracts.accept(u, id); return "§aContrato aceptado. Entrega con §f/contrato entregar " + id + "§a antes de que venza el plazo."; });
            case "entregar" -> byId(player, args, (u, id) -> { contracts.submit(u, id); return "§aEntrega enviada. El empleador debe aprobarla (si no responde, se aprueba sola)."; });
            case "abandonar" -> byId(player, args, (u, id) -> { contracts.abandon(u, id); return "§7Abandonaste el contrato; vuelve a estar abierto."; });
            case "aprobar" -> byId(player, args, (u, id) -> "§aEntrega aprobada. El trabajador cobró §e" + contracts.approve(u, id) + " AC§a.");
            case "rechazar" -> byId(player, args, (u, id) -> { contracts.reject(u, id); return "§7Entrega rechazada; el trabajador puede corregirla."; });
            case "cancelar" -> byId(player, args, (u, id) -> { contracts.cancel(u, id); return "§aContrato cancelado; recompensa devuelta a tu saldo."; });
            default -> player.sendMessage("§eUso: /contrato crear <recompensa> <descripción> | ver | mis | aceptar|entregar|abandonar|aprobar|rechazar|cancelar <id>");
        }
        return true;
    }

    private void byId(Player player, String[] args, IdAction action) {
        if (args.length != 2) { player.sendMessage("§eUso: /contrato " + args[0].toLowerCase(Locale.ROOT) + " <id>"); return; }
        final long id;
        try { id = Long.parseLong(args[1]); } catch (NumberFormatException ex) { player.sendMessage("§cId inválido."); return; }
        UUID me = player.getUniqueId();
        run(player, () -> action.call(me, id));
    }

    private String render(List<ContractService.Contract> list, String title, UUID me) {
        if (list.isEmpty()) return title + "\n§7No hay contratos.";
        StringBuilder sb = new StringBuilder(title);
        for (var c : list) {
            String role = c.employer().equals(me) ? "§b[empleador]" : me.equals(c.worker()) ? "§d[trabajador]" : "";
            sb.append("\n§8#").append(c.id()).append(" §f").append(c.description()).append(" §8- §e").append(c.rewardAc()).append(" AC §7").append(c.status().toLowerCase(Locale.ROOT)).append(' ').append(role);
        }
        return sb.toString();
    }

    /** Tarea periódica (asíncrona): vence contratos, reembolsa y aprueba entregas sin respuesta; avisa a los conectados. */
    public void settleAndNotify() {
        try {
            for (var e : contracts.settleDue()) Bukkit.getScheduler().runTask(plugin, () -> {
                Player employer = Bukkit.getPlayer(e.employer());
                Player worker = e.worker() == null ? null : Bukkit.getPlayer(e.worker());
                if (e.type() == ContractService.EventType.EXPIRED_REFUNDED) {
                    if (employer != null) employer.sendMessage("§7Tu contrato #" + e.id() + " venció sin cumplirse; se te devolvieron §e" + e.amountAc() + " AC§7.");
                    if (worker != null) worker.sendMessage("§7El contrato #" + e.id() + " venció sin entrega.");
                } else {
                    if (worker != null) worker.sendMessage("§aTu entrega del contrato #" + e.id() + " se aprobó automáticamente: cobraste §e" + e.amountAc() + " AC§a.");
                    if (employer != null) employer.sendMessage("§7El contrato #" + e.id() + " se aprobó automáticamente por falta de respuesta.");
                }
            });
        } catch (Exception ex) { plugin.getLogger().warning("Error al procesar contratos: " + ex.getMessage()); }
    }

    private void run(Player player, Action action) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String message;
            try { message = action.call(); }
            catch (IllegalArgumentException | IllegalStateException ex) { message = "§cNo se pudo: " + ex.getMessage(); }
            catch (Exception ex) { plugin.getLogger().warning("Error de contratos: " + ex.getMessage()); message = "§cError de contratos. Inténtalo nuevamente."; }
            final String out = message;
            Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage(out));
        });
    }
}

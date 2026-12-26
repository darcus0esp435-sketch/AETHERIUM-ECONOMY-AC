package com.aetherium.economy.paper;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Autocompletado de los comandos de economía (solo sugiere lo que el remitente puede usar). */
public final class CommandCompleter {
    private static final List<String> AMOUNTS = List.of("100", "1k", "10k", "1m");

    public List<String> complete(CommandSender sender, Command command, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        String current = args.length == 0 ? "" : args[args.length - 1];
        List<String> options = switch (name) {
            case "pagar" -> args.length == 1 ? players() : args.length == 2 ? AMOUNTS : List.of();
            case "retirar" -> args.length == 1 ? AMOUNTS : List.of();
            case "banco" -> args.length == 1 ? List.of("saldo", "depositar", "retirar")
                    : args.length == 2 && !args[0].equalsIgnoreCase("saldo") ? AMOUNTS : List.of();
            case "tienda" -> args.length == 1 ? List.of("abrir", "carrito", "buscar", "favoritos", "historial", "comprar", "reclamar", "precio", "stock", "ver") : List.of();
            case "mercado" -> args.length == 1 ? List.of("vender", "ver", "mis", "comprar", "cancelar", "reclamar")
                    : args.length == 2 && args[0].equalsIgnoreCase("vender") ? AMOUNTS : List.of();
            case "subasta" -> args.length == 1 ? List.of("crear", "ver", "mis", "pujar", "cancelar", "reclamar")
                    : args.length == 2 && args[0].equalsIgnoreCase("crear") ? AMOUNTS : List.of();
            case "empresa" -> args.length == 1 ? List.of("crear", "info", "lista", "invitar", "aceptar", "salir", "expulsar", "ascender", "degradar", "depositar", "retirar", "pagar", "disolver")
                    : List.of();
            case "prestamo" -> args.length == 1 ? List.of("ofrecer", "mis", "aceptar", "rechazar", "cancelar", "pagar", "cobrar")
                    : args.length == 2 && args[0].equalsIgnoreCase("ofrecer") ? players() : List.of();
            case "contrato" -> args.length == 1 ? List.of("crear", "ver", "mis", "aceptar", "entregar", "abandonar", "aprobar", "rechazar", "cancelar")
                    : args.length == 2 && args[0].equalsIgnoreCase("crear") ? AMOUNTS : List.of();
            case "economia" -> economiaOptions(sender, args);
            default -> List.of();
        };
        List<String> out = new ArrayList<>();
        for (String option : options) if (option.toLowerCase(Locale.ROOT).startsWith(current.toLowerCase(Locale.ROOT))) out.add(option);
        return out;
    }

    private List<String> economiaOptions(CommandSender sender, String[] args) {
        if (!sender.hasPermission("aetherium.economy.admin")) return List.of();
        if (args.length == 1) return List.of("info", "reload", "dar", "quitar", "bloquear", "desbloquear", "auditoria", "integridad", "respaldo");
        if (args.length == 2 && List.of("dar", "quitar", "bloquear", "desbloquear").contains(args[0].toLowerCase(Locale.ROOT))) return players();
        if (args.length == 3 && List.of("dar", "quitar").contains(args[0].toLowerCase(Locale.ROOT))) return AMOUNTS;
        return List.of();
    }

    private static List<String> players() {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
        return names;
    }
}

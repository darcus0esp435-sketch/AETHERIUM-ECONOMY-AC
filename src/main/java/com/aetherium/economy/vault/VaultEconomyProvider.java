package com.aetherium.economy.vault;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.service.EconomyService;
import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.java.JavaPlugin;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Optional Vault bridge. AETHERIUM remains the source of truth: balances are read from
 * EconomyService and Vault deposits/withdrawals are audited mint/burn operations.
 * AC is an integer currency, so fractional Vault amounts are rejected rather than rounded.
 */
@SuppressWarnings("deprecation")
public final class VaultEconomyProvider extends AbstractEconomy {
    private final JavaPlugin plugin;
    private final EconomyService economy;
    private final AdminEconomyService admin;
    private final String currencyCode;
    private final AdminEconomyService.Actor vaultActor =
            new AdminEconomyService.Actor("vault", permission -> true);

    public VaultEconomyProvider(JavaPlugin plugin, EconomyService economy,
                                AdminEconomyService admin, String currencyCode) {
        this.plugin = plugin;
        this.economy = economy;
        this.admin = admin;
        this.currencyCode = currencyCode == null || currencyCode.isBlank() ? "AC" : currencyCode;
    }

    @Override public boolean isEnabled() { return plugin.isEnabled(); }
    @Override public String getName() { return "AETHERIUM Economy"; }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return 0; }
    @Override public String format(double amount) { return String.format(Locale.US, "%,.0f %s", amount, currencyCode); }
    @Override public String currencyNamePlural() { return "Aether Coins"; }
    @Override public String currencyNameSingular() { return "Aether Coin"; }

    @Override public boolean hasAccount(String playerName) {
        return playerName != null && !playerName.isBlank() && hasAccount(Bukkit.getOfflinePlayer(playerName));
    }

    @Override public boolean hasAccount(String playerName, String worldName) {
        return hasAccount(playerName);
    }

    @Override public boolean hasAccount(OfflinePlayer player) {
        if (player == null) return false;
        try { return economy.hasAccount(player.getUniqueId()); }
        catch (SQLException exception) {
            plugin.getLogger().warning("Vault no pudo comprobar la cuenta: " + exception.getMessage());
            return false;
        }
    }
    @Override public boolean hasAccount(OfflinePlayer player, String worldName) { return hasAccount(player); }

    @Override public double getBalance(String playerName) {
        return playerName == null ? 0 : getBalance(Bukkit.getOfflinePlayer(playerName));
    }

    @Override public double getBalance(String playerName, String world) { return getBalance(playerName); }

    @Override public double getBalance(OfflinePlayer player) {
        if (player == null) return 0;
        try { return economy.getBalance(player.getUniqueId()); }
        catch (SQLException | RuntimeException exception) {
            plugin.getLogger().warning("Vault no pudo consultar el saldo de " + player.getUniqueId() + ": " + exception.getMessage());
            return 0;
        }
    }

    @Override public double getBalance(OfflinePlayer player, String world) { return getBalance(player); }

    @Override public boolean has(String playerName, double amount) {
        return validAmount(amount, true) && getBalance(playerName) >= amount;
    }

    @Override public boolean has(String playerName, String worldName, double amount) {
        return has(playerName, amount);
    }

    @Override public boolean has(OfflinePlayer player, double amount) {
        return validAmount(amount, true) && getBalance(player) >= amount;
    }

    @Override public boolean has(OfflinePlayer player, String worldName, double amount) {
        return has(player, amount);
    }

    @Override public EconomyResponse withdrawPlayer(String playerName, double amount) {
        return withdrawPlayer(playerName == null ? null : Bukkit.getOfflinePlayer(playerName), amount);
    }

    @Override public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        if (player == null) return failure(amount, 0, "Jugador inválido");
        Long ac = toWholeAc(amount);
        if (ac == null || ac <= 0) return failure(amount, getBalance(player), "La cantidad debe ser un número entero positivo de AC");
        try {
            UUID id = player.getUniqueId();
            economy.ensureAccount(id, 0);
            if (economy.isAccountFrozen(id)) return failure(amount, getBalance(player), "La cuenta AETHERIUM está bloqueada");
            admin.burn(vaultActor, id, ac, "Vault withdrawal");
            return success(ac, getBalance(player));
        } catch (Exception exception) {
            return failure(amount, getBalance(player), safeMessage(exception));
        }
    }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override public EconomyResponse depositPlayer(String playerName, double amount) {
        return depositPlayer(playerName == null ? null : Bukkit.getOfflinePlayer(playerName), amount);
    }

    @Override public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        if (player == null) return failure(amount, 0, "Jugador inválido");
        Long ac = toWholeAc(amount);
        if (ac == null || ac <= 0) return failure(amount, getBalance(player), "La cantidad debe ser un número entero positivo de AC");
        try {
            UUID id = player.getUniqueId();
            economy.ensureAccount(id, 0);
            if (economy.isAccountFrozen(id)) return failure(amount, getBalance(player), "La cuenta AETHERIUM está bloqueada");
            admin.mint(vaultActor, id, ac, "Vault deposit");
            return success(ac, getBalance(player));
        } catch (Exception exception) {
            return failure(amount, getBalance(player), safeMessage(exception));
        }
    }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    @Override public boolean createPlayerAccount(String playerName) {
        if (playerName == null || playerName.isBlank()) return false;
        return createPlayerAccount(Bukkit.getOfflinePlayer(playerName));
    }

    @Override public boolean createPlayerAccount(String playerName, String worldName) {
        return createPlayerAccount(playerName);
    }

    @Override public boolean createPlayerAccount(OfflinePlayer player) {
        if (player == null) return false;
        try { economy.ensureAccount(player.getUniqueId(), 0); return true; }
        catch (Exception exception) {
            plugin.getLogger().warning("Vault no pudo crear la cuenta: " + exception.getMessage());
            return false;
        }
    }

    @Override public boolean createPlayerAccount(OfflinePlayer player, String worldName) {
        return createPlayerAccount(player);
    }

    @Override public EconomyResponse createBank(String name, String player) {
        return notImplemented("Vault named banks are not supported; use AETHERIUM /banco player savings.");
    }

    @Override public EconomyResponse deleteBank(String name) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public EconomyResponse bankBalance(String name) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public EconomyResponse bankHas(String name, double amount) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public EconomyResponse isBankOwner(String name, String playerName) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public EconomyResponse isBankMember(String name, String playerName) { return notImplemented("Los bancos Vault por nombre no están soportados."); }
    @Override public List<String> getBanks() { return List.of(); }

    private EconomyResponse success(double amount, double balance) {
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    private EconomyResponse failure(double amount, double balance, String message) {
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.FAILURE, message);
    }

    private EconomyResponse notImplemented(String message) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, message);
    }

    private static boolean validAmount(double amount, boolean allowZero) {
        return Double.isFinite(amount) && (allowZero ? amount >= 0 : amount > 0);
    }

    private static Long toWholeAc(double amount) {
        if (!validAmount(amount, false)) return null;
        try { return BigDecimal.valueOf(amount).longValueExact(); }
        catch (ArithmeticException exception) { return null; }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "La operación económica no pudo completarse" : message;
    }
}

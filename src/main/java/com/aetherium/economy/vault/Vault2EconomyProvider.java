package com.aetherium.economy.vault;

import com.aetherium.economy.admin.AdminEconomyService;
import com.aetherium.economy.service.EconomyService;
import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.milkbowl.vault2.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.java.JavaPlugin;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Native VaultUnlocked 2.x provider. It intentionally exposes one currency (AC)
 * and personal player accounts only. Shared accounts and per-world balances are
 * not advertised because those are not Economy AC domain features.
 */
@SuppressWarnings("deprecation")
public final class Vault2EconomyProvider implements Economy {
    private final JavaPlugin plugin;
    private final EconomyService economy;
    private final AdminEconomyService admin;
    private final String currencyCode;
    private final AdminEconomyService.Actor vaultActor =
            new AdminEconomyService.Actor("vaultunlocked-v2", permission -> true);

    public Vault2EconomyProvider(JavaPlugin plugin, EconomyService economy,
                                 AdminEconomyService admin, String currencyCode) {
        this.plugin = plugin;
        this.economy = economy;
        this.admin = admin;
        this.currencyCode = currencyCode == null || currencyCode.isBlank() ? "AC" : currencyCode;
    }

    @Override public boolean isEnabled() { return plugin.isEnabled(); }
    @Override public String getName() { return "AETHERIUM Economy"; }
    @Override public boolean hasSharedAccountSupport() { return false; }
    @Override public boolean hasMultiCurrencySupport() { return false; }
    @Override public int fractionalDigits(String pluginName) { return 0; }
    @Override public String format(BigDecimal amount) { return format("VaultUnlocked", amount); }
    @Override public String format(String pluginName, BigDecimal amount) {
        return String.format(Locale.US, "%,.0f %s", amount, currencyCode);
    }
    @Override public String format(BigDecimal amount, String currency) {
        return format("VaultUnlocked", amount, currency);
    }
    @Override public String format(String pluginName, BigDecimal amount, String currency) {
        return String.format(Locale.US, "%,.0f %s", amount, currencyCode);
    }
    @Override public boolean hasCurrency(String currency) {
        return currency != null && currencyCode.equalsIgnoreCase(currency);
    }
    @Override public String getDefaultCurrency(String pluginName) { return currencyCode; }
    @Override public String defaultCurrencyNamePlural(String pluginName) { return "Aether Coins"; }
    @Override public String defaultCurrencyNameSingular(String pluginName) { return "Aether Coin"; }
    @Override public Collection<String> currencies() { return List.of(currencyCode); }

    @Override public boolean createAccount(UUID accountID, String name) {
        return createAccount(accountID, name, true);
    }
    @Override public boolean createAccount(UUID accountID, String name, boolean player) {
        if (accountID == null || !player) return false;
        try { economy.ensureAccount(accountID, 0); return true; }
        catch (Exception ex) { warn("crear cuenta", accountID, ex); return false; }
    }
    @Override public boolean createAccount(UUID accountID, String name, String worldName) {
        return createAccount(accountID, name, true);
    }
    @Override public boolean createAccount(UUID accountID, String name, String worldName, boolean player) {
        return createAccount(accountID, name, player);
    }

    @Override public Map<UUID, String> getUUIDNameMap() {
        Map<UUID, String> names = new HashMap<>();
        for (OfflinePlayer player : Bukkit.getOfflinePlayers()) {
            if (player.getName() != null && hasAccount(player.getUniqueId())) {
                names.put(player.getUniqueId(), player.getName());
            }
        }
        return Map.copyOf(names);
    }
    @Override public Optional<String> getAccountName(UUID accountID) {
        if (accountID == null || !hasAccount(accountID)) return Optional.empty();
        return Optional.ofNullable(Bukkit.getOfflinePlayer(accountID).getName());
    }
    @Override public boolean hasAccount(UUID accountID) {
        if (accountID == null) return false;
        try { return economy.hasAccount(accountID); }
        catch (SQLException ex) { warn("comprobar cuenta", accountID, ex); return false; }
    }
    @Override public boolean hasAccount(UUID accountID, String worldName) { return hasAccount(accountID); }
    @Override public boolean renameAccount(UUID accountID, String name) { return false; }
    @Override public boolean renameAccount(String pluginName, UUID accountID, String name) { return false; }
    @Override public boolean deleteAccount(String pluginName, UUID accountID) { return false; }

    @Override public boolean accountSupportsCurrency(String pluginName, UUID accountID, String currency) {
        return hasAccount(accountID) && hasCurrency(currency);
    }
    @Override public boolean accountSupportsCurrency(String pluginName, UUID accountID, String currency, String world) {
        return accountSupportsCurrency(pluginName, accountID, currency);
    }

    @Override public BigDecimal getBalance(String pluginName, UUID accountID) {
        return getBalance(pluginName, accountID, null, currencyCode);
    }
    @Override public BigDecimal getBalance(String pluginName, UUID accountID, String world) {
        return getBalance(pluginName, accountID, world, currencyCode);
    }
    @Override public BigDecimal getBalance(String pluginName, UUID accountID, String world, String currency) {
        if (accountID == null || !hasCurrency(currency)) return BigDecimal.ZERO;
        try { return BigDecimal.valueOf(economy.getBalance(accountID)); }
        catch (SQLException | RuntimeException ex) {
            warn("consultar saldo", accountID, ex);
            return BigDecimal.ZERO;
        }
    }

    @Override public boolean has(String pluginName, UUID accountID, BigDecimal amount) {
        return has(pluginName, accountID, null, amount);
    }
    @Override public boolean has(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return has(pluginName, accountID, world, currencyCode, amount);
    }
    @Override public boolean has(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        Long whole = wholeAmount(amount);
        return whole != null && whole >= 0 && hasCurrency(currency)
                && getBalance(pluginName, accountID, world, currency).compareTo(BigDecimal.valueOf(whole)) >= 0;
    }

    @Override public EconomyResponse canWithdraw(String pluginName, UUID accountID, BigDecimal amount) {
        return canWithdraw(pluginName, accountID, null, currencyCode, amount);
    }
    @Override public EconomyResponse canWithdraw(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return canWithdraw(pluginName, accountID, world, currencyCode, amount);
    }
    @Override public EconomyResponse canWithdraw(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        Long whole = wholeAmount(amount);
        BigDecimal balance = getBalance(pluginName, accountID, world, currency);
        if (whole == null || whole <= 0 || !hasCurrency(currency))
            return response(amount, balance, ResponseType.FAILURE, "AC requiere cantidades enteras positivas.");
        if (balance.compareTo(BigDecimal.valueOf(whole)) < 0)
            return response(amount, balance, ResponseType.FAILURE, "Saldo AC insuficiente.");
        return response(BigDecimal.valueOf(whole), balance, ResponseType.SUCCESS, "");
    }

    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, BigDecimal amount) {
        return withdraw(pluginName, accountID, null, currencyCode, amount);
    }
    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return withdraw(pluginName, accountID, world, currencyCode, amount);
    }
    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        return transact(accountID, amount, currency, false);
    }

    @Override public EconomyResponse canDeposit(String pluginName, UUID accountID, BigDecimal amount) {
        return canDeposit(pluginName, accountID, null, currencyCode, amount);
    }
    @Override public EconomyResponse canDeposit(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return canDeposit(pluginName, accountID, world, currencyCode, amount);
    }
    @Override public EconomyResponse canDeposit(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        Long whole = wholeAmount(amount);
        BigDecimal balance = getBalance(pluginName, accountID, world, currency);
        if (whole == null || whole <= 0 || !hasCurrency(currency))
            return response(amount, balance, ResponseType.FAILURE, "AC requiere cantidades enteras positivas.");
        return response(BigDecimal.valueOf(whole), balance, ResponseType.SUCCESS, "");
    }

    @Override public EconomyResponse deposit(String pluginName, UUID accountID, BigDecimal amount) {
        return deposit(pluginName, accountID, null, currencyCode, amount);
    }
    @Override public EconomyResponse deposit(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return deposit(pluginName, accountID, world, currencyCode, amount);
    }
    @Override public EconomyResponse deposit(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        return transact(accountID, amount, currency, true);
    }

    private EconomyResponse transact(UUID accountID, BigDecimal amount, String currency, boolean deposit) {
        if (accountID == null) return response(BigDecimal.ZERO, BigDecimal.ZERO, ResponseType.FAILURE, "Cuenta inválida.");
        Long whole = wholeAmount(amount);
        BigDecimal current = getBalance("VaultUnlocked", accountID);
        if (whole == null || whole <= 0 || !hasCurrency(currency))
            return response(amount, current, ResponseType.FAILURE, "AC requiere cantidades enteras positivas y moneda AC.");
        try {
            economy.ensureAccount(accountID, 0);
            if (economy.isAccountFrozen(accountID))
                return response(amount, current, ResponseType.FAILURE, "La cuenta AETHERIUM está bloqueada.");
            if (deposit) admin.mint(vaultActor, accountID, whole, "VaultUnlocked v2 deposit");
            else admin.burn(vaultActor, accountID, whole, "VaultUnlocked v2 withdrawal");
            return response(BigDecimal.valueOf(whole), getBalance("VaultUnlocked", accountID), ResponseType.SUCCESS, "");
        } catch (Exception ex) {
            warn(deposit ? "depositar" : "retirar", accountID, ex);
            return response(amount, getBalance("VaultUnlocked", accountID), ResponseType.FAILURE, safeMessage(ex));
        }
    }

    @Override public boolean createSharedAccount(String pluginName, UUID accountID, String name, UUID owner) { return false; }
    @Override public boolean isAccountOwner(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean setOwner(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean isAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean addAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean addAccountMember(String pluginName, UUID accountID, UUID uuid,
                                               net.milkbowl.vault2.economy.AccountPermission... permissions) { return false; }
    @Override public boolean removeAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean hasAccountPermission(String pluginName, UUID accountID, UUID uuid,
                                                   net.milkbowl.vault2.economy.AccountPermission permission) { return false; }
    @Override public boolean updateAccountPermission(String pluginName, UUID accountID, UUID uuid,
            net.milkbowl.vault2.economy.AccountPermission permission, boolean value) { return false; }

    private static Long wholeAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) return null;
        try { return amount.longValueExact(); }
        catch (ArithmeticException ex) { return null; }
    }
    private static EconomyResponse response(BigDecimal amount, BigDecimal balance, ResponseType type, String message) {
        return new EconomyResponse(amount == null ? BigDecimal.ZERO : amount,
                balance == null ? BigDecimal.ZERO : balance, type, message == null ? "" : message);
    }
    private void warn(String action, UUID accountID, Exception ex) {
        plugin.getLogger().warning("VaultUnlocked v2: no se pudo " + action + " para " + accountID + ": " + safeMessage(ex));
    }
    private static String safeMessage(Exception ex) {
        return ex.getMessage() == null || ex.getMessage().isBlank() ? "Operación económica no completada." : ex.getMessage();
    }
}

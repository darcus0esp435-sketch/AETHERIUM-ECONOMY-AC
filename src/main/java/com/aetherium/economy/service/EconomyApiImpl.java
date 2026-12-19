package com.aetherium.economy.service;

import com.aetherium.economy.api.EconomyApi;
import com.aetherium.economy.bank.BankService;

import java.sql.SQLException;
import java.util.UUID;

/** Implementación de la API pública sobre los servicios del Economy Core. */
public final class EconomyApiImpl implements EconomyApi {
    private final String currencyCode;
    private final EconomyService economy;
    private final BankService bank;

    public EconomyApiImpl(String currencyCode, EconomyService economy, BankService bank) {
        this.currencyCode = currencyCode; this.economy = economy; this.bank = bank;
    }

    @Override public String currencyCode() { return currencyCode; }
    @Override public long balance(UUID account) throws SQLException { return economy.getBalance(account); }
    @Override public long bankBalance(UUID account) throws SQLException { return bank.balance(account); }
    @Override public void transfer(UUID from, UUID to, long amount, String reason) throws SQLException {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("El motivo es obligatorio");
        economy.transfer(from, to, amount, reason);
    }
}

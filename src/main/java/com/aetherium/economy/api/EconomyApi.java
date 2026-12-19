package com.aetherium.economy.api;

import java.sql.SQLException;
import java.util.UUID;

/**
 * API pública de AETHERIUM Economy para otros plugins/módulos. Se obtiene del ServicesManager de Bukkit:
 * <pre>{@code
 * RegisteredServiceProvider<EconomyApi> rsp = Bukkit.getServicesManager().getRegistration(EconomyApi.class);
 * EconomyApi economy = rsp == null ? null : rsp.getProvider();   // si es null, la economía no está instalada
 * }</pre>
 * <b>Hilos:</b> todos los métodos acceden a la base de datos; llámalos <i>fuera</i> del hilo principal.
 * <b>Dinero:</b> la API no puede crear dinero. Solo mueve saldo existente entre cuentas; la emisión (mint) y la
 * destrucción (burn) pertenecen al Economy Core y sus permisos de administración. Las cantidades son enteros en AC.
 */
public interface EconomyApi {
    /** Versión del contrato de esta API (cambia solo con rupturas de compatibilidad). */
    int API_VERSION = 1;

    /** Código de la moneda, p. ej. "AC". */
    String currencyCode();

    /** Saldo del monedero (0 si la cuenta no existe). */
    long balance(UUID account) throws SQLException;

    /** Saldo de ahorros bancarios (0 si no tiene). */
    long bankBalance(UUID account) throws SQLException;

    /** Monedero + banco. */
    default long netWorth(UUID account) throws SQLException { return Math.addExact(balance(account), bankBalance(account)); }

    /**
     * Transfiere {@code amount} AC (&gt; 0) de una cuenta a otra, de forma atómica y registrada en el libro con el motivo dado.
     *
     * @throws IllegalArgumentException cantidad no positiva o cuentas iguales
     * @throws IllegalStateException    saldo insuficiente, cuenta bloqueada o saldo máximo superado
     */
    void transfer(UUID from, UUID to, long amount, String reason) throws SQLException;
}

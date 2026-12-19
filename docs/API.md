# API pública de AETHERIUM Economy (v1)

Interfaz: `com.aetherium.economy.api.EconomyApi`, registrada en el `ServicesManager` de Bukkit.

```java
RegisteredServiceProvider<EconomyApi> rsp = Bukkit.getServicesManager().getRegistration(EconomyApi.class);
EconomyApi economy = rsp == null ? null : rsp.getProvider();   // null = la economía no está instalada
```

| Método | Descripción |
|---|---|
| `currencyCode()` | Código de la moneda (`AC`). |
| `balance(uuid)` / `bankBalance(uuid)` / `netWorth(uuid)` | Monedero, ahorros y total. 0 si no hay cuenta. |
| `transfer(from, to, amount, reason)` | Mueve saldo existente, atómico y registrado en el libro. Motivo obligatorio. |

Reglas:
- **Hilos:** acceden a la base de datos; llámalos **fuera del hilo principal** (`runTaskAsynchronously`).
- **Sin creación de dinero:** la API no puede emitir ni destruir AC. Eso solo lo hace el Economy Core con permisos de administración, motivo y auditoría.
- **Errores:** `IllegalArgumentException` (cantidad/motivo inválidos), `IllegalStateException` (saldo insuficiente, cuenta bloqueada, saldo máximo), `SQLException` (error de almacenamiento).
- **Compatibilidad:** `EconomyApi.API_VERSION` solo cambia con rupturas. Declara `softdepend: [AetheriumEconomy]` en tu plugin y comprueba `null`.
- Los mercados NPC siguen en `com.aetherium.economy.shop.NpcMarketApi`.

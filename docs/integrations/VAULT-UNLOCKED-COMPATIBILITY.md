# Integración estable con Vault y VaultUnlocked

## Fuente de verdad

AETHERIUM Economy AC 0.16.1 es la única autoridad del saldo AC y del libro de movimientos. Vault/VaultUnlocked solo publica contratos de compatibilidad para plugins externos; no crea una segunda economía ni una base de datos paralela.

## Proveedores publicados

- **Vault clásico 1.x:** `net.milkbowl.vault.economy.Economy`.
- **VaultUnlocked 2.x nativo:** `net.milkbowl.vault2.economy.Economy`, compilado contra `VaultUnlockedAPI:2.21`.
- Ambos proveedores delegan las operaciones en EconomyService/AdminEconomyService. Los depósitos y retiros externos quedan auditados como emisión/destrucción; no se redondean fracciones porque AC es una moneda entera.
- VaultUnlocked 2.x anuncia una sola moneda (AC), sin cuentas compartidas ni saldos por mundo. No anuncia soporte async: el contrato 2.x síncrono es nativo y no se simula async.
- La API VaultUnlocked se declara `compileOnly`; nunca se empaqueta dentro del JAR AETHERIUM.

## Ciclo de vida y compatibilidad

El puente descubre Vault por identidad Bukkit (`Vault`/`VaultUnlocked`) y por la presencia de las interfaces públicas, no por una cadena de versión del plugin. Registra ambos servicios cuando Vault ya está habilitado o cuando se habilita más tarde; los retira cuando Vault se deshabilita y vuelve a registrarlos si se reactiva.

La API clásica se compila por separado con VaultAPI 1.7. La API moderna se compila con VaultUnlockedAPI 2.21. Una actualización de VaultUnlocked que conserve compatibilidad binaria con esos contratos no requiere recompilar solo por cambiar el número de versión del plugin. Si una versión futura elimina o rompe un contrato, debe añadirse un adaptador nuevo y validarse; ningún mecanismo puede garantizar compatibilidad automática con APIs incompatibles.

## Qué módulos deben usar cada contrato

| Módulo | Contrato |
|---|---|
| AETHERIUM-VISUAL Fabric 0.9.11 | Envía solicitudes versionadas a Paper; nunca enlaza Vault ni modifica saldos. |
| AETHERIUM-CONTROL Paper 0.9.2 | Distribuye manifiestos/recursos por `aetherium:control`; no depende de Vault. |
| AETHERIUM-PAPER-VISUAL 0.3.0 | Conecta la interfaz del servidor con servicios de dominio; no mantiene saldos. |
| AETHERIUM-ECONOMY-AC 0.16.1 | Publica EconomyApi de AETHERIUM y los proveedores Vault clásico/VaultUnlocked 2.x. |
| Otros plugins AETHERIUM | Para compras, mercado, subastas y operaciones internas, consumen la API de dominio de Economy AC. Solo usan Vault si necesitan interoperabilidad con plugins externos. |

## Contrato para futuros plugins consumidores de Vault

1. Declarar Vault como dependencia opcional (`softdepend: [Vault]`), nunca obligatoria.
2. Compilar contra la API pública con `compileOnly`/`provided`; no incluir VaultAPI ni VaultUnlocked en el JAR.
3. Resolver el proveedor mediante `Bukkit.getServicesManager()` al habilitarse y volver a resolverlo ante `PluginEnableEvent`/`PluginDisableEvent`.
4. Si el servicio no existe, desactivar solo esa integración; no detener el servidor ni bloquear el plugin.
5. No cachear saldos como fuente de verdad.
6. Para operaciones propias de AETHERIUM, preferir `EconomyApi` y sus transacciones de dominio. No encadenar `has + withdraw + deposit` para simular operaciones atómicas.

Ejemplo de descubrimiento de API clásica:

```java
RegisteredServiceProvider<Economy> registration =
    Bukkit.getServicesManager().getRegistration(Economy.class);
Economy economy = registration == null ? null : registration.getProvider();
if (economy == null) {
    // Integración externa opcional ausente: mantener el resto del plugin operativo.
    return;
}
```

Para VaultUnlocked 2.x, el consumidor obtiene de forma equivalente el servicio `net.milkbowl.vault2.economy.Economy`.

## Límites de validación

La compilación de CI comprueba la compatibilidad de fuentes y el empaquetado. La prueba final de descubrimiento, depósitos, retiros, reinicio y ciclo de deshabilitar/habilitar requiere un servidor Paper 26.4.1 con VaultUnlocked 2.21.1 y Economy AC 0.16.1 instalados. No se debe declarar esa prueba como superada hasta ejecutarla en servidor.

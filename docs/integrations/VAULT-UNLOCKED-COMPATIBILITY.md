# Integración estable con Vault / VaultUnlocked

## Objetivo

AETHERIUM Economy AC es la única autoridad del saldo AC. Vault o VaultUnlocked es una capa de compatibilidad para plugins externos que ya hablan la API Vault; no es una segunda economía ni una base de datos.

La integración no fija una versión concreta de Vault. Descubre el plugin por su nombre Bukkit y publica/retira el proveedor usando Bukkit ServicesManager. Esto permite que actualizaciones compatibles de Vault/VaultUnlocked mantengan la conexión sin recompilar AETHERIUM por el mero cambio de versión del plugin.

## Qué hace este puente

- Publica `net.milkbowl.vault.economy.Economy` desde AETHERIUM Economy.
- Usa la API clásica que VaultUnlocked 2.21.1 conserva para compatibilidad.
- Registra el proveedor cuando Vault está habilitado, incluso si se habilita después de Economy.
- Lo retira si Vault se deshabilita; Economy continúa funcionando.
- No descarga, copia, sombrea ni instala Vault dentro del JAR de AETHERIUM.
- Mantiene SQLite/EconomyService como fuente única de saldo.
- Rechaza cantidades fraccionarias: AC es una moneda entera.
- Las llamadas de depósito/retiro pasan por la auditoría de emisión/destrucción de AETHERIUM.

## Lo que NO debe depender de Vault

| Módulo | Integración correcta |
|---|---|
| AETHERIUM-VISUAL Fabric 0.9.11 | Payloads/acciones del cliente hacia Paper; nunca enlaza Vault directamente. |
| AETHERIUM-CONTROL Paper 0.9.1 | Manifiestos, configuración y recursos por `aetherium:control`; no necesita Vault. |
| AETHERIUM-PAPER-VISUAL 0.3.0 | Se comunica con CONTROL y los servicios de dominio; no debe mantener saldos. |
| AETHERIUM-ECONOMY-AC 0.16.1 | Proveedor oficial de AC para Vault y API de dominio para módulos AETHERIUM. |
| Cualquier otro plugin | Solo usa Vault si realmente necesita compatibilidad económica con plugins externos. Para operaciones propias de AETHERIUM, preferir la API de dominio publicada por Economy. |

## Contrato para futuros plugins consumidores

Un plugin que necesite compatibilidad Vault debe:

1. Declarar Vault como dependencia opcional (`softdepend: [Vault]`), nunca como requisito obligatorio.
2. Compilar contra la API pública Vault (compileOnly/provided); no incluir VaultAPI ni VaultUnlocked dentro de su JAR.
3. Resolver el servicio dinámicamente con `Bukkit.getServicesManager().getRegistration(Economy.class)`.
4. Volver a resolverlo cuando reciba `PluginEnableEvent` o `PluginDisableEvent` para Vault.
5. Manejar ausencia del proveedor con una función desactivada/alternativa segura; nunca detener el servidor ni bloquear el arranque.
6. No guardar ni cachear saldos como fuente de verdad.
7. Para compras, ventas, subastas, mercado y entregas de AETHERIUM, invocar la API de Economy correspondiente; no hacer una secuencia manual de `has + withdraw + deposit` que rompa atomicidad.

Ejemplo de descubrimiento sin fijar versión:

```java
RegisteredServiceProvider<Economy> registration =
    Bukkit.getServicesManager().getRegistration(Economy.class);

Economy economy = registration == null ? null : registration.getProvider();
if (economy == null) {
    // Vault/provider opcional ausente: desactivar solo la integración económica externa.
    return;
}
```

## Versionado y actualizaciones

El puente depende del contrato binario público `net.milkbowl.vault.economy.Economy` y del registro de servicios Bukkit, no de una cadena de versión como `2.21.1`. Si una futura versión elimina esa API clásica, la compatibilidad debe añadirse como adaptador nuevo y validarse en CI; no se debe asumir compatibilidad solo porque el número de versión sea superior.

Este mecanismo mantiene conectados los plugins compatibles. No puede convertir automáticamente un plugin incompatible ni añadir nuevas funciones de cliente sin actualizar el código del módulo correspondiente.

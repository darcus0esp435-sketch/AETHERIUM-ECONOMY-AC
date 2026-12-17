# AETHERIUM ECONOMY AC

Sistema económico modular para AETHERIUM MMORPG.

- Minecraft: Paper 1.21.4
- Java: 21
- Moneda única: Aether Coins (AC)
- Persistencia inicial: SQLite (diseñada para futura migración a MySQL)
- Versión: 0.2.0

## Estado de esta base

Incluye estructura Gradle, plugin Paper, configuración, siete denominaciones AC, almacenamiento SQLite, cuentas, transferencias transaccionales, pagos entre jugadores e historial auditado, con workflow CI.

**No representa todavía el sistema económico completo.** Bancos, tiendas, subastas, empresas, NPC, reinos, préstamos, rutas, simulación y GUI se incorporarán por etapas.

## Compilar

Requiere JDK 21.

```bash
./gradlew clean test shadowJar
```

El JAR final se genera en `build/libs/`.

## Comandos

- `/saldo`: crea la cuenta si no existe y consulta el saldo.
- `/pagar <jugador> <cantidad_AC>`: transfiere AC a un jugador conectado con débito/crédito atómicos.
- `/historial`: consulta los últimos diez movimientos auditados.
- `/economia info`: muestra información del plugin (permiso admin).
- `/economia reload`: recarga config.yml (permiso admin).

## Seguridad inicial

Los importes se guardan como enteros AC. Las transferencias usan transacción SQLite y débito condicionado por saldo, crédito limitado por el máximo configurado y registro de auditoría. Las operaciones de base de datos deben ejecutarse fuera del hilo principal.

## Integración con AETHERIUM-CORE

La integración queda deliberadamente desacoplada hasta inspeccionar y documentar los contratos públicos concretos de AETHERIUM-CORE. No se añaden dependencias ficticias ni obligatorias.

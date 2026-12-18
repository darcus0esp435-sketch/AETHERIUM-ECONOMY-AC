# Changelog

## 0.1.0 - Base inicial
- Estructura Gradle para Java 21 y Paper 1.21.4.
- Moneda única AC y siete denominaciones físicas configurables.
- SQLite con esquema inicial y auditoría de transacciones.
- Servicio de cuentas y transferencias atómicas.
- Comandos /saldo y /economia.
- GitHub Actions para compilación y pruebas.


## 0.2.0
- Añadido `/pagar` para transferencias a jugadores conectados con transacción SQLite.
- Añadido `/historial` para consultar movimientos auditados.
- Añadido API de consulta de últimos movimientos con límite máximo de 50 registros.
- El servidor valida saldo, importe, destinatario y límites; el cliente no puede fijar saldos.

## 0.4.4 - Endurecimiento
- Empaquetado: el JAR ya no reubica `org.sqlite` (el driver usa JNI ligado a su paquete original). CI ejecuta `.github/smoke/ShadedJarSmoke.java` contra el JAR final y comprueba que carga la biblioteca nativa y confirma una transferencia.
- SQLite: conexiones con `transaction_mode=IMMEDIATE`; las transacciones que primero leen y luego escriben esperan por `busy_timeout` en vez de fallar al instante con `SQLITE_BUSY_SNAPSHOT`.
- `/tienda reclamar` reclama primero (atómico en base de datos) y entrega después; si no se puede entregar la reclamación se libera. Repetir el comando ya no puede duplicar objetos. Nuevo `NpcMarketApi.releaseDelivery` (método `default`, compatible).
- Pruebas de concurrencia contra SQLite real: compras (sin sobreventa, dinero conservado), reclamos (un único ganador) y transferencias (sin saldos negativos).
- `/economia info` y el log de arranque muestran la versión real del plugin.

### Limitación conocida
Si el servidor se corta justo después de reclamar una entrega y antes de entregarla, la entrega queda marcada como reclamada sin objeto (nunca duplicada). Un administrador puede restaurarla con `releaseDelivery`.

## 0.5.0 - Monedas físicas, administración e integridad
- **Monedas físicas** (`/retirar <cantidad>`, `/depositar`): cada moneda tiene serie única y firma HMAC-SHA256; su valor se registra en la base de datos y solo puede canjearse una vez (cambio atómico de estado). Un objeto falsificado, copiado, editado o creado por comandos no se convierte en dinero. Denominaciones configurables en `currency.physical-denominations`. Los objetos no apilan y no sirven como ingrediente de crafteo.
- Si el jugador no tiene espacio (o se desconecta) tras un retiro, el dinero vuelve a su saldo.
- **Administración auditada**: `/economia dar|quitar|bloquear|desbloquear|auditoria|integridad|respaldo`. Motivo obligatorio, permisos granulares (`aetherium.economy.admin.*`), límites por operación y por día, todo registrado en `economy_audit`.
- **Cuentas bloqueadas**: no pueden transferir, recibir, comprar en mercados NPC ni retirar/depositar monedas.
- **Comprobación de integridad** (invariante: saldos + monedas en circulación = emitido − destruido) al iniciar y bajo demanda.
- **Respaldos** consistentes (`VACUUM INTO`) manuales y programados con retención (`backup.*`).
- **Esquema v2** con migración versionada en una transacción: nuevas tablas `economy_coins`, `economy_audit`, columna `frozen`, y asiento `LEGACY_BASELINE` para que el saldo previo cuadre con el libro mayor. Una base de datos de versión posterior se rechaza.
- El saldo inicial de una cuenta nueva queda registrado en el libro mayor (`STARTING_BALANCE`).
- `/pagar` acepta sufijos enteros (`1k`, `10m`, `3b`).

### Notas de actualización
- Se crea `plugins/AetheriumEconomy/coin-secret.key` en el primer arranque. **Haz copia de seguridad: si se pierde, las monedas emitidas dejan de ser canjeables.** Nunca se sobrescribe.
- Haz una copia de `economy.db` antes de actualizar (la migración es irreversible).

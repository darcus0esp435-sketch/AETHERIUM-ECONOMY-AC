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

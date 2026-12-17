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

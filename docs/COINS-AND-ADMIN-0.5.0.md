# Monedas físicas y administración (0.5.0)

## Modelo de seguridad de las monedas
1. `/retirar` debita el saldo y registra cada moneda (serie, denominación, valor) en `economy_coins` con estado `ISSUED`, todo en una transacción.
2. El objeto en el inventario guarda serie, denominación, valor y firma `HMAC-SHA256(secreto, serie|denominación|valor)` en su PDC.
3. `/depositar` quita los objetos del inventario, verifica la firma, comprueba que la serie exista en el libro con ese mismo valor y cambia `ISSUED→REDEEMED` con un `UPDATE ... WHERE status='ISSUED'`. Solo una ejecución puede ganar, aunque haya concurrencia o duplicación del objeto.
4. Si el canje falla (cuenta bloqueada, saldo máximo, moneda inválida), el objeto se devuelve al jugador y nada se acredita.
5. El valor acreditado sale del libro, no del objeto ni de la configuración actual: cambiar denominaciones no altera monedas ya emitidas.

## Invariante de integridad
`saldos + monedas ISSUED = emitido (MINT + STARTING_BALANCE + LEGACY_BASELINE) − destruido (BURN)`
`/economia integridad` lo comprueba; también se ejecuta al iniciar el servidor.

## Permisos
`aetherium.economy.coins` (jugadores, por defecto) · `aetherium.economy.admin` (op; incluye `.mint .burn .freeze .audit .integrity .backup`).

## Límites conocidos
- Los comandos admin con jugadores offline requieren que el jugador haya entrado antes (caché del servidor).
- Una moneda canjeada con el servidor caído justo en medio queda en su estado transaccional (SQLite es atómico): o se acredita y se marca, o ninguna de las dos cosas.
- Un objeto moneda destruido (lava, cactus) es dinero perdido para su dueño; la contabilidad lo sigue contando como "en circulación". Una futura herramienta admin podrá anular series.

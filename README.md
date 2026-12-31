# AETHERIUM ECONOMY AC

Sistema económico de AETHERIUM MMORPG e integración de los tres apartados del Centro de Comercio de AETHERIUM Visual.

- Minecraft: Paper 26.4.1
- Java: 25
- Moneda única: Aether Coins (AC)
- Persistencia: SQLite
- Versión de integración: 0.5.0

## Integración de Comercio

### Tienda general
- Catálogo automático de materiales e ítems vanilla disponibles en Paper.
- Categorías, grupos y paginación servidos por AETHERIUM CONTROL.
- Precio base individual por material, con ajuste dinámico por stock, demanda y oferta.
- Stock inicial configurable, conservado entre reinicios y administrable por material.
- El servidor valida el saldo, descuenta AC, registra la transacción, reserva stock y crea una entrega pendiente en una única transacción SQLite.
- El jugador reclama la entrega desde el botón **Reclamar** de la interfaz o con `/tienda reclamar`.

### Casa de subastas
- Publicación del objeto de la mano, precio inicial y duración de 1 a 168 horas.
- Pujas con saldo AC reservado; una puja superada se devuelve automáticamente.
- Cancelación permitida solo al vendedor y antes de recibir pujas.
- Al vencer, el vendedor recibe el importe y el ganador una entrega; sin pujas, el objeto vuelve al vendedor.
- Entregas persistentes y reclamación desde la interfaz.

### Mercado de jugadores
- Cada jugador puede crear un mercado personal.
- Solo se aceptan artículos vanilla sin metadatos personalizados; se depositan físicamente desde el inventario del vendedor y no se puede publicar stock ficticio.
- Las compras acreditan AC al vendedor y generan entregas pendientes para el comprador.
- Los mercados personales se enumeran dinámicamente en la tercera sección del Centro de Comercio.

## Comandos

- `/saldo`: consulta el saldo.
- `/pagar <jugador> <cantidad_AC>`: transferencia entre jugadores conectados.
- `/historial`: últimos movimientos auditados.
- `/tienda comprar <tienda> <MATERIAL> <cantidad>`: compra en un mercado.
- `/tienda reclamar`: reclama entregas pendientes de la tienda general.
- `/tienda crear <precio_base_AC> <stock_objetivo>`: crea el mercado personal del jugador.
- `/tienda publicar <MATERIAL> <cantidad>`: deposita materiales del inventario en el mercado personal.
- `/tienda stock <tienda> <MATERIAL> <cantidad>`: administración de stock (permiso admin).
- `/tienda ver <tienda> <MATERIAL>`: consulta stock.
- `/economia reload`: recarga configuración (permiso admin).

## Configuración de tienda vanilla

En `plugins/AetheriumEconomy/config.yml`:

- `shops.vanilla.enabled`: activa o desactiva la tienda general.
- `shops.vanilla.id`: identificador que usa AETHERIUM CONTROL.
- `shops.vanilla.initial-stock`: stock inicial para materiales que aún no están registrados.
- `shops.vanilla.target-stock`: objetivo usado por el cálculo dinámico.
- `shops.vanilla.item-prices`: precios base opcionales por nombre de material, por ejemplo `DIAMOND: 150`.

El catálogo se crea en lote al iniciar. El stock ya existente no se reinicia ni se rellena automáticamente al reiniciar el servidor.

## Seguridad y persistencia

Paper/Economy es la autoridad de saldos, precios, stock, pujas y entregas. Fabric solo presenta datos y envía solicitudes tipadas. Las operaciones de compra y puja se validan en servidor y quedan auditadas en SQLite. Las entregas usan identificadores persistentes para evitar duplicados al reclamar.

## Compilar

Requiere JDK 25 y Gradle 9.2.1 o superior compatible con el proyecto:

```bash
gradle clean test shadowJar --no-daemon
```

El JAR final se genera en `build/libs/`.

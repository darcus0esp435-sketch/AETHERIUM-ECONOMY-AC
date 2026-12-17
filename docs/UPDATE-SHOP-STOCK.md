# Economía — inventario persistente de tiendas

Esta entrega agrega ShopStockService, respaldado por SQLite.

- initialize() crea shop_stock con clave compuesta tienda/artículo.
- setStock() fija existencias para administración.
- get() consulta el stock persistido.
- reserve() descuenta cantidades de forma atómica y rechaza cantidades insuficientes.
- restock() agrega existencias.

Comandos administrativos:
- /tienda stock <tienda> <MATERIAL> <cantidad>
- /tienda ver <tienda> <MATERIAL>

El stock ya queda persistido. Esta fase todavía no realiza la compra completa ni entrega objetos al inventario: falta cerrar la operación conjunta de saldo, reserva de stock y entrega/compensación del ítem.
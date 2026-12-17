# AETHERIUM Economy 0.4.2 — checkout de mercados NPC

## Contrato
El plugin registra `NpcMarketApi` en Bukkit ServicesManager. Civilizations y otros módulos pueden registrar tiendas, actualizar stock, consultar el catálogo de artículos, cotizar y comprar sin depender de clases internas de implementación. La API no acepta demanda ni oferta del cliente: ambos contadores se mantienen en SQLite y se actualizan desde reposiciones y compras confirmadas.

## Compra atómica
`SqliteNpcMarketService.purchase` usa una sola transacción SQLite para:
1. Validar tienda, artículo, cantidad y stock.
2. Calcular el precio autoritativo en el servidor.
3. Debitar al comprador y acreditar la cuenta tesoro de la civilización.
4. Reducir stock con condición de cantidad disponible.
5. Registrar auditoría y una entrega pendiente.

Si una operación falla, el débito, crédito, stock y recibo se revierten juntos. La cuenta del comerciante usa UUID estable derivado del ID de civilización.

## Entrega
La compra no deja objetos en manos del cliente. Crea un recibo pendiente. El jugador reclama con `/tienda reclamar`; el objeto lleva un identificador persistente de entrega para detectar reclamaciones repetidas tras reinicios.

## Comandos
- `/tienda comprar <tienda> <MATERIAL> <cantidad>`
- `/tienda reclamar`

El checkout por comando permite hasta un stack por compra. La interfaz de compra NPC y los flujos de venta/recompra se implementarán en el adaptador de NPC-LIFE.

## Seguridad
Paper es autoridad sobre AC, precios y stock. La cotización es informativa; el checkout recalcula precio y reserva stock dentro de la transacción. No se acepta precio ni saldo enviados por el cliente.

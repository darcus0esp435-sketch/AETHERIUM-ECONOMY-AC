# Economy 0.4.3 — mercados NPC y precios con métricas persistentes

El checkout de mercados NPC usa una transacción SQLite para saldo del comprador, tesoro del vendedor, stock, auditoría y recibo pendiente. La API `NpcMarketApi` se publica por Bukkit ServicesManager y se consume desde Civilizations y NPC-LIFE.

La API de compra ya no acepta demanda ni oferta del cliente. Economy calcula ambos indicadores a partir de `npc_market_metrics`:
- `demand_count`: aumenta al completar compras.
- `supply_count`: aumenta cuando un administrador repone stock.
- Los dos contadores persisten en SQLite y alimentan el precio dinámico.

El comprador no puede comprar en su propia tienda. El propietario de la civilización se conserva en el recibo para que Divinidades pueda registrar el acontecimiento sin confundir a la constelación propietaria con el comerciante técnico.

Las compras crean entregas pendientes; `/tienda reclamar` entrega el objeto y marca el recibo como entregado. El cliente nunca decide el saldo, el precio final ni el stock.

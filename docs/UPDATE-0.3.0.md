## Novedad 0.3.0

Se incorpora `ShopPricingService`, una regla determinista de precios para futuras tiendas de jugadores y NPC.

- Calcula el precio desde precio base, stock, stock objetivo, demanda y oferta.
- Aplica límites mínimo y máximo para evitar oscilaciones abusivas.
- Mantiene el cálculo en el servidor y devuelve importes enteros AC.
- No reemplaza ni modifica el saldo de las cuentas.

**Integración pendiente:** conectar este servicio al inventario persistente de tiendas, registrar compras/ventas y añadir pruebas de mercado y concurrencia.
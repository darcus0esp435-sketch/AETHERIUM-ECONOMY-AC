# Economy AC 0.3.0 — tiendas y precios dinámicos

- Servicio de precios dinámicos para tiendas de jugadores y NPC.
- Factores: precio base, existencias, stock objetivo, demanda y oferta.
- Multiplicadores mínimo/máximo configurables en `config.yml`.
- Comando administrativo `/tienda precio <base_AC> <stock> <stock_objetivo> <demanda> <oferta>`.
- El cálculo ocurre en Paper; el cliente no puede enviar un precio ni modificar saldos.
- Pruebas unitarias para mercado equilibrado, escasez, límite máximo y datos inválidos.

**Alcance:** el comando es una herramienta de cálculo/diagnóstico del mercado. La compra/venta real, stock persistente y conexión con NPC se implementarán en la siguiente fase; no se marcan como terminados.
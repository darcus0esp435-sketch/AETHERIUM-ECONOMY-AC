# Economy 0.4.1 — cotizaciones de comercios NPC y visitantes

Se expone `NpcShopQuoteService` desde el plugin para que NPC-LIFE y Civilizations puedan solicitar cotizaciones autoritativas.

- La cotización lee el stock persistente de SQLite.
- Calcula el precio unitario con el motor de oferta/demanda existente.
- Valida que haya stock para la cantidad solicitada.
- Usa `Math.multiplyExact` para impedir desbordamientos al calcular el total.
- Devuelve precio, cantidad disponible, total y hora de cotización.

Una cotización no reserva stock ni cobra AC. En caja, el consumidor debe volver a validar el stock y ejecutar una transacción económica coordinada antes de entregar el objeto. La compra/venta transaccional completa sigue pendiente.

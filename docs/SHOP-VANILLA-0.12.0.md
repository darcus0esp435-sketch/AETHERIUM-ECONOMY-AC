# AETHERIUM-ECONOMY-AC 0.12.0 — Tienda vanilla dentro de Minecraft

## Alcance
Esta actualización continúa exclusivamente la tienda general de objetos vanilla dentro del servidor Minecraft Paper 1.21.4. No modifica la tienda de la página web ni crea un segundo catálogo web.

La rama parte de `feature/0.11.0-master-price-catalog` (base 0.11.0), por lo que conserva el catálogo vanilla, el puente Paper/Fabric, las entregas reclamables y el cargador de precios por SKU de 0.11.0. El trabajo de la tienda vanilla de 0.10.0 ya está contenido en esta línea de desarrollo; su PR histórico #3 permanece abierto y debe seguirse hasta resolverlo, sin duplicar su código.

## Funciones previstas para 0.12.0
1. Carrito con varios SKU distintos y cantidades editables.
2. Vista previa de cada línea: icono/material vanilla, nombre localizado, cantidad, precio unitario y subtotal.
3. Resumen de compra con total AC, saldo disponible y confirmación explícita.
4. Checkout de carrito atómico en servidor: o se compran todas las líneas o no se compra ninguna.
5. Validación exclusivamente del lado Paper: tienda permitida, Material obtenible, cantidad dentro de límites, precio efectivo, saldo y stock.
6. Un recibo de entrega por línea de carrito, con identificador de operación común para poder rastrear el pedido completo.
7. Reclamación segura de todas las líneas pendientes; inventario lleno o desconexión no debe perder objetos ni cobrar otra vez.
8. Búsqueda y filtros por las 16 categorías vanilla ya definidas.
9. Favoritos e historial de compras como datos por jugador, sin trasladar la tienda al sitio web.

## Contrato de seguridad del carrito
- El cliente Fabric solo envía identificadores de Material y cantidades; nunca se confía en precios, totales, saldos ni existencias enviados por el cliente.
- Limitar el número de líneas por carrito y la cantidad por línea; rechazar paquetes sobredimensionados, duplicados ambiguos, cantidades cero/negativas y materiales técnicos.
- Consolidar SKU repetidos antes de cotizar.
- Calcular subtotales y total con aritmética exacta y detectar overflow.
- Una única transacción SQLite debe validar saldo y stock, debitar al comprador, acreditar tesorería, registrar auditoría y crear recibos para todas las líneas. Ante cualquier error se revierte la operación completa.
- Usar una clave de operación/idempotencia para impedir que reintentos de paquetes dupliquen cargos o entregas.
- No entregar objetos directamente desde el cliente. El servidor conserva los recibos pendientes y confirma cada reclamación una sola vez.
- Las notificaciones y efectos secundarios se ejecutan después del commit; no pueden revertir ni duplicar una compra ya confirmada.

## Precios y separación de catálogos
- Mantener `aetherium:vanilla` como tienda general.
- Los precios propuestos de `vanilla-shop-prices.yml` siguen desactivados hasta aprobación explícita del Arquitecto.
- No activar automáticamente precios sugeridos ni IA económica; `recommendation_only` y `auto_apply: false` se mantienen.
- Los lotes definidos por la lista maestra (por ejemplo, tablones y antorchas) no se convierten silenciosamente en precio unitario. Se habilitan solo cuando el modelo de paquetes esté implementado y probado.
- `aetherium:worlds-special` permanece como catálogo físico independiente, vacío y desactivado. No mezclar materiales de AETHERIUM-WORLDS con los vanilla.

## Responsabilidades
- Economy AC / Paper: autoridad de precios, saldo, checkout atómico, auditoría, idempotencia y recibos.
- AETHERIUM-VISUALS / Fabric: pantalla de tienda, búsqueda, filtros, carrito, confirmación y presentación de resultados.
- El cliente no calcula ni decide el precio cobrado.
- La tienda debe seguir siendo utilizable con el comando `/tienda`; la interfaz Fabric es la presentación enriquecida, no la autoridad económica.

## Criterios de aceptación
- [ ] Comprar varios SKU en una sola operación genera un solo cargo total correcto.
- [ ] Un fallo en cualquier línea revierte todas las líneas, el débito y los recibos.
- [ ] Un reintento con la misma clave de operación no duplica cargos ni entregas.
- [ ] El cliente no puede manipular el precio enviando paquetes falsificados.
- [ ] Las cantidades y los límites de paquetes se validan en servidor.
- [ ] Inventario lleno y desconexión conservan recibos reclamables sin nuevo cobro.
- [ ] Búsqueda y filtros muestran únicamente materiales vanilla permitidos.
- [ ] Los precios propuestos continúan inactivos y la tienda especial de WORLDS sigue separada.
- [ ] Pruebas unitarias, pruebas de integración SQLite, build del plugin Paper y build del cliente Fabric completan correctamente.
- [ ] Smoke test del JAR sombreado y prueba manual en servidor Paper 1.21.4 antes de considerar la versión lista.

## Estado de esta rama
Documento de alcance y contrato técnico inicial. No declara implementado el carrito, no cambia la versión publicada del plugin y no activa precios. La versión 0.12.0 solo se marcará como terminada cuando el código, las pruebas y los artefactos de Paper/Fabric estén verificados.

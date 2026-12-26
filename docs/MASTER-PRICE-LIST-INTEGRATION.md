# Integración de la lista maestra de precios — Economy AC 0.11.0

## Objetivo

Importar la propuesta de `AETHERIUM-CORE/docs/MASTER_PRICE_LIST.md` como datos comerciales versionados, sin convertirla automáticamente en precios activos.

## Fuente y archivo de importación

- Fuente: AETHERIUM-CORE, lista maestra 0.1.0.
- Importación preparada: `config/catalogs/vanilla-shop-prices.draft.yml`.
- Catálogo: `aetherium:vanilla`.
- Moneda: AC.
- Estado de activación: **deshabilitado / borrador**.
- La propuesta conserva los valores por producto como `proposed_unit_price_ac`; el cargador solo acepta `approved_unit_price_ac` cuando `activation.enabled: true` y `activation.mode: approved`.
- El archivo se instala como `plugins/AetheriumEconomy/vanilla-shop-prices.yml`; el recurso incluido está desactivado por defecto.

## Por qué no se activan los precios todavía

La rama 0.10.0 ya tiene una tienda vanilla funcional en código, pero su puente registra una base de 3 AC y serializa 3 AC para todos los materiales. El servicio de mercados actual calcula el precio base a nivel de tienda, no a nivel de SKU. Por eso, cargar esta lista sin ampliar primero el modelo de precios por artículo haría que la interfaz mostrara importes distintos a los cobrados por el servidor.

La rama 0.11.0 añade una tabla persistente de precios por SKU. El mismo precio base aprobado se usa en la cotización y en el checkout transaccional; el catálogo Fabric recibe ese precio desde el servidor. Los SKUs sin precio individual mantienen el cálculo anterior de la tienda.

## Reglas de activación obligatorias

1. No activar hasta que el Arquitecto apruebe los importes.
2. El servidor es la autoridad: nunca confiar en el precio enviado por Fabric.
3. La cotización y la compra deben resolver el mismo precio del SKU desde Economy.
4. El precio dinámico de IA queda en modo recomendación; `auto_apply: false`.
5. Cambios propuestos deben respetar los límites de ±10% por revisión y ±20% acumulado respecto de la base aprobada.
6. Los precios no pueden bajar de 1 AC.
7. Recompra permanece desactivada.
8. Ningún producto puede incorporarse solo porque exista como Material de Paper.

## Cobertura inicial

Se mapearon únicamente identificadores vanilla inequívocos de la propuesta 0.1.0. Los lotes (tablones y antorchas, ambos vendidos en paquetes de cuatro en la fuente) quedan excluidos hasta que el checkout soporte SKU de paquete. No se deben convertir silenciosamente a precio unitario.

## Tienda física de AETHERIUM-WORLDS

Se reserva el ID independiente `aetherium:worlds-special`, propiedad de `AETHERIUM-WORLDS`. Su presentación prevista es una estructura física dentro del mundo. El catálogo queda vacío y desactivado hasta que se defina qué productos ofrecerá el Arquitecto.

**Prohibido:** incorporar materiales, bloques, minerales, herramientas u objetos propios de AETHERIUM-WORLDS a `aetherium:vanilla`.

## Responsabilidades

- Economy AC: precios efectivos, cotizaciones, saldo, transacciones, stock y auditoría.
- Fabric / AETHERIUM-VISUALS: presentación y selección; no calcula ni decide el precio.
- AETHERIUM-WORLDS: define y conserva su catálogo dedicado.
- IA económica: analiza y recomienda; no activa SKUs ni aplica cambios automáticamente.

## Estado de entrega

- [x] Identificar la lista maestra y su versión.
- [x] Preparar el borrador de importación por SKU.
- [x] Separar el catálogo físico de WORLDS con ID independiente.
- [x] Dejar explícitamente deshabilitada la activación.
- [ ] Implementar precio base por SKU en la API y persistencia de Economy.
- [ ] Hacer que catálogo, cotización y compra compartan el mismo precio.
- [ ] Añadir pruebas de consistencia de precio, reintentos y límites.
- [ ] Recibir aprobación de los precios por parte del Arquitecto.
- [ ] Ejecutar build y pruebas Paper/Fabric; luego probar en servidor real.

## Historial

- 0.11.0 — añade precios base persistentes por SKU, carga validada y desactivada por defecto, sincronización catálogo/cotización/checkout y tienda WORLDS separada. No activa precios propuestos.

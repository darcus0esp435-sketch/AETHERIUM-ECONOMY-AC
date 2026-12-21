# Catálogo completo de precios de la tienda vanilla (BORRADOR)

Archivos (en `config/catalogs/`):
- `vanilla-shop-prices.full-draft.yml` — precios propuestos para **1369 ítems** de Minecraft 1.21.4 (formato del plugin).
- `vanilla-shop-prices.full-draft.csv` — lo mismo para revisar en una hoja de cálculo.

**Estado: inactivo.** Nada cambia en el servidor hasta que se apruebe. Hoy la tienda vende todo a 3 AC.

## Cómo se calcularon los precios
Todos son enteros en AC (1 AC = una moneda de cobre).
1. **Anclas:** los precios del catálogo maestro actual se respetan (salvo `WATER_BOTTLE`, ver abajo) (tierra 1, piedra 2, tronco 3, carbón 4, hierro en bruto 7, diamante 45, yunque 45…).
2. **Minerales:** lingote de hierro 10, oro 15, cobre 6, esmeralda 30, diamante 45, netherita 2000; los bloques valen 9 veces el lingote.
3. **Recetas:** herramientas y armaduras = suma de materiales + 10 % de artesanía (picos, espadas, cascos… de madera a netherita).
4. **Familias:** maderas (12 tipos), colores (16 tintes), piedra y ladrillos, cobre y sus variantes; losas valen la mitad que el bloque.
5. **Ítems de supervivencia difíciles de obtener** (tótem 150, élitros 1500, estrella del Nether 1500, baliza 1500, mazo 2500).
6. **Solo creativo (98 ítems):** huevos de aparición, bloques infestados, huevo de dragón, bóvedas y claves de prueba… se proponen a **5000 AC** para que no se vendan a precio bajo. Mejor aún: excluirlos de la tienda (ver abajo).

La columna `basis` de cada fila indica el origen: `anchor` (precio explícito), `derived` (receta o familia) o `creative_only`.

## Resumen por categoría (sin ítems solo creativo)
| Categoría | Ítems | Mín. | Mediana | Máx. |
|---|---|---|---|---|
| Acuáticos | 54 | 1 | 4 | 1500 |
| Alquimia | 11 | 3 | 12 | 44 |
| Construcción | 203 | 1 | 2 | 12 |
| Combate | 51 | 1 | 60 | 2500 |
| Decoración | 278 | 1 | 4 | 300 |
| El End | 35 | 3 | 260 | 1500 |
| Agricultura | 19 | 1 | 2 | 12 |
| Comida | 47 | 1 | 4 | 1500 |
| Minerales | 125 | 2 | 54 | 15000 |
| Otros | 32 | 1 | 4 | 250 |
| Naturaleza | 94 | 1 | 2 | 60 |
| Nether | 83 | 1 | 3 | 1500 |
| Redstone | 74 | 1 | 13 | 120 |
| Herramientas | 37 | 4 | 36 | 2241 |
| Transporte | 28 | 4 | 12 | 1500 |
| Utilidad | 100 | 1 | 9 | 1500 |

## Qué revisar primero
- Precios de minerales y netherita (definen toda la economía de objetos caros).
- Herramientas y armaduras: ¿se quiere más de +10 %?
- Ítems "solo creativo": confirmar que se excluyen.
- La tienda sigue sin recompra (`buyback.enabled: false`).

## Importante antes de activar
- **Ítems sin precio en el catálogo se venden al precio base (3 AC).** Por eso están todos listados.
- `WATER_BOTTLE`, que figura en el catálogo maestro actual, **no es un Material de Paper** (la botella de agua es `POTION`). Si se activa ese archivo tal cual, el plugin rechazará el catálogo ("SKU o precio inválido"). Este borrador completo no lo incluye.
- Los ítems solo creativo conviene sacarlos de la tienda en el código (`isAdminOnly` en `VanillaShopBridge`); es un cambio pequeño que no se hizo para no tocar la tienda sin aprobación.

## Cómo activarlo (solo tras aprobar)
1. Ajustar los precios en el YAML (o CSV y regenerar).
2. `python3 tools/approve_price_catalog.py config/catalogs/vanilla-shop-prices.full-draft.yml src/main/resources/vanilla-shop-prices.yml`
3. Compilar y desplegar; el plugin cargará los precios aprobados y los aplicará (`/economia reload`).
Para regenerar el borrador: `python3 tools/generate_price_catalog.py <items.json de minecraft-data 1.21.4> config/catalogs/vanilla-shop-prices.full-draft.yml`.

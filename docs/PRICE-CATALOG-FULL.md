# Catálogo vanilla dinámico — Paper / Minecraft 26.4.1

La tienda ya no depende de una lista estática de Material de una versión anterior. En Paper 26.4.1, VanillaShopBridge y VanillaShopGui enumeran Material.values() del propio servidor y aplican una única regla de elegibilidad compartida: solo objetos válidos, no aire, no legacy y no materiales administrativos o exclusivos de creativo.

## Cobertura

- Bloques de construcción, variantes, losas, escaleras, muros y bloques decorativos.
- Armaduras, armas, herramientas, escudos, arcos y objetos de combate.
- Comida, cultivos, semillas y productos animales.
- Minerales, menas, recursos en bruto, lingotes y gemas.
- Decoraciones, redstone, mecanismos, transporte, alquimia, Nether, End y objetos utilitarios.
- El catálogo se envía al cliente Fabric en lotes de 54; el inventario Paper usa el mismo registro de materiales.

## Precios

VanillaShopCatalogPolicy asigna un precio de respaldo positivo por familia para cualquier material nuevo que Paper 26.4.1 exponga. Los precios explícitos aprobados en vanilla-shop-prices.yml tienen prioridad. De esta manera, un material nuevo no queda sin precio ni cae automáticamente al antiguo precio genérico de 3 AC.

Los precios de respaldo son reglas automáticas de cobertura, no una aprobación económica individual del Arquitecto. Se deben revisar antes de convertirlos en precios definitivos del catálogo maestro.

## Validación

FullPriceCatalogDraftTest usa la misma Paper API 26.4.1 que la compilación y recorre todos los valores de Material. Verifica que cada objeto elegible tenga categoría y precio positivo, y que las filas de precios existentes sigan siendo materiales válidos y no duplicados.

Los materiales administrativos y exclusivos de creativo (por ejemplo, huevos de aparición y bloques de comando) se excluyen del catálogo y también del checkout.

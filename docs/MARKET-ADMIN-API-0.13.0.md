# AETHERIUM-ECONOMY 0.13.0 — API administrativa de mercados

## Objetivo
Proporcionar la API Paper que necesita AETHERIUM-VISUALS 0.41.0 para crear, configurar y editar mercados desde una interfaz Fabric. La tienda vanilla de 0.12.0 sigue siendo independiente y funcional; esta versión añade administración sin trasladar autoridad económica al cliente.

## Recursos persistentes
- **MarketDefinition**: id estable, nombre, descripción, tipo, propietario, mundo, estado, revisión actual y fechas.
- **CategoryDefinition**: id, mercado, nombre visible, icono permitido, descripción y orden.
- **ListingDefinition**: id, categoría, item key permitido, nombre visible, descripción, precio AC, stock, límite por compra y estado.
- **InterfaceDefinition**: tema permitido, título/subtítulo, iconos, orden de paneles, slots y paginación.
- **MarketAuditEntry**: actor, mercado, revisión anterior/nueva, acción, resumen del cambio y timestamp.

Las definiciones se almacenan en SQLite con migraciones incrementales y restricciones. Los registros vanilla, NPC y WORLDS mantienen sus namespaces y permisos separados.

## Operaciones previstas
- market_admin_list: listar mercados visibles para el actor.
- market_admin_get: cargar definición y revisión.
- market_admin_create: crear un mercado en estado DRAFT.
- market_admin_update: actualizar metadatos, categorías y listings.
- market_admin_preview: validar y devolver vista previa sin publicar.
- market_admin_publish: publicar una revisión validada.
- market_admin_pause: pausar un mercado publicado.
- market_admin_restore: restaurar una revisión anterior.

Cada operación de escritura exige expectedRevision; si la revisión no coincide, se devuelve conflicto y no se sobrescriben cambios.

## Seguridad
- Paper valida permisos en cada operación; nunca se confía en que la UI oculte controles.
- Solo roles autorizados pueden crear o administrar mercados; los propietarios de tiendas de jugador quedan limitados a sus propios mercados.
- Precio y stock se validan en servidor; precio no negativo, cantidad/stock dentro de límites y artículo permitido.
- No se admiten comandos, scripts, NBT arbitrario, rutas de clases ni código ejecutable en definiciones.
- Publicar, pausar y restaurar requiere confirmación del servidor y genera auditoría.
- Las transacciones de persistencia son atómicas; un error no deja una publicación parcial.
- La tienda vanilla aetherium:vanilla conserva su configuración global y no se convierte automáticamente en un mercado editable por jugadores.
- Los mercados de AETHERIUM-WORLDS continúan separados y no aparecen en el mercado general salvo integración explícita.

## Protocolo
- Mantener aetherium:market_buy, aetherium:market_catalog y aetherium:market_result para compras.
- Añadir canales administrativos versionados independientes para solicitudes, snapshots y resultados.
- Limitar tamaño de paquete, longitud de strings, número de categorías/listings y frecuencia de solicitudes.
- Identificar actor desde la sesión Bukkit; nunca aceptar UUID de actor proporcionado por el cliente como autoridad.
- Enviar al cliente solo datos visibles para su permiso.
- El cliente envía cambios propuestos y expectedRevision; Paper valida, persiste y responde con la definición canónica.

## Integración con VISUALS
VISUALS 0.41.0 proveerá:
- Panel de mercados y selector.
- Editor de nombre, descripción, tipo y permisos visibles.
- Editor de categorías y artículos.
- Editor de precios y stock.
- Diseñador de interfaz con vista previa.
- Guardar borrador, publicar, pausar y restaurar revisión.
- Mensajes claros de permiso denegado, validación, conflicto de revisión y resultado.

La interfaz debe deshabilitar acciones administrativas si el servidor no anuncia soporte de esta versión. No debe mostrar éxito hasta recibir confirmación de Paper.

## Pruebas requeridas
- Crear y actualizar mercados con permisos válidos e inválidos.
- Rechazar precios negativos, cantidades fuera de límites y materiales no permitidos.
- Conflictos de revisión y escrituras simultáneas.
- Rollback SQLite ante fallos de persistencia.
- Aislamiento de mercado vanilla, NPC y WORLDS.
- Pruebas de payload: tamaño máximo, campos truncados, protocolo incompatible y spam.
- Smoke test del JAR sombreado y prueba manual Paper 1.21.4 + Fabric 1.21.4.

## Estado
Esta rama documenta el contrato de la versión 0.13.0. La implementación comienza después de cerrar y probar manualmente la tienda 0.12.0. No se habilita ningún endpoint que no tenga validación Paper, persistencia, auditoría y pruebas.

## Subastas existentes y conexión visual

El motor de subastas ya existe en esta rama de Economía:
- AuctionService conserva el objeto serializado en custodia SQLite.
- Las pujas se retienen; al superar una puja se devuelve el saldo al postor anterior.
- Se impide pujar en la propia subasta y se valida saldo/cuenta activa.
- Hay incremento mínimo configurable, límite de publicaciones activas y anti-sniping.
- Al vencer, se liquida al vendedor menos impuesto; los objetos ganados, no vendidos o cancelados se reclaman de forma segura.
- AuctionServiceTest cubre pujas retenidas, reembolsos, anti-sniping, concurrencia, liquidación, impuestos y reclamos.

La siguiente integración con VISUALS no creará un segundo motor de subastas. Añadirá canales Paper versionados para explorar, consultar detalle, crear, ofertar, listar las propias, cancelar cuando esté permitido y reclamar. Cada operación debe delegar en AuctionService; el servidor serializa el objeto y determina precio mínimo, tiempo restante, resultado y permisos. El cliente no envía importes finales ni estado de ganador como autoridad.

La GUI Fabric incluirá explorar, detalle, publicar, mis subastas, reclamar y resultado. Los clientes vanilla conservarán los comandos existentes /subasta ver, /subasta crear, /subasta pujar, /subasta cancelar y /subasta reclamar.

La extensión de red se implementará después de cerrar y probar manualmente la tienda 0.12.0; no activar acciones visuales hasta que los canales estén registrados en Paper y cubiertos por pruebas.
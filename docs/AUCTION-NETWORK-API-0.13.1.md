# AETHERIUM Economy 0.13.1 — Puente Paper para Casa de Subastas

## Objetivo
Exponer el AuctionService existente a AETHERIUM-VISUALS mediante canales Fabric/Paper versionados. No crear un motor nuevo, una segunda tabla de subastas ni otra billetera. El saldo AC, custodia, pujas, reembolsos, liquidación e impuestos siguen en AETHERIUM-ECONOMY.

## Servicio existente
La rama base ya contiene:
- `AuctionService.create/browse/mine/bid/cancel/settleDue/pending/claim/releaseClaim`.
- Custodia del ItemStack serializado en SQLite.
- Retención de la puja y reembolso del postor superado dentro de transacciones.
- Anti-puja propia, incremento mínimo y anti-sniping.
- Liquidación al vendedor menos impuesto y reclamos de objetos.
- `AuctionCommands` y pruebas unitarias de AuctionService.

El puente debe delegar en ese servicio y reutilizar `CoinItems`/la ruta de entrega segura existente cuando corresponda.

## Canales
Namespace `aetherium:auction_*`, protocolo inicial 1. Registrar payloads C2S y S2C únicamente cuando el plugin/mod cliente esté conectado. Límite duro recomendado: 16 KiB por paquete, máximo 20 entradas por respuesta, strings de máximo 128 caracteres y rechazo de datos sobrantes.

### Solicitudes cliente → servidor
- `auction_browse_request`: versión, página (base 0), tamaño solicitado (1–20).
- `auction_detail_request`: versión, auctionId.
- `auction_create_request`: versión, precio inicial AC, duración solicitada y slot/mano.
- `auction_bid_request`: versión, auctionId, cantidad AC.
- `auction_mine_request`: versión, página.
- `auction_cancel_request`: versión, auctionId.
- `auction_claim_request`: versión, auctionId.

El actor siempre es `Player#getUniqueId()` de la conexión Bukkit. Nunca aceptar UUID de actor, nombre, saldo, precio final, puja mínima, ganador, impuesto ni tiempo restante enviados por el cliente.

## Respuestas servidor → cliente
- `auction_snapshot`: versión, lista paginada de resúmenes activos o propios.
- `auction_detail`: versión y resumen completo.
- `auction_claimables`: versión y lista de objetos reclamables.
- `auction_result`: versión, operación, código estable, éxito y mensaje localizado/acotado.
- `auction_closed`: versión e información de resultado visible para vendedor/postor.

Cada resumen contiene ID, etiqueta segura, cantidad, precio inicial, puja actual, puja mínima calculada por servidor, indicador de mejor postor solo para el actor, y endsAt en epoch millis. No transmitir el blob del objeto ni NBT al cliente.

## Operaciones y validaciones
### Explorar / detalle / mis
Ejecutar consultas SQLite fuera del hilo principal; volver al hilo Bukkit para enviar payloads. Páginas limitadas y orden estable. Los detalles no deben exponer UUID completos de otros jugadores ni datos privados.

### Publicar
1. Validar versión, duración permitida, precio inicial positivo y límites de frecuencia.
2. Leer el ItemStack real del slot en Bukkit main thread; rechazar AIR, stacks inválidos o items bloqueados.
3. Clonar/serializar el objeto de servidor y retirar el stack de inventario en el hilo principal con una reserva temporal inequívoca.
4. Crear la subasta mediante AuctionService fuera del hilo principal.
5. Si la creación falla, devolver el objeto reservado sin duplicarlo; si el jugador desconecta durante el proceso, conservar una entrega de recuperación segura.
6. Confirmar al cliente solo tras persistencia exitosa.
No aceptar ItemStack, bytes NBT ni cantidad de objeto suministrados por el cliente.

### Pujar
Validar ID y cantidad positiva; delegar en `AuctionService.bid`. El servidor determina la puja mínima y el tiempo anti-sniping. Un resultado de rechazo debe incluir el mensaje real (saldo insuficiente, propia subasta, oferta baja, cerrada o cuenta bloqueada) sin revelar datos sensibles.

### Cancelar
Delegar en `AuctionService.cancel`. Solo propietario y sin pujas. No confiar en un estado local de UI.

### Reclamar
Consultar `pending(player)`, y para el ID solicitado reclamar atómicamente con `claim(player,id)`. La entrega física del ItemStack ocurre exclusivamente en el hilo principal. Si inventario lleno, desconexión, material inválido o fallo de entrega, llamar `releaseClaim` y dejar la reclamación disponible. Añadir identificador de entrega/PDC para recuperación y prevención de duplicados en caso de interrupción.
La respuesta exitosa se envía después de la entrega real, nunca antes.

## Seguridad operacional
- Rate limit por jugador y operación; máximo 4 consultas/segundo y 1 acción mutante cada 2 segundos (valores configurables).
- Rechazar payload truncado, mayor al límite, versión desconocida, ID <= 0, precio/cantidad <= 0, páginas fuera de rango y bytes sobrantes.
- Ejecutar JDBC y lógica de AuctionService en async; toda lectura/escritura Bukkit de inventario en main thread.
- No enviar mensajes de éxito antes de commit y confirmación de entrega.
- Desconexión cancela respuestas pendientes, no una transacción ya comprometida.
- Mantener los comandos vanilla `/subasta ver`, `crear`, `pujar`, `mis`, `cancelar`, `reclamar`.
- Si cliente no anuncia protocolo compatible, la interfaz visual no ofrece acciones y los comandos siguen disponibles.

## Pruebas requeridas
1. Payloads: versión, límite de bytes, campos truncados/sobrantes, cantidades negativas, IDs inválidos, spam.
2. Publicar: slot vacío, stack parcial, desconexión durante reserva, fallo SQLite y rollback del inventario.
3. Pujar: puja mínima, fondos insuficientes, puja propia, dos pujas concurrentes y reembolso del postor anterior.
4. Cancelar: vendedor correcto, usuario ajeno, subasta con pujas.
5. Reclamar: ganador, vendedor sin venta, cancelada, inventario lleno, reconexión y repetición de la solicitud.
6. Contrato de integración con AETHERIUM-VISUALS 0.42.0.
7. CI, smoke test del JAR y prueba manual Paper 1.21.4 + Fabric 1.21.4.

## Estado de implementación
- `AuctionNetworkBridge` registra los canales Paper de entrada/salida y delega en el `AuctionService` existente.
- Implementadas solicitudes de explorar, detalle, mis subastas, publicar, pujar, cancelar y reclamar.
- Consultas y transacciones SQLite se ejecutan async; lectura/reserva/entrega de inventario en el hilo principal Bukkit.
- Paper valida permisos, versión, tamaño de paquete, slot real, precio, duración, límites de tamaño del objeto y frecuencia de mutaciones.
- Los reclamos se marcan atómicamente; la entrega de ItemStack ocurre en el hilo principal y se libera el reclamo si falla la deserialización.
- Pendiente: CI completa, pruebas de contrato y prueba manual Paper 1.21.4 + Fabric 1.21.4. La recuperación ante cierre abrupto del proceso durante una entrega necesita una fase adicional antes de producción.

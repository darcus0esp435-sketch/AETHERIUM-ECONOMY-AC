# Changelog

## 0.1.0 - Base inicial
- Estructura Gradle para Java 21 y Paper 1.21.4.
- Moneda única AC y siete denominaciones físicas configurables.
- SQLite con esquema inicial y auditoría de transacciones.
- Servicio de cuentas y transferencias atómicas.
- Comandos /saldo y /economia.
- GitHub Actions para compilación y pruebas.


## 0.2.0
- Añadido `/pagar` para transferencias a jugadores conectados con transacción SQLite.
- Añadido `/historial` para consultar movimientos auditados.
- Añadido API de consulta de últimos movimientos con límite máximo de 50 registros.
- El servidor valida saldo, importe, destinatario y límites; el cliente no puede fijar saldos.

## 0.4.4 - Endurecimiento
- Empaquetado: el JAR ya no reubica `org.sqlite` (el driver usa JNI ligado a su paquete original). CI ejecuta `.github/smoke/ShadedJarSmoke.java` contra el JAR final y comprueba que carga la biblioteca nativa y confirma una transferencia.
- SQLite: conexiones con `transaction_mode=IMMEDIATE`; las transacciones que primero leen y luego escriben esperan por `busy_timeout` en vez de fallar al instante con `SQLITE_BUSY_SNAPSHOT`.
- `/tienda reclamar` reclama primero (atómico en base de datos) y entrega después; si no se puede entregar la reclamación se libera. Repetir el comando ya no puede duplicar objetos. Nuevo `NpcMarketApi.releaseDelivery` (método `default`, compatible).
- Pruebas de concurrencia contra SQLite real: compras (sin sobreventa, dinero conservado), reclamos (un único ganador) y transferencias (sin saldos negativos).
- `/economia info` y el log de arranque muestran la versión real del plugin.

### Limitación conocida
Si el servidor se corta justo después de reclamar una entrega y antes de entregarla, la entrega queda marcada como reclamada sin objeto (nunca duplicada). Un administrador puede restaurarla con `releaseDelivery`.

## 0.5.0 - Monedas físicas, administración e integridad
- **Monedas físicas** (`/retirar <cantidad>`, `/depositar`): cada moneda tiene serie única y firma HMAC-SHA256; su valor se registra en la base de datos y solo puede canjearse una vez (cambio atómico de estado). Un objeto falsificado, copiado, editado o creado por comandos no se convierte en dinero. Denominaciones configurables en `currency.physical-denominations`. Los objetos no apilan y no sirven como ingrediente de crafteo.
- Si el jugador no tiene espacio (o se desconecta) tras un retiro, el dinero vuelve a su saldo.
- **Administración auditada**: `/economia dar|quitar|bloquear|desbloquear|auditoria|integridad|respaldo`. Motivo obligatorio, permisos granulares (`aetherium.economy.admin.*`), límites por operación y por día, todo registrado en `economy_audit`.
- **Cuentas bloqueadas**: no pueden transferir, recibir, comprar en mercados NPC ni retirar/depositar monedas.
- **Comprobación de integridad** (invariante: saldos + monedas en circulación = emitido − destruido) al iniciar y bajo demanda.
- **Respaldos** consistentes (`VACUUM INTO`) manuales y programados con retención (`backup.*`).
- **Esquema v2** con migración versionada en una transacción: nuevas tablas `economy_coins`, `economy_audit`, columna `frozen`, y asiento `LEGACY_BASELINE` para que el saldo previo cuadre con el libro mayor. Una base de datos de versión posterior se rechaza.
- El saldo inicial de una cuenta nueva queda registrado en el libro mayor (`STARTING_BALANCE`).
- `/pagar` acepta sufijos enteros (`1k`, `10m`, `3b`).

### Notas de actualización
- Se crea `plugins/AetheriumEconomy/coin-secret.key` en el primer arranque. **Haz copia de seguridad: si se pierde, las monedas emitidas dejan de ser canjeables.** Nunca se sobrescribe.
- Haz una copia de `economy.db` antes de actualizar (la migración es irreversible).

## 0.6.0 - Banco
- Nuevo `/banco [saldo] | depositar <n> | retirar <n>`: ahorros separados del monedero. Mover dinero entre monedero y banco no crea ni destruye suministro (atómico, sin saldos negativos, respeta cuentas bloqueadas y el saldo máximo).
- Interés opcional (`bank.interest-bps-per-day`, **0 = desactivado por defecto**): se abona como máximo una vez por día y cuenta (idempotente), con tope por cuenta y tope total de emisión en 24 h; las cuentas bloqueadas no cobran. Cada abono queda en el libro (`BANK_INTEREST`) y en la auditoría.
- La comprobación de integridad incluye los saldos bancarios y cuenta el interés como dinero emitido.
- Esquema v3 (tabla `bank_accounts`), migración automática en una transacción. Haz copia de `economy.db` antes de actualizar.

### Limitación conocida
El interés se calcula sobre el saldo bancario al ejecutarse el abono diario: quien deposita justo antes y retira justo después puede cobrar un día. Los topes y la tasa 0 por defecto limitan el efecto; un cálculo por saldo mínimo diario queda para una versión posterior.

## 0.7.0 - API pública, autocompletado y /patrimonio
- **API pública** `EconomyApi` (v1) registrada en el ServicesManager: saldo, banco, patrimonio y transferencias. No puede crear dinero. Documentada en `docs/API.md`.
- **Autocompletado** (Tab) para `/pagar`, `/retirar`, `/banco`, `/tienda` y `/economia` (los subcomandos de administración solo se sugieren a quien tiene permiso).
- Nuevo `/patrimonio`: monedero + ahorros del banco + total.

## 0.8.0 - Mercado de jugadores
- Nuevo `/mercado vender <precio_total> | ver [página] | mis | comprar <id> | cancelar <id> | reclamar`. El objeto queda **en custodia** dentro de la base de datos mientras la oferta está activa (no existe en ningún inventario, no se puede duplicar). Se vende lo que llevas en la mano; las monedas físicas no se pueden listar.
- La compra es una sola transacción atómica: solo un comprador puede ganar, el dinero pasa al vendedor y el **impuesto de venta se destruye** (`market.tax-bps`, 5 % por defecto; `MARKET_TAX` en el libro). Cuentas bloqueadas no operan; no se puede comprar la propia oferta.
- La entrega es "claim-first": cada objeto se entrega una sola vez; si el inventario está lleno el reclamo se libera y queda pendiente. Cancelar o vencer una oferta devuelve el objeto a su dueño por la misma vía.
- Límites: ofertas activas por jugador y duración configurables (`market.*`). Ofertas vencidas se procesan cada 5 minutos.
- La integridad económica cuenta el impuesto como dinero destruido. Esquema v4 (tabla `market_listings`); haz copia de `economy.db` antes de actualizar.

### Limitación conocida
Una oferta guarda el objeto serializado por Paper; si una actualización futura de Minecraft cambia el formato de un objeto, Paper intenta migrarlo al leerlo. Un objeto ilegible no se pierde: queda sin reclamar en la base de datos y se registra un error.

## 0.9.0 - Subastas
- Nuevo `/subasta crear <precio_inicial> [horas] | ver [página] | mis | pujar <id> <cantidad> | cancelar <id> | reclamar`. Se subasta lo que llevas en la mano; el objeto queda en custodia en la base de datos.
- **La puja más alta queda retenida** (se debita al postor) y se **devuelve en la misma transacción** en que otro la supera. El dinero retenido cuenta en la comprobación de integridad. Cada puja debe superar a la anterior al menos `auctions.min-increment-bps` (5 %).
- **Antisniping:** una puja en los últimos 2 minutos alarga el cierre 2 minutos.
- Al cerrar (tarea cada 30 s, segura de repetir) el vendedor cobra el precio menos el impuesto, que se destruye (`MARKET_TAX`); sin pujas el objeto vuelve al vendedor. Si el vendedor superaría el saldo máximo, la liquidación se pospone sin perder dinero.
- Se avisa al vendedor y al ganador si están conectados. La entrega es "claim-first" (una sola vez), igual que el mercado.
- Esquema v5 (tabla `auctions`). Haz copia de `economy.db` antes de actualizar.



## 0.12.0 - Tienda vanilla dentro de Minecraft
- Añadida GUI nativa de inventario Paper para abrir la tienda vanilla con `/tienda` (funciona también sin el mod Fabric).
- Añadido carrito con varios materiales, ajuste de cantidades, vista previa del total calculada desde las cotizaciones del servidor y confirmación de compra.
- Añadido checkout SQLite atómico multi-SKU: o se cobran y reservan todas las líneas, o se revierte el carrito completo.
- Añadida clave de operación para reintentos idempotentes y un recibo de entrega por artículo; las entregas se reclaman con `/tienda reclamar`.
- Añadidas pruebas para compra múltiple, rollback ante stock insuficiente y reintentos sin doble cobro.
- Añadidas 16 categorías dentro del inventario, búsqueda con `/tienda buscar <texto>`, favoritos persistentes (clic central sobre el objeto o `/tienda favoritos`) e historial con estado de entrega (`/tienda historial`).
- Se mantienen los precios SKU y la autoridad de Paper; los precios propuestos siguen desactivados y los catálogos especiales de WORLDS permanecen separados.
- Pendiente de validar CI, pruebas, JAR y prueba manual en Paper 1.21.4 antes de declarar 0.12.0 listo.
## 0.14.0 - Contratos (sobre la base 0.13.1)
- Nuevo `/contrato crear <recompensa> <descripción> | ver [página] | mis | aceptar | entregar | abandonar | aprobar | rechazar | cancelar <id>`.
- **La recompensa queda retenida** al crear el contrato (el empleador paga por adelantado) y cuenta en la comprobación de integridad. Flujo: abierto → aceptado → entregado → completado; el trabajador cobra la recompensa menos el impuesto (5 %, destruido).
- **Protecciones para ambos lados:** el empleador solo puede rechazar una entrega 2 veces; si no responde en 24 h la entrega se aprueba sola; si nadie acepta (7 días) o el trabajador no entrega en 48 h, la recompensa vuelve al empleador. Cada transición es un cambio atómico de estado: no se puede pagar ni reembolsar dos veces.
- Las cuentas bloqueadas no operan; un reembolso o pago que no se puede hacer (cuenta bloqueada, saldo máximo) se pospone sin perder dinero. Se avisa a los jugadores conectados.
- Esquema v6 (tabla `contracts`). Haz copia de `economy.db` antes de actualizar. Configuración en la sección `contracts` de `config.yml`.

## 0.15.0 - Catálogo completo activo y empresas
- Shop: el catálogo completo de 1.369 precios (Minecraft 1.21.4) viene activado en `vanilla-shop-prices.yml`. **Los precios no están revisados por el Arquitecto**; para volver a los precios base: `activation.enabled: false`.
- Shop: los ítems solo-creativo (huevos de aparición, bloques infestados, huevo de dragón, llaves de prueba, etc.) ya no se venden.
- Catálogo: `catalog_revision`. Si el archivo del servidor es un borrador inactivo y más viejo, se guarda como `.bak` y se reemplaza; un archivo activo o editado nunca se toca.
- Nuevo módulo de empresas (`/empresa`), esquema v7: tesorería compartida, roles dueño/gerente/miembro, invitaciones con vencimiento, tope de pagos de gerentes por 24 h, auditoría, disolución que devuelve la tesorería. La tarifa de fundación se destruye (`COMPANY_FEE`) y la tesorería cuenta como dinero retenido en la comprobación de integridad.

## 0.16.0 - Préstamos entre jugadores
- Nuevo módulo `/prestamo` (esquema v8): el prestamista ofrece y el capital queda retenido; al aceptar, el deudor recibe el capital y devuelve capital + interés fijo. Pagos directos al prestamista, cobro tras el vencimiento (solo lo adeudado y disponible), ofertas que vencen con reembolso. No crea dinero; el capital retenido cuenta en la integridad.
- Configuración nueva: sección `loans`.



## 0.16.1 - Integración con Visual Comercio
- El catálogo vanilla `aetherium:vanilla` se prepara al iniciar Economy, sin esperar a que alguien abra `/tienda`. Así AETHERIUM-CONTROL puede mostrar desde el menú Visual todos los materiales y sus precios.
- Se conserva el stock infinito inicial, los precios aprobados por SKU y la exclusión de objetos solo creativos.
- Compatibilidad de Casa de subastas con AETHERIUM-VISUAL 0.7.1 mediante el protocolo Paper/Fabric `aetherium:auction_*` v1. Paper mantiene la autoridad sobre pujas, custodia, cobros, impuestos y reclamos.
- No se modifica la base de datos ni el esquema SQLite en esta actualización.

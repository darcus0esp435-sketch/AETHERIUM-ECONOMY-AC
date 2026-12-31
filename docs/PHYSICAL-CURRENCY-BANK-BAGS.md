# Sistema monetario físico y banco de AETHERIUM

Estado: especificación aprobada por el Arquitecto para implementación por etapas. Esta documentación no implica que todas las funciones estén implementadas todavía.

## 1. Moneda única y denominaciones oficiales

La economía utiliza una sola unidad contable: AC. Las monedas físicas son denominaciones de esa misma unidad, no divisas separadas.

| Denominación | Valor exacto |
|---|---:|
| Cobre | 1 AC |
| Hierro | 1.000 AC |
| Plata | 1.000.000 AC |
| Oro | 1.000.000.000 AC |
| Platino | 1.000.000.000.000 AC |
| Mithril | 1.000.000.000.000.000 AC |
| Aetherium | 1.000.000.000.000.000.000 AC |

Cada moneda superior equivale a exactamente 1.000 monedas de la denominación inmediatamente inferior. Mithril ocupa el escalón entre Platino y Aetherium; Aetherium es la denominación máxima.

Los valores se almacenan como enteros AC en un tipo de 64 bits con validación contra el saldo máximo. Nunca usar coma flotante para operaciones monetarias.

## 2. Conversión y desglose

Toda conversión utiliza el algoritmo de mayor denominación posible, de mayor a menor. No cambia el valor total.

Ejemplos:
- 100 AC = 100 cobres.
- 1.000 AC = 1 hierro.
- 1.001 AC = 1 hierro + 1 cobre.
- 2.500 AC = 2 hierros + 500 cobres.
- 1.000.000 AC = 1 plata.
- 1.001.000 AC = 1 plata + 1 hierro.

## 3. Bolsa personal bancaria

La bolsa personal utiliza el objeto vanilla Bundle como representación visual, pero necesita almacenamiento controlado por el plugin; no se debe confiar en la capacidad vanilla para aplicar las reglas económicas.

- Cada jugador puede tener una sola bolsa personal bancaria activa.
- El jugador elige su color cuando la obtiene del NPC bancario.
- Capacidad máxima: 1.000 monedas en total, mezclando denominaciones.
- Organización visual: 16 casilleros, con stacks de hasta 64 monedas; el límite real de 1.000 prevalece sobre la capacidad teórica de 1.024.
- Si la bolsa queda vacía, empieza un contador persistente de 60 minutos.
- Si vuelve a entrar al menos una moneda legítima antes del vencimiento, se cancela el contador.
- Si permanece vacía al cumplirse la hora, la bolsa personal desaparece.
- Solo puede recuperarse en el NPC del banco si el jugador ya realizó al menos un depósito bancario válido. Para recuperarla debe retirar 1 cobre; la bolsa nueva se entrega con ese cobre dentro.
- No se puede fabricar, duplicar ni reclamar desde comandos públicos.

## 4. Bolsas temporales de pago

Cada pago físico entre jugadores genera una bolsa temporal independiente.

- El receptor puede tener múltiples bolsas temporales al mismo tiempo; no existe un límite artificial de una bolsa por pago/tienda.
- Cada bolsa contiene el desglose exacto del pago en monedas físicas y tiene un identificador único.
- Cada bolsa temporal vence una hora después de su creación/entrega. Su temporizador es independiente y no se reinicia al moverla, guardarla, desconectarse o cambiar de mundo.
- Antes del vencimiento, el receptor puede abrirla y sacar las monedas.
- Al vencer, desaparece el contenedor temporal y las monedas se entregan al inventario del receptor. Las que no quepan caen al suelo. Si el receptor está desconectado, la liberación queda pendiente y se ejecuta una sola vez cuando vuelva.
- Las bolsas temporales nunca cuentan como bolsa personal ni permiten reclamar una bolsa personal adicional.
- La caducidad elimina el contenedor, nunca el valor monetario.
- La bolsa temporal no puede duplicarse ni reiniciar su contador al transferirse.

El desglose por denominación minimiza la cantidad de monedas. Con la escala 1.000:1, el desglose de cualquier pago entero en AC produce como máximo 999 monedas (si se paga menos de una moneda superior), por lo que cabe en el límite de 1.000 monedas de una bolsa.

## 5. Pago entre jugadores y tiendas

- El pago descuenta el saldo digital del pagador y crea la bolsa temporal para el receptor como una sola operación lógica, con identificador de transacción.
- Si falla la creación/entrega segura de la bolsa, se revierte el pago; nunca descontar sin una entrega recuperable.
- Las tiendas, negocios y vendedores pueden recibir múltiples bolsas temporales de distintos compradores.
- No se convierte automáticamente el contenido de las bolsas recibidas a saldo digital.
- Para depositar esas monedas en el saldo virtual, el jugador debe acudir al NPC bancario.

## 6. NPC bancario y saldo virtual

El mismo NPC bancario ofrece:
- Consultar saldo virtual principal.
- Depositar monedas físicas legítimas al saldo virtual principal.
- Retirar saldo virtual principal como monedas físicas, eligiendo denominaciones o desglose automático.
- Cambiar monedas físicas entre denominaciones.
- Obtener/recuperar la bolsa personal, sujeto a las condiciones anteriores.
- Consultar historial de depósitos y retiros.

Los depósitos de monedas físicas al saldo virtual solo se pueden ejecutar desde una sesión/interacción bancaria autorizada. No debe existir un comando que permita depositar monedas desde cualquier ubicación.

El saldo virtual principal es la cuenta económica normal del jugador (economy_accounts). No confundirla con el producto opcional de ahorros separado (bank_accounts) que ya existe en el código.

## 7. Seguridad y consistencia

- Cada moneda física y cada bolsa tiene identificador único y datos firmados por el servidor.
- La base de datos es la autoridad; el lore, nombre o material visual no determina el valor.
- Una moneda o pago solo se puede canjear/entregar una vez.
- Depósito, retiro, pago y conversión deben ser atómicos o tener un flujo recuperable idempotente.
- Validar inventario antes de retirar. Si no cabe la entrega completa, cancelar sin debitar.
- Las bolsas no se pueden clonar, falsificar, craftear ni duplicar con comandos, tolvas, cofres, muerte o desconexión.
- La expiración se persiste usando timestamps absolutos; no usar solamente tareas en memoria.
- No perder monedas por inventario lleno: dejar drops persistentes en el mundo o una entrega pendiente garantizada si el jugador está offline.
- Todas las operaciones quedan en el libro de auditoría.

## 8. Orden de implementación

1. Aplicar y probar la escala oficial de denominaciones (esta primera etapa).
2. Rediseñar monedas físicas para stacks firmados de hasta 64, manteniendo seriales y prevención de doble canje.
3. Implementar bolsa personal Bundle con 16 casilleros, límite 1.000 y expiración de una hora.
4. Implementar bolsas temporales de pago y entrega segura al vencer.
5. Convertir /pagar y pagos de tiendas/negocios para emitir bolsas temporales.
6. Restringir depósitos/retiros físicos al NPC bancario; integrar la sesión del NPC.
7. Añadir GUI Fabric y pruebas de servidor Paper 26.4.1.
8. Ejecutar pruebas de duplicación, reinicios, desconexiones, inventario lleno, transferencias y concurrencia.

## 9. Estado actual de esta rama

La primera etapa actualiza las siete denominaciones oficiales y migra la configuración antigua al arrancar el plugin. La implementación de bolsas, pagos físicos y la interacción bancaria todavía está pendiente; no desplegar hasta completar y probar las etapas siguientes.

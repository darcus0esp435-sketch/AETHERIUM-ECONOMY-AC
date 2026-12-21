# AETHERIUM Economy 0.4.4 — puente para VISUALS

## Canales (protocolo 1)

El plugin registra estos canales de plugin messaging para clientes Fabric compatibles:

| Dirección | Canal | Datos |
|---|---|---|
| C2S | `aetherium:ac_balance_request` | versión byte |
| S2C | `aetherium:ac_balance` | versión byte, saldo `long` |
| C2S | `aetherium:ac_market_catalog_request` | versión byte, ID tienda UTF |
| S2C | `aetherium:ac_market_catalog` | formato compatible con VISUALS 0.42+ |
| C2S | `aetherium:ac_market_buy` | formato existente de VISUALS |
| S2C | `aetherium:ac_market_result` | formato existente de VISUALS |

## Autoridad y seguridad

- El UUID del comprador se toma de la sesión Paper, nunca del cliente.
- El cliente no envía saldo, precio, stock, propietario ni demanda/oferta.
- El catálogo consulta `NpcMarketApi.stockSnapshot` y `quote`; el checkout llama a `NpcMarketApi.purchase`, que vuelve a validar y transaccionar.
- Las operaciones SQLite se ejecutan en el scheduler asíncrono; los mensajes al jugador se envían en el hilo principal.
- El saldo se serializa como entero AC de 64 bits.

## Configuración operativa

Los módulos de NPC/civilización deben registrar cada tienda mediante `NpcMarketApi.registerShop` y poblar su inventario con `setStock`. La GUI VISUALS actual solicita `aetherium:vanilla`; registrar explícitamente ese ID si se desea usar la tienda general visual. El puente no crea una tienda ficticia ni inventa existencias.

Las entregas permanecen pendientes hasta que el jugador use `/tienda reclamar`. No se transfiere un objeto desde el cliente.

## Fuera del alcance

Este puente no implementa transferencias gráficas, consola administrativa de mercados ni subastas. El servicio Economy 0.4.3/0.4.4 inspeccionado no expone API de subastas; las subastas continúan bajo su implementación de servidor independiente.

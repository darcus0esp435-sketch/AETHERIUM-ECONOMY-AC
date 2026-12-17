# Roadmap del sistema económico AC

## Reglas
- Moneda única: Aether Coins (AC).
- Precios dinámicos basados en oferta, demanda, existencias y actividad.
- Paper es autoridad de saldo y transacciones; el cliente no propone ni modifica saldos.
- SQLite inicial, preparada para migración futura a MySQL.
- Importes almacenados como enteros AC; operaciones auditadas y transaccionales.

## Denominaciones físicas
Cobre = 1 AC; Hierro = 100 AC; Plata = 10.000 AC; Oro = 1.000.000 AC; Platino = 100.000.000 AC; Mithril = 10.000.000.000 AC; Aetherium = 1.000.000.000.000 AC.

## Estado de la rama 0.2.0
Implementado en la rama de trabajo: cuentas, consulta de saldo, transferencias atómicas, /pagar para jugadores conectados, /historial y API de movimientos recientes.

## Etapas siguientes
1. Banco: depósitos, retiros, cuentas, historial bancario y protección ante duplicación.
2. Recompensas y pagos controlados por servidor.
3. Tiendas de jugadores y NPC, stock, proveedores y precios dinámicos.
4. Subastas, empresas y economía de reinos/civilizaciones.
5. GUI Fabric conectada por payloads versionados.
6. Auditoría, límites, anti-exploit y pruebas de concurrencia.

No marcar bancos, tiendas, subastas o empresas como implementados hasta que su código y pruebas existan.

# Empresas (`/empresa`)

Un jugador pertenece como máximo a una empresa. Roles: dueño, gerente, miembro.

| Comando | Quién | Efecto |
|---|---|---|
| `/empresa crear <nombre>` | cualquiera | Funda (tarifa `companies.founding-fee-ac`, se destruye) |
| `/empresa info` / `lista` | cualquiera | Datos y miembros |
| `/empresa invitar <jugador>` | dueño, gerente | Invitación (vence en `invite-minutes`) |
| `/empresa aceptar <nombre>` | invitado | Se une |
| `/empresa salir` | miembro, gerente | Sale (el dueño debe disolver) |
| `/empresa expulsar <jugador>` | dueño; gerente solo a miembros | Expulsa |
| `/empresa ascender\|degradar <jugador>` | dueño | Cambia gerente/miembro |
| `/empresa depositar <cant>` | todos | Aporta a la tesorería |
| `/empresa retirar <cant>` | dueño | Saca de la tesorería |
| `/empresa pagar <jugador> <cant>` | dueño, gerente | Paga a un miembro (gerente: tope por 24 h) |
| `/empresa disolver confirmar` | dueño | Devuelve la tesorería al dueño |

La tesorería es dinero existente retenido (no se crea nada); `/economia integridad` la incluye.

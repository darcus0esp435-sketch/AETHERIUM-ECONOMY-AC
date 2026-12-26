# Catálogo vanilla de AETHERIUM Shop — Minecraft Java 1.21.4

El Shop general utiliza materiales vanilla. No crea bloques, ítems ni recetas nuevas.

## Categorías
1. **Maderas:** troncos, madera, tablones, brotes, hojas, bambú, escaleras, losas, vallas, puertas, trampillas, botones, placas, carteles, barcas y cofres-barca.
2. **Piedra y ladrillos:** piedra, roca, pizarra profunda, granito, diorita, andesita, toba, calcita, ladrillos, arenisca, prismarina, cuarzo, obsidiana y variantes.
3. **Tierra, arena y grava:** tierra, césped, podzol, micelio, barro, arcilla, arena, arena roja, grava, nieve y bloques de almas.
4. **Lanas y decoración:** lanas, alfombras, camas, estandartes, tintes, terracota, concreto, vidrio teñido, velas y flores.
5. **Cultivos y semillas:** semillas, trigo, zanahoria, patata, remolacha, calabaza, melón, caña de azúcar, cacao, verruga del Nether, bayas y algas.
6. **Comida:** carnes, pescado, pan, tartas, galletas, sopas, frutas y alimentos especiales.
7. **Minerales y gemas:** carbón, hierro, cobre, oro, diamante, esmeralda, lapislázuli, redstone, amatista, minerales en bruto, lingotes y pepitas.
8. **Nether.** 9. **El End.** 10. **Redstone y mecanismos.** 11. **Herramientas.** 12. **Armas y armaduras.** 13. **Materiales de criaturas.** 14. **Alquimia y pociones.** 15. **Transporte y utilidad.** 16. **Otros materiales.**

## Reglas económicas
- Precio inicial provisional: 3 AC por unidad para todos los materiales. El ajuste de precios por material/categoría queda para el siguiente balance.
- Primera etapa: stock infinito (representación de protocolo `Long.MAX_VALUE`, mostrado como ∞).
- Etapa futura: modo `PLAYER_SUPPLIED`, con existencias finitas alimentadas por ventas de jugadores.
- Shop y Casa de Subastas son sistemas separados. Un ítem puede estar en ambos; Shop conserva precio del sistema y la subasta permite precio elegido por el jugador.
- El cliente solo presenta datos. El servidor valida material, saldo, precio, stock y entrega.
- Excluir AIR, materiales legacy, bloques técnicos internos y objetos no obtenibles normalmente.
- La clasificación visual del cliente no sustituye la validación del servidor contra Material de Paper 1.21.4.


## Integración 0.10.0
- `/tienda` y `/tienda abrir` envían el catálogo al cliente AETHERIUM-VISUALS.
- El catálogo se transmite en lotes de hasta 54 artículos por paquete para cubrir el conjunto de materiales sin superar el límite del protocolo.
- `/tienda comprar` conserva el flujo de compra seguro y `/tienda reclamar` entrega el recibo pendiente.
- La tienda global usa el identificador `aetherium:vanilla` y una cuenta de tesorería interna. El stock infinito se inicializa sin registrar una oferta artificial en las métricas dinámicas de las tiendas NPC.

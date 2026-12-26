# Resource pack de monedas AETHERIUM (1.21.4, pack_format 46)

Texturas 32x32 transparentes para las 7 denominaciones (`coin_copper` … `coin_aetherium`), generadas por `generate_coins.py`
(inspiradas en la lámina de diseño: moneda redonda con corona, "A" y laureles; gemas/resplandor en platino, mithril y aetherium).

- El plugin asigna a cada moneda el componente `item_model` = `aetherium:coin_<denominación>`. Sin el pack los jugadores ven el
  ítem base de Minecraft (lingote, pepita, etc.) con el mismo nombre y lore, así que el sistema funciona igual.
- Instalación: `server.properties` → `resource-pack=<URL del zip>` y `resource-pack-sha1=<sha1>` (`sha1sum AETHERIUM-Monedas.zip`).
- Denominaciones personalizadas en `config.yml` sin textura propia usan el ítem base.
- Para cambiar colores/forma: editar `generate_coins.py` y ejecutarlo; o reemplazar los PNG por arte final (mismo nombre).

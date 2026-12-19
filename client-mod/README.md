# aetherium.visual2 v0.0.1 (Fabric 1.21.4)

Mod de cliente **separado** del mod visual principal, solo para lo visual de la economía (monedas hoy; paneles de saldo, etc. en el futuro).

- Aporta las texturas de monedas con los ids `aetherium:coin_<denominación>` que el plugin AETHERIUM Economy asigna a cada moneda (`item_model`).
  Con el mod instalado no hace falta resource pack del servidor; sin el mod, los jugadores pueden usar `resourcepack/AETHERIUM-Monedas.zip` o ven el ítem base.
- **Añadir una moneda:** agrega el id en `art/coins.json`, pon `art/coins/coin_<id>.png` (transparente, cuadrada) y ejecuta `python3 tools/sync_coin_assets.py`
  (actualiza mod, resource pack y zip). Si es una denominación nueva, agrégala también a `KNOWN_MODELS` en `CoinItems` del plugin.
- Compilar: `cd client-mod && gradle build` (JDK 21; descarga Fabric desde maven.fabricmc.net). El JAR queda en `build/libs/`.

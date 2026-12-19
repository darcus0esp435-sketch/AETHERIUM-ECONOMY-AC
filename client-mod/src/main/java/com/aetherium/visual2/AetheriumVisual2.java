package com.aetherium.visual2;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mod de cliente de la economía de AETHERIUM. Hoy solo aporta los recursos (texturas/modelos de monedas, en
 * {@code assets/aetherium}); Fabric los carga automáticamente como recursos del mod, sin resource pack del servidor.
 * Es independiente del mod visual principal: aquí van los elementos visuales de monedas y economía (p. ej. futuras
 * monedas, un panel de saldo). Para añadir monedas no se toca Java: ver tools/sync_coin_assets.py.
 */
public final class AetheriumVisual2 implements ClientModInitializer {
    public static final String MOD_ID = "aetherium_visual2";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        LOGGER.info("aetherium.visual2 cargado (recursos de monedas).");
    }
}

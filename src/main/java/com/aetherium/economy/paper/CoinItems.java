package com.aetherium.economy.paper;

import com.aetherium.economy.coins.CoinService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Convierte monedas firmadas a objetos de Minecraft y viceversa. El objeto solo es un "recibo" portátil: su
 * valor real vive en la base de datos (serial único) y la firma HMAC se comprueba al canjear, de modo que un
 * objeto creado por comandos de otros plugins, copiado o editado no puede convertirse en dinero.
 */
public final class CoinItems {
    private static final java.util.Set<String> KNOWN_MODELS =
            java.util.Set.of("copper", "iron", "silver", "gold", "platinum", "mithril", "aetherium");
    private final NamespacedKey serialKey, denominationKey, valueKey, signatureKey;

    public CoinItems(Plugin plugin) {
        serialKey = new NamespacedKey(plugin, "coin_serial");
        denominationKey = new NamespacedKey(plugin, "coin_denomination");
        valueKey = new NamespacedKey(plugin, "coin_value");
        signatureKey = new NamespacedKey(plugin, "coin_signature");
    }

    static Material materialFor(String denomination) {
        return switch (denomination.toLowerCase(Locale.ROOT)) {
            case "copper" -> Material.COPPER_INGOT;
            case "iron" -> Material.IRON_INGOT;
            case "silver" -> Material.IRON_NUGGET;
            case "gold" -> Material.GOLD_INGOT;
            case "platinum" -> Material.NETHERITE_SCRAP;
            case "mithril" -> Material.DIAMOND;
            case "aetherium" -> Material.NETHER_STAR;
            default -> Material.GOLD_NUGGET;
        };
    }

    public ItemStack create(CoinService.Token token) {
        ItemStack stack = new ItemStack(materialFor(token.denomination()), 1);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text("Moneda de " + token.denomination(), NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Valor: " + token.valueAc() + " AC", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("Serie: " + token.serial().substring(0, 8), NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Canjea con /depositar", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        meta.setMaxStackSize(1);
        if (KNOWN_MODELS.contains(token.denomination())) // textura del resource pack (opcional en el cliente)
            meta.setItemModel(new NamespacedKey("aetherium", "coin_" + token.denomination()));
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(serialKey, PersistentDataType.STRING, token.serial());
        pdc.set(denominationKey, PersistentDataType.STRING, token.denomination());
        pdc.set(valueKey, PersistentDataType.LONG, token.valueAc());
        pdc.set(signatureKey, PersistentDataType.STRING, token.signature());
        stack.setItemMeta(meta);
        return stack;
    }

    /** Lee los datos de moneda del objeto; la validez real la decide {@link CoinService#redeem}. */
    public Optional<CoinService.Token> read(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) return Optional.empty();
        PersistentDataContainer pdc = stack.getItemMeta().getPersistentDataContainer();
        String serial = pdc.get(serialKey, PersistentDataType.STRING);
        String denomination = pdc.get(denominationKey, PersistentDataType.STRING);
        Long value = pdc.get(valueKey, PersistentDataType.LONG);
        String signature = pdc.get(signatureKey, PersistentDataType.STRING);
        if (serial == null || denomination == null || value == null || signature == null) return Optional.empty();
        return Optional.of(new CoinService.Token(serial, denomination, value, signature));
    }

    public boolean isCoin(ItemStack stack) { return read(stack).isPresent(); }
}

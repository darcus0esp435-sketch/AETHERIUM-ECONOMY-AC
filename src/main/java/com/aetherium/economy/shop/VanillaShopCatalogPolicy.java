package com.aetherium.economy.shop;

import org.bukkit.Material;
import java.util.Map;

/**
 * Runtime coverage and deterministic fallback pricing for every survival-obtainable vanilla Material
 * exposed by the Paper API used to compile this plugin. Explicit approved SKU prices always win.
 */
public final class VanillaShopCatalogPolicy {
    private VanillaShopCatalogPolicy() {}

    public static long priceFor(Material material, Map<String, Long> approvedPrices) {
        if (material == null) throw new IllegalArgumentException("material");
        return priceForName(material.name(), approvedPrices);
    }

    /** Name-based variant is safe in unit tests and tooling without a running Bukkit server. */
    public static long priceForName(String materialName, Map<String, Long> approvedPrices) {
        Long approved = approvedPrices == null ? null : approvedPrices.get(materialName);
        return approved != null && approved > 0 ? approved : defaultPriceForName(materialName);
    }

    public static long defaultPriceForName(String name) {
        if (name == null || name.isBlank()) return 3L;
        String n = name.toUpperCase(java.util.Locale.ROOT);

        if (n.endsWith("_SPAWN_EGG") || n.startsWith("INFESTED_")) return 5000L;
        if (n.contains("NETHERITE")) return n.endsWith("_BLOCK") ? 15000L : 2000L;
        if (n.contains("DIAMOND")) return 45L;
        if (n.contains("EMERALD")) return 30L;
        if (n.contains("ANCIENT_DEBRIS") || n.contains("NETHERITE_SCRAP")) return 400L;
        if (n.contains("GOLD_INGOT") || n.equals("GOLD_INGOT")) return 15L;
        if (n.contains("IRON_INGOT") || n.equals("IRON_INGOT")) return 10L;
        if (n.contains("COPPER_INGOT") || n.equals("COPPER_INGOT")) return 6L;
        if (n.contains("RAW_GOLD")) return 10L;
        if (n.contains("RAW_IRON")) return 7L;
        if (n.contains("RAW_COPPER")) return 4L;
        if (n.endsWith("_ORE")) return 8L;
        if (n.endsWith("_INGOT")) return 10L;
        if (n.endsWith("_NUGGET")) return 2L;

        if (isFood(n)) {
            if (n.startsWith("COOKED_") || n.startsWith("BAKED_")) return 5L;
            if (n.contains("GOLDEN") || n.contains("ENCHANTED")) return 140L;
            if (n.contains("STEW") || n.contains("SOUP") || n.equals("CAKE") || n.contains("PIE")) return 10L;
            return 3L;
        }
        if (isArmor(n)) {
            if (n.contains("NETHERITE")) return 2200L;
            if (n.contains("DIAMOND")) return 200L;
            if (n.contains("IRON")) return 45L;
            if (n.contains("GOLDEN")) return 60L;
            return 20L;
        }
        if (isTool(n)) {
            if (n.contains("NETHERITE")) return 2200L;
            if (n.contains("DIAMOND")) return 150L;
            if (n.contains("IRON")) return 35L;
            if (n.contains("GOLDEN")) return 45L;
            return 12L;
        }
        if (n.contains("TOTEM") || n.contains("ELYTRA") || n.contains("NETHER_STAR")) return 1500L;
        if (n.contains("TRIDENT") || n.contains("HEAVY_CORE") || n.contains("MACE")) return 250L;
        if (n.contains("SHULKER")) return 260L;
        if (n.contains("SMITHING_TEMPLATE") || n.contains("ARMOR_TRIM")) return 90L;
        if (n.contains("POTTERY_SHERD") || n.contains("BANNER_PATTERN")) return 40L;
        if (n.contains("MUSIC_DISC")) return 120L;
        if (n.contains("HEAD") || n.contains("SKULL")) return 120L;
        if (n.contains("COPPER") && (n.contains("BULB") || n.contains("DOOR") || n.contains("TRAPDOOR"))) return 40L;
        if (n.contains("REDSTONE") || n.contains("PISTON") || n.contains("HOPPER")
                || n.contains("OBSERVER") || n.contains("COMPARATOR") || n.contains("REPEATER")
                || n.contains("CRAFTER") || n.contains("SCULK_SENSOR")) return 15L;
        if (n.contains("CHEST") || n.contains("BARREL") || n.contains("FURNACE")
                || n.contains("ANVIL") || n.contains("TABLE") || n.contains("STAND")) return 12L;
        if (n.contains("POTION") || n.contains("BLAZE") || n.contains("GHAST_TEAR")
                || n.contains("DRAGON_BREATH")) return 15L;
        if (n.contains("NETHER") || n.contains("END_") || n.contains("PURPUR")
                || n.contains("CHORUS") || n.contains("CRIMSON") || n.contains("WARPED")) return 6L;
        if (n.contains("CORAL") || n.contains("PRISMARINE") || n.contains("SPONGE")
                || n.contains("TURTLE") || n.contains("NAUTILUS")) return 8L;
        if (n.contains("BANNER") || n.contains("CANDLE") || n.contains("PAINTING")
                || n.contains("POTTERY") || n.contains("DECORATED_POT") || n.contains("CARPET")
                || n.contains("GLAZED_TERRACOTTA") || n.contains("GLASS")) return 4L;
        if (n.contains("PLANKS") || n.contains("LOG") || n.contains("WOOD")
                || n.contains("STAIRS") || n.contains("SLAB") || n.contains("WALL")
                || n.contains("FENCE") || n.contains("BRICK") || n.contains("STONE")
                || n.contains("DIRT") || n.contains("SAND") || n.contains("GRAVEL")
                || n.contains("CONCRETE") || n.contains("TERRACOTTA") || n.contains("WOOL")) return 3L;
        if (n.contains("FLOWER") || n.contains("SAPLING") || n.contains("LEAVES")
                || n.contains("MUSHROOM") || n.contains("FERN") || n.contains("MOSS")) return 2L;
        return defaultCategoryPrice(categoryForName(n));
    }

    public static long defaultCategoryPrice(String category) {
        return switch (category) {
            case "building", "nature", "farming" -> 2L;
            case "food", "decoration", "aquatic" -> 4L;
            case "nether", "end", "misc" -> 6L;
            case "brewing", "redstone", "utility", "transport" -> 10L;
            case "tools", "combat", "minerals" -> 15L;
            default -> 6L;
        };
    }

    public static String categoryForName(String name) {
        String n = name == null ? "" : name.toUpperCase(java.util.Locale.ROOT);
        if (contains(n, "SWORD", "BOW", "CROSSBOW", "TRIDENT", "SHIELD", "HELMET", "CHESTPLATE",
                "LEGGINGS", "BOOTS", "ARROW", "MACE", "HORSE_ARMOR", "WOLF_ARMOR")) return "combat";
        if (contains(n, "PICKAXE", "SHOVEL", "_HOE", "SHEARS", "FLINT_AND_STEEL", "FISHING_ROD",
                "BRUSH", "COMPASS", "CLOCK", "SPYGLASS")) return "tools";
        if (isFood(n)) return "food";
        if (contains(n, "POTION", "BREWING_STAND", "BLAZE_POWDER", "GHAST_TEAR", "NETHER_WART",
                "DRAGON_BREATH", "CAULDRON")) return "brewing";
        if (contains(n, "REDSTONE", "REPEATER", "COMPARATOR", "PISTON", "OBSERVER", "HOPPER",
                "DISPENSER", "DROPPER", "LEVER", "DAYLIGHT", "NOTE_BLOCK", "TARGET", "TRIPWIRE",
                "SCULK", "CRAFTER", "COPPER_BULB", "TNT", "RAIL")) return "redstone";
        if (contains(n, "MINECART", "BOAT", "RAFT", "SADDLE", "ELYTRA", "LEAD")) return "transport";
        if (contains(n, "INGOT", "NUGGET", "DIAMOND", "EMERALD", "LAPIS", "QUARTZ", "RAW_",
                "_ORE", "ANCIENT_DEBRIS", "AMETHYST", "NETHERITE", "COPPER", "COAL")) return "minerals";
        if (contains(n, "NETHER", "BLAZE", "GHAST", "MAGMA", "PIGLIN", "WITHER", "SOUL_",
                "CRIMSON", "WARPED", "BLACKSTONE", "BASALT", "SHROOMLIGHT", "GLOWSTONE")) return "nether";
        if (contains(n, "END_", "CHORUS", "PURPUR", "SHULKER", "DRAGON")) return "end";
        if (contains(n, "FISH", "KELP", "SEAGRASS", "CORAL", "PRISMARINE", "NAUTILUS",
                "HEART_OF_THE_SEA", "CONDUIT", "SPONGE", "SEA_", "TURTLE", "SCUTE")) return "aquatic";
        if (contains(n, "SEEDS", "WHEAT", "FARMLAND", "COMPOSTER", "BONE_MEAL", "SUGAR_CANE",
                "PUMPKIN", "MELON", "HAY_BLOCK", "EGG", "COCOA", "POD")) return "farming";
        if (contains(n, "SAPLING", "LEAVES", "TULIP", "DAISY", "ORCHID", "FERN", "GRASS", "VINE",
                "MOSS", "MUSHROOM", "ROOTS", "LILY_PAD", "AZALEA", "CACTUS", "FLOWER",
                "PETALS", "DRIPLEAF", "DRIPSTONE", "LICHEN", "BAMBOO", "SPORE")) return "nature";
        if (contains(n, "BANNER", "CANDLE", "PAINTING", "ITEM_FRAME", "FLOWER_POT", "HEAD",
                "SKULL", "CARPET", "ARMOR_STAND", "POTTERY", "SHERD", "DISC", "TRIM",
                "TEMPLATE", "BELL", "LANTERN", "TORCH", "CHAIN", "WOOL", "BED", "TERRACOTTA",
                "GLASS", "CONCRETE", "DYE", "DECORATED_POT")) return "decoration";
        if (contains(n, "CHEST", "BARREL", "BOOK", "MAP", "PAPER", "NAME_TAG", "BUNDLE",
                "ENDER_PEARL", "ENDER_EYE", "ANVIL", "GRINDSTONE", "SMITHING_TABLE",
                "ENCHANTING_TABLE", "CRAFTING_TABLE", "FURNACE", "SMOKER", "LOOM", "STONECUTTER",
                "LECTERN", "CARTOGRAPHY", "FLETCHING", "JUKEBOX", "BEACON", "TOTEM",
                "EXPERIENCE_BOTTLE", "FIREWORK", "LADDER", "SCAFFOLDING", "SIGN", "DOOR",
                "TRAPDOOR", "BEEHIVE", "BEE_NEST", "LODESTONE", "RECOVERY", "GOAT_HORN",
                "FIRE_CHARGE", "STRING", "STICK", "BOWL", "BUCKET")) return "utility";
        if (contains(n, "PLANKS", "_LOG", "_WOOD", "_STAIRS", "_SLAB", "_WALL", "_FENCE",
                "_BRICKS", "_BRICK", "STONE", "SANDSTONE", "DEEPSLATE", "TUFF", "GRANITE",
                "DIORITE", "ANDESITE", "COBBLE", "DIRT", "SAND", "GRAVEL", "CLAY", "MUD",
                "SNOW", "ICE", "OBSIDIAN", "QUARTZ", "BRICKS", "CONCRETE", "TERRACOTTA")) return "building";
        return "misc";
    }

    private static boolean isFood(String n) {
        return contains(n, "APPLE", "BREAD", "BEEF", "PORKCHOP", "CHICKEN", "MUTTON", "RABBIT",
                "COD", "SALMON", "CARROT", "POTATO", "BEETROOT", "COOKIE", "CAKE", "PIE",
                "STEW", "SOUP", "MELON_SLICE", "BERRIES", "HONEY_BOTTLE", "DRIED_KELP",
                "MILK", "ROTTEN_FLESH", "SPIDER_EYE", "PUFFERFISH", "TROPICAL_FISH");
    }

    private static boolean isArmor(String n) {
        return contains(n, "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS", "HORSE_ARMOR", "WOLF_ARMOR");
    }

    private static boolean isTool(String n) {
        return contains(n, "PICKAXE", "SHOVEL", "_HOE", "AXE", "SHEARS", "FISHING_ROD", "BRUSH");
    }

    private static boolean contains(String value, String... tokens) {
        for (String token : tokens) if (value.contains(token)) return true;
        return false;
    }
}

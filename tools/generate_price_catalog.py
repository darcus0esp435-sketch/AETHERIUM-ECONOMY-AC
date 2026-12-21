#!/usr/bin/env python3
"""Genera el catálogo de precios BORRADOR de la tienda vanilla (todos los ítems de MC 1.21.4).
Entrada: items.json de minecraft-data (ids de ítems de 1.21.4). Salida: YAML con proposed_unit_price_ac por SKU.
Reglas: anclas del catálogo maestro actual + precios derivados de recetas (+10 % de artesanía) + reglas genéricas por familia.
Cada fila indica 'basis': anchor (explícito), derived (receta/familia) o generic (regla por defecto: revisar primero)."""
import json, math, re, sys

items = [i["name"].upper() for i in json.load(open(sys.argv[1]))]
ADMIN = {"AIR","BARRIER","COMMAND_BLOCK","CHAIN_COMMAND_BLOCK","REPEATING_COMMAND_BLOCK","STRUCTURE_BLOCK","JIGSAW","STRUCTURE_VOID",
         "LIGHT","DEBUG_STICK","SPAWNER","END_PORTAL_FRAME","BEDROCK","REINFORCED_DEEPSLATE","KNOWLEDGE_BOOK","COMMAND_BLOCK_MINECART"}
items = [n for n in items if n not in ADMIN]

COLORS = ["WHITE","ORANGE","MAGENTA","LIGHT_BLUE","YELLOW","LIME","PINK","GRAY","LIGHT_GRAY","CYAN","PURPLE","BLUE","BROWN","GREEN","RED","BLACK"]
WOODS = ["OAK","SPRUCE","BIRCH","JUNGLE","ACACIA","DARK_OAK","MANGROVE","CHERRY","PALE_OAK","BAMBOO","CRIMSON","WARPED"]
P = {}      # precio explícito (ancla)
BASIS = {}
def a(price, *names):
    for n in names: P[n] = price; BASIS[n] = "anchor"

# ---- anclas del catálogo maestro (existentes) ----
a(1,"DIRT","SAND","GRAVEL","WHEAT_SEEDS"); a(2,"STONE","COBBLESTONE","STONE_BRICKS","WHEAT","CARROT","POTATO","SUGAR_CANE")
a(3,"OAK_LOG","OAK_WOOD","GLASS","APPLE"); a(6,"BRICKS","QUARTZ_BLOCK"); a(8,"LANTERN","CHEST"); a(4,"BREAD","COAL","RAW_COPPER","RAIL")
a(5,"COOKED_BEEF"); a(2,"WATER_BOTTLE"); a(12,"BLAZE_POWDER","POWERED_RAIL"); a(7,"RAW_IRON"); a(10,"RAW_GOLD"); a(45,"DIAMOND","ANVIL")
# ---- materias primas y minerales ----
a(1,"COARSE_DIRT","ROOTED_DIRT","GRASS_BLOCK","PODZOL","MYCELIUM","DIRT_PATH","FARMLAND","MUD","CLAY_BALL","SNOWBALL","SNOW","STICK","NETHERRACK","COBBLED_DEEPSLATE","DEAD_BUSH","SHORT_GRASS","TALL_GRASS","FERN","LARGE_FERN","VINE","SEAGRASS","KELP","LILY_PAD","BAMBOO","SCAFFOLDING","SOUL_SAND","SOUL_SOIL","RED_SAND","BONE_MEAL","FLINT")
a(2,"GRANITE","DIORITE","ANDESITE","DEEPSLATE","TUFF","CALCITE","DRIPSTONE_BLOCK","POINTED_DRIPSTONE","SANDSTONE","RED_SANDSTONE","CLAY","MOSS_BLOCK","MOSS_CARPET","MUD_BRICKS","PACKED_MUD","BLACKSTONE","BASALT","SMOOTH_BASALT","MAGMA_BLOCK","ICE","PACKED_ICE","SNOW_BLOCK","PAPER","TORCH","SUGAR","STRING","FEATHER","BONE","EGG","BRICK","NETHER_BRICK","DRIED_KELP","GLOW_LICHEN","HANGING_ROOTS","COBWEB","BIG_DRIPLEAF","SMALL_DRIPLEAF","SEA_PICKLE","MELON_SLICE","SWEET_BERRIES","GLOW_BERRIES","BEETROOT_SEEDS","PUMPKIN_SEEDS","MELON_SEEDS","TORCHFLOWER_SEEDS","PITCHER_POD","BEETROOT","BROWN_MUSHROOM","RED_MUSHROOM")
a(3,"CHARCOAL","LEATHER","RABBIT_HIDE","INK_SAC","GUNPOWDER","SPIDER_EYE","ROTTEN_FLESH","ARROW","PUMPKIN","MELON","HAY_BLOCK","COCOA_BEANS","NETHER_WART","GLOWSTONE_DUST","REDSTONE","SLIME_BALL","CACTUS","WARPED_FUNGUS","CRIMSON_FUNGUS","NETHER_SPROUTS","WEEPING_VINES","TWISTING_VINES","WARPED_ROOTS","CRIMSON_ROOTS")
a(4)
a(5,"LAPIS_LAZULI","GLOW_INK_SAC","PRISMARINE_SHARD","PRISMARINE_CRYSTALS","SCUTE","TURTLE_SCUTE")
a(6,"COPPER_INGOT","AMETHYST_SHARD","QUARTZ","HONEYCOMB","HONEY_BOTTLE")
a(10,"IRON_INGOT","BOOK","ENDER_PEARL","BLAZE_ROD","OBSIDIAN","BREEZE_ROD","MAGMA_CREAM")
a(2,"IRON_NUGGET","GOLD_NUGGET"); a(15,"GOLD_INGOT"); a(30,"EMERALD"); a(45)
a(25,"GHAST_TEAR","NAUTILUS_SHELL","PHANTOM_MEMBRANE","RABBIT_FOOT")
a(12,"CHORUS_FRUIT","SHROOMLIGHT","GLOWSTONE","SEA_LANTERN","SPONGE","TURTLE_EGG","SNIFFER_EGG","ARMADILLO_SCUTE")
a(250,"SHULKER_SHELL","ECHO_SHARD","DISC_FRAGMENT_5","HEAVY_CORE"); a(400,"NETHERITE_SCRAP","ANCIENT_DEBRIS"); a(900)
a(150,"HEART_OF_THE_SEA","TOTEM_OF_UNDYING","TRIDENT","WITHER_SKELETON_SKULL"); a(1500,"NETHER_STAR","ELYTRA","BEACON","ENCHANTED_GOLDEN_APPLE","DRAGON_HEAD","CONDUIT","NETHERITE_INGOT")
a(25); a(2500,"MACE"); a(60); a(8,"WIND_CHARGE"); a(20)
a(9); P["GOLD_INGOT"]=15
# ---- bloques de mineral (9x lingote para bloques; menas con coste de fundición) ----
for blk,unit in {"IRON_BLOCK":10,"GOLD_BLOCK":15,"DIAMOND_BLOCK":45,"EMERALD_BLOCK":30,"COPPER_BLOCK":6,"COAL_BLOCK":4,"REDSTONE_BLOCK":3,"LAPIS_BLOCK":5,"NETHERITE_BLOCK":900*0+1500,"RAW_IRON_BLOCK":7,"RAW_GOLD_BLOCK":10,"RAW_COPPER_BLOCK":4,"AMETHYST_BLOCK":6,"SLIME_BLOCK":3,"HONEY_BLOCK":6,"HONEYCOMB_BLOCK":6,"BONE_BLOCK":2,"DRIED_KELP_BLOCK":2,"PRISMARINE":5}.items():
    P[blk] = unit*9 if blk not in ("PRISMARINE","SLIME_BLOCK","HONEY_BLOCK","HONEYCOMB_BLOCK","BONE_BLOCK","DRIED_KELP_BLOCK","AMETHYST_BLOCK") else unit*(4 if blk in("PRISMARINE","AMETHYST_BLOCK","HONEYCOMB_BLOCK") else 9)
    BASIS[blk] = "derived"
P["NETHERITE_BLOCK"] = 15000; P["NETHERITE_INGOT"] = 2000
for ore,unit in {"COAL":4,"IRON":8,"COPPER":5,"GOLD":12,"LAPIS":6,"REDSTONE":4,"DIAMOND":50,"EMERALD":35}.items():
    P[f"{ore}_ORE"] = unit; P[f"DEEPSLATE_{ore}_ORE"] = unit+1; BASIS[f"{ore}_ORE"] = BASIS[f"DEEPSLATE_{ore}_ORE"] = "derived"
for n,v in {"NETHER_GOLD_ORE":10,"NETHER_QUARTZ_ORE":6,"ANCIENT_DEBRIS":450,"NETHERITE_SCRAP":400,"GILDED_BLACKSTONE":14,"SUSPICIOUS_SAND":0}.items():
    if v: P[n]=v; BASIS[n]="derived"
P["QUARTZ"]=6; P["REDSTONE"]=3; P["GLOWSTONE_DUST"]=3; P["GLOWSTONE"]=12

# ---- comida ----
food = {"COOKED_PORKCHOP":6,"COOKED_MUTTON":5,"COOKED_CHICKEN":4,"COOKED_RABBIT":5,"COOKED_COD":4,"COOKED_SALMON":5,"BEEF":3,"PORKCHOP":3,"MUTTON":3,"CHICKEN":2,"RABBIT":3,"COD":2,"SALMON":3,"TROPICAL_FISH":4,"PUFFERFISH":6,
        "BAKED_POTATO":3,"POISONOUS_POTATO":1,"COOKIE":2,"PUMPKIN_PIE":6,"CAKE":18,"MUSHROOM_STEW":5,"RABBIT_STEW":12,"BEETROOT_SOUP":6,"SUSPICIOUS_STEW":10,"GOLDEN_CARROT":18,"GOLDEN_APPLE":140,
        "MILK_BUCKET":8,"HONEY_BOTTLE":6,"DRIED_KELP":2,"MELON_SLICE":1,"GLISTERING_MELON_SLICE":20,"SPIDER_EYE":3,"ROTTEN_FLESH":1,"ENCHANTED_GOLDEN_APPLE":1500,"CARROT_ON_A_STICK":8,"WARPED_FUNGUS_ON_A_STICK":10}
for k,v in food.items(): P[k]=v; BASIS[k]="derived"
for k in ["BREAD","APPLE","COOKED_BEEF","CARROT","POTATO","WHEAT"]: BASIS[k]="anchor"

# ---- materiales de herramientas/armadura ----
UNIT = {"WOODEN":1,"STONE":2,"LEATHER":3,"CHAINMAIL":8,"IRON":10,"GOLDEN":15,"DIAMOND":45,"NETHERITE":2000,"TURTLE":5}
TOOLS = {"PICKAXE":3,"AXE":3,"SHOVEL":1,"HOE":2,"SWORD":2}
ARMOR = {"HELMET":5,"CHESTPLATE":8,"LEGGINGS":7,"BOOTS":4}
def craft(total): return max(1, math.ceil(total*1.1))
for mat,u in UNIT.items():
    for t,n in TOOLS.items():
        if mat!="NETHERITE": P[f"{mat}_{t}"] = craft(n*u+2*1)
    for t,n in ARMOR.items():
        P[f"{mat}_{t}"] = craft(n*u)
for t,n in TOOLS.items():
    P[f"NETHERITE_{t}"] = craft(n*45+2)+2000+90      # herramienta de diamante + lingote + plantilla
for t,n in ARMOR.items():
    P[f"NETHERITE_{t}"] = craft(n*45)+2000+90
for k in list(P):
    if any(k.endswith("_"+s) for s in list(TOOLS)+list(ARMOR)) and k.split("_")[0] in UNIT: BASIS[k]="derived"
P["TURTLE_HELMET"]=craft(5*5)
for h in ["IRON","GOLDEN","DIAMOND"]: P[f"{h}_HORSE_ARMOR"] = craft(6*UNIT[h]*1.0); BASIS[f"{h}_HORSE_ARMOR"]="derived"
P["LEATHER_HORSE_ARMOR"]=craft(7*3)
P["WOLF_ARMOR"]=craft(6*3*3); BASIS["WOLF_ARMOR"]="derived"
for k,v in {"BOW":8,"CROSSBOW":20,"SHIELD":18,"FISHING_ROD":8,"SHEARS":22,"FLINT_AND_STEEL":14,"BRUSH":10,"SPYGLASS":28,"COMPASS":45,"CLOCK":60,"LEAD":12,"SADDLE":90,"NAME_TAG":40,"BUCKET":32,"WATER_BUCKET":34,"LAVA_BUCKET":40,"POWDER_SNOW_BUCKET":34,"MILK_BUCKET":34,
            "COD_BUCKET":36,"SALMON_BUCKET":37,"PUFFERFISH_BUCKET":40,"TROPICAL_FISH_BUCKET":38,"AXOLOTL_BUCKET":60,"TADPOLE_BUCKET":50,"MAP":28,"FILLED_MAP":30,"ENDER_EYE":28,"EXPERIENCE_BOTTLE":60,"FIREWORK_ROCKET":6,"FIRE_CHARGE":7,"SPECTRAL_ARROW":6,"TIPPED_ARROW":12,"GOAT_HORN":120,"BUNDLE":14,"ELYTRA":1500,"CARROT_ON_A_STICK":8}.items():
    if v: P[k]=v; BASIS[k]="derived"
P["SHIELD"]=craft(6*1+10)

# ---- redstone y utilidades ----
for k,v in {"REPEATER":16,"COMPARATOR":40,"PISTON":18,"STICKY_PISTON":26,"OBSERVER":26,"HOPPER":48,"DISPENSER":26,"DROPPER":22,"LEVER":3,"STONE_BUTTON":2,"POLISHED_BLACKSTONE_BUTTON":2,"DAYLIGHT_DETECTOR":48,"NOTE_BLOCK":14,"TARGET":18,"TRIPWIRE_HOOK":14,"SCULK_SENSOR":60,"CALIBRATED_SCULK_SENSOR":110,"SCULK_SHRIEKER":120,"SCULK_CATALYST":110,"SCULK":8,"SCULK_VEIN":4,"LIGHTNING_ROD":38,"REDSTONE_TORCH":6,"REDSTONE_LAMP":22,"TNT":24,"TNT_MINECART":40,"JUKEBOX":60,"BELL":40,"CRAFTER":55,"COPPER_BULB":28,"OXIDIZED_COPPER_BULB":28,"TRAPPED_CHEST":16,"MINECART":32,"CHEST_MINECART":38,"FURNACE_MINECART":38,"HOPPER_MINECART":80,"DETECTOR_RAIL":18,"ACTIVATOR_RAIL":14,"STONE_PRESSURE_PLATE":4,"HEAVY_WEIGHTED_PRESSURE_PLATE":22,"LIGHT_WEIGHTED_PRESSURE_PLATE":33,"SLIME_BLOCK":27,"HONEY_BLOCK":24,"BARREL":6,"FURNACE":6,"BLAST_FURNACE":65,"SMOKER":14,"CRAFTING_TABLE":6,"STONECUTTER":24,"LOOM":8,"CARTOGRAPHY_TABLE":8,"FLETCHING_TABLE":8,"SMITHING_TABLE":14,"GRINDSTONE":12,"LECTERN":14,"COMPOSTER":6,"BREWING_STAND":24,"CAULDRON":44,"ENCHANTING_TABLE":520,"ENDER_CHEST":260,"BEACON":1500,"RESPAWN_ANCHOR":300,"LODESTONE":120,"END_CRYSTAL":220,"CAMPFIRE":8,"SOUL_CAMPFIRE":10,"SOUL_TORCH":3,"SOUL_LANTERN":9,"CHAIN":14,"LADDER":2,"IRON_BARS":3,"IRON_DOOR":22,"IRON_TRAPDOOR":42,"BEE_NEST":40,"BEEHIVE":24,"ITEM_FRAME":6,"GLOW_ITEM_FRAME":10,"PAINTING":8,"ARMOR_STAND":14,"FLOWER_POT":4,"DECORATED_POT":12,"END_ROD":12,"CANDLE":3,"GLASS_BOTTLE":4,"BOWL":1,"SHULKER_BOX":260,"WRITABLE_BOOK":14,"WRITTEN_BOOK":14,"ENCHANTED_BOOK":120,"BONE_MEAL":1,"CAKE":18}.items():
    if v: P.setdefault(k,v); BASIS.setdefault(k,"derived")
for c in COLORS: P[f"{c}_SHULKER_BOX"]=280; BASIS[f"{c}_SHULKER_BOX"]="derived"


# ---- ajustes tras revisar los precios genéricos ----
for k,v in {"GLASS_PANE":1,"TERRACOTTA":3,"BLUE_ICE":12,"TINTED_GLASS":9,"JACK_O_LANTERN":5,"END_STONE":4,"CHORUS_FLOWER":10,"CHORUS_PLANT":10,"POPPED_CHORUS_FRUIT":14,
            "CARVED_PUMPKIN":3,"FERMENTED_SPIDER_EYE":6,"WET_SPONGE":14,"NETHER_WART_BLOCK":9,"WARPED_WART_BLOCK":9,"CRIMSON_NYLIUM":3,"WARPED_NYLIUM":3,"CRYING_OBSIDIAN":24,"NETHER_BRICK_FENCE":5,
            "POLISHED_BASALT":3,"CHISELED_NETHER_BRICKS":5,"CRACKED_NETHER_BRICKS":4,"BROWN_MUSHROOM_BLOCK":3,"RED_MUSHROOM_BLOCK":3,"MUSHROOM_STEM":3,"PALE_MOSS_BLOCK":2,"PALE_MOSS_CARPET":2,"PALE_HANGING_MOSS":2,
            "AMETHYST_CLUSTER":25,"LARGE_AMETHYST_BUD":16,"MEDIUM_AMETHYST_BUD":11,"SMALL_AMETHYST_BUD":8,"OCHRE_FROGLIGHT":20,"PEARLESCENT_FROGLIGHT":20,"VERDANT_FROGLIGHT":20,"RESIN_CLUMP":2,"RESIN_BLOCK":18,
            "CREAKING_HEART":120,"OMINOUS_BOTTLE":40,"RECOVERY_COMPASS":150,"BOOKSHELF":14,"CHISELED_BOOKSHELF":10,"CHIPPED_ANVIL":35,"DAMAGED_ANVIL":25,"FIREWORK_STAR":8,"DRAGON_BREATH":40,"SUSPICIOUS_STEW":10,
            "CHISELED_RESIN_BRICKS":8,"STRIPPED_BAMBOO_BLOCK":2,"CHAIN":14}.items():
    P[k]=v; BASIS[k]="derived"
CREATIVE_ONLY = {"DRAGON_EGG","BUDDING_AMETHYST","TRIAL_SPAWNER","VAULT","TRIAL_KEY","OMINOUS_TRIAL_KEY","FROGSPAWN","PETRIFIED_OAK_SLAB","SUSPICIOUS_SAND","SUSPICIOUS_GRAVEL"}

# ---- familias por nombre ----
STONE_BASE = {"STONE":2,"COBBLESTONE":2,"MOSSY_COBBLESTONE":3,"SMOOTH_STONE":3,"STONE_BRICK":2,"STONE_BRICKS":2,"MOSSY_STONE_BRICKS":3,"CRACKED_STONE_BRICKS":2,"CHISELED_STONE_BRICKS":3,"GRANITE":2,"POLISHED_GRANITE":3,"DIORITE":2,"POLISHED_DIORITE":3,"ANDESITE":2,"POLISHED_ANDESITE":3,"DEEPSLATE":2,"COBBLED_DEEPSLATE":2,"POLISHED_DEEPSLATE":3,"DEEPSLATE_BRICKS":3,"DEEPSLATE_TILES":3,"CRACKED_DEEPSLATE_BRICKS":3,"CRACKED_DEEPSLATE_TILES":3,"CHISELED_DEEPSLATE":4,"TUFF":2,"POLISHED_TUFF":3,"TUFF_BRICKS":3,"CHISELED_TUFF":3,"CHISELED_TUFF_BRICKS":4,"BRICK":6,"BRICKS":6,"MUD_BRICK":3,"MUD_BRICKS":3,"SANDSTONE":2,"SMOOTH_SANDSTONE":3,"CUT_SANDSTONE":3,"CHISELED_SANDSTONE":4,"RED_SANDSTONE":2,"SMOOTH_RED_SANDSTONE":3,"CUT_RED_SANDSTONE":3,"CHISELED_RED_SANDSTONE":4,"PRISMARINE":20,"PRISMARINE_BRICK":30,"PRISMARINE_BRICKS":30,"DARK_PRISMARINE":36,"NETHER_BRICK":3,"NETHER_BRICKS":4,"RED_NETHER_BRICK":5,"RED_NETHER_BRICKS":6,"BLACKSTONE":2,"POLISHED_BLACKSTONE":3,"POLISHED_BLACKSTONE_BRICK":4,"POLISHED_BLACKSTONE_BRICKS":4,"CRACKED_POLISHED_BLACKSTONE_BRICKS":4,"CHISELED_POLISHED_BLACKSTONE":4,"END_STONE_BRICK":6,"END_STONE_BRICKS":6,"PURPUR_BLOCK":14,"PURPUR_PILLAR":14,"QUARTZ":6,"QUARTZ_BLOCK":6,"SMOOTH_QUARTZ":7,"QUARTZ_BRICKS":7,"CHISELED_QUARTZ_BLOCK":8,"QUARTZ_PILLAR":7,"OXIDIZED_COPPER":54,"COPPER_BLOCK":54,"EXPOSED_COPPER":54,"WEATHERED_COPPER":54,"CUT_COPPER":54,"RESIN_BRICK":6,"RESIN_BRICKS":6,}
def lookup(name):
    return P.get(name)
def derived_price(n):
    # variantes de bloque: losa, escalera, muro, valla...
    for suf,mult in (("_SLAB",0.5),("_STAIRS",1.0),("_WALL",1.0)):
        if n.endswith(suf):
            base = n[:-len(suf)]
            for cand in (base, base+"S", base+"_BLOCK", base.rstrip("S"), base+"_BRICKS", base+"_BRICK", base.replace("_BRICK","_BRICKS")):
                if cand in STONE_BASE: return max(1, math.ceil(STONE_BASE[cand]*mult)), "derived"
                if cand in P: return max(1, math.ceil(P[cand]*mult)), "derived"
    # cobre y variantes
    if "COPPER" in n and not n.endswith("INGOT") and "ORE" not in n and "RAW" not in n:
        base = 54
        if n.startswith("WAXED_"): base += 2
        if any(x in n for x in ("DOOR","TRAPDOOR","GRATE","BULB")): base = {"DOOR":60,"TRAPDOOR":56,"GRATE":54,"BULB":28}.get(next(k for k in ("DOOR","TRAPDOOR","GRATE","BULB") if k in n),54)
        if "SLAB" in n: base = 27
        if "GOLEM_STATUE" in n: base = 100
        if "CHEST" in n: base = 80
        if "LIGHTNING_ROD" in n: base = 38
        if "TRAPDOOR" in n: base = 56
        return base, "derived"
    if n in STONE_BASE: return STONE_BASE[n], "derived"
    return None

def family(n):
    if n.startswith("STRIPPED_"):
        inner = family(n[len("STRIPPED_"):]) or family(n[len("STRIPPED_"):].replace("_BLOCK","")) 
        if inner: return inner
    # madera
    for w in WOODS:
        if n.startswith(w+"_") or n == w:
            rest = n[len(w):].lstrip("_")
            nether = w in ("CRIMSON","WARPED")
            stem = "STEM" if nether else "LOG"
            if w=="BAMBOO":
                t = {"BLOCK":2,"PLANKS":1,"MOSAIC":2,"BUTTON":1,"PRESSURE_PLATE":2,"STAIRS":2,"SLAB":1,"FENCE":2,"FENCE_GATE":3,"DOOR":3,"TRAPDOOR":3,"SIGN":3,"HANGING_SIGN":6,"RAFT":4,"CHEST_RAFT":12,"STRIPPED_BLOCK":2,"MOSAIC_STAIRS":2,"MOSAIC_SLAB":1}
                key = rest.replace("STRIPPED_BAMBOO_BLOCK","STRIPPED_BLOCK")
                if key in t: return t[key], "derived"
            t = {"LOG":3,"WOOD":3,"STRIPPED_LOG":3,"STRIPPED_WOOD":3,"STEM":4,"HYPHAE":4,"STRIPPED_STEM":4,"STRIPPED_HYPHAE":4,"PLANKS":1,"STAIRS":2,"SLAB":1,"FENCE":2,"FENCE_GATE":3,"DOOR":3,"TRAPDOOR":3,"BUTTON":1,"PRESSURE_PLATE":2,"SIGN":3,"HANGING_SIGN":7,"BOAT":4,"CHEST_BOAT":12,"SAPLING":2,"LEAVES":1,"PROPAGULE":3,}
            if rest in t: return t[rest], "derived"
    if n in ("MANGROVE_ROOTS","MUDDY_MANGROVE_ROOTS"): return 2, "derived"
    if n.endswith("_SAPLING") or n=="AZALEA" or n=="FLOWERING_AZALEA": return 3, "derived"
    if n.endswith("_LEAVES"): return 1, "derived"
    if n in ("AZALEA_LEAVES","FLOWERING_AZALEA_LEAVES"): return 2, "derived"
    for c in COLORS:
        if n.startswith(c+"_"):
            rest = n[len(c)+1:]
            t = {"WOOL":3,"CARPET":2,"BED":14,"BANNER":9,"CONCRETE":3,"CONCRETE_POWDER":3,"TERRACOTTA":3,"GLAZED_TERRACOTTA":6,"STAINED_GLASS":4,"STAINED_GLASS_PANE":1,"CANDLE":3,"DYE":2,"SHULKER_BOX":280,"BUNDLE":16,"HARNESS":40}
            if rest in t: return t[rest], "derived"
    if n.endswith("_BANNER_PATTERN"): return 60, "derived"
    if n.endswith("_SMITHING_TEMPLATE"): return 90 if "NETHERITE" not in n else 480, "derived"
    if n.endswith("_POTTERY_SHERD"): return 40, "derived"
    if n.startswith("MUSIC_DISC_"): return 120 if n not in ("MUSIC_DISC_PIGSTEP","MUSIC_DISC_OTHERSIDE","MUSIC_DISC_5","MUSIC_DISC_RELIC","MUSIC_DISC_CREATOR","MUSIC_DISC_CREATOR_MUSIC_BOX","MUSIC_DISC_PRECIPICE") else 300, "derived"
    if n.endswith("_HEAD") or n.endswith("_SKULL"): return 120, "derived"
    if n.endswith("_SPAWN_EGG"): return 5000, "generic"
    if n.endswith("_ARMOR_TRIM_SMITHING_TEMPLATE"): return 90, "derived"
    if n.endswith("_CORAL") or n.endswith("_CORAL_FAN") or n.endswith("_CORAL_BLOCK"): return 4 if n.endswith("_BLOCK") else 3, "derived"
    if n.startswith("DEAD_") and "CORAL" in n: return 2, "derived"
    if n in ("TUBE_CORAL_BLOCK","BRAIN_CORAL_BLOCK","BUBBLE_CORAL_BLOCK","FIRE_CORAL_BLOCK","HORN_CORAL_BLOCK"): return 4, "derived"
    if n.endswith("_DYE"): return 2, "derived"
    if n in ("DANDELION","POPPY","BLUE_ORCHID","ALLIUM","AZURE_BLUET","RED_TULIP","ORANGE_TULIP","WHITE_TULIP","PINK_TULIP","OXEYE_DAISY","CORNFLOWER","LILY_OF_THE_VALLEY","WITHER_ROSE","TORCHFLOWER","SUNFLOWER","LILAC","ROSE_BUSH","PEONY","PINK_PETALS","CLOSED_EYEBLOSSOM","OPEN_EYEBLOSSOM","PITCHER_PLANT","SPORE_BLOSSOM"): return (60 if n=="WITHER_ROSE" else 3), "derived"
    if n.endswith("_POTION") or n in ("POTION","SPLASH_POTION","LINGERING_POTION"): return 12, "derived"
    if n.endswith("_BUTTON"): return 2, "derived"
    if n.endswith("_PRESSURE_PLATE"): return 3, "derived"
    if "INFESTED" in n: return 5000, "generic"
    if n.startswith("POLISHED_") or n.startswith("CHISELED_") or n.startswith("CUT_") or n.startswith("SMOOTH_") or n.startswith("MOSSY_") or n.startswith("CRACKED_"): return 3, "generic"
    return None

# ---- categorías de salida (mismas 16 de la GUI, primera coincidencia) ----
CATS = [
 ("combat",("SWORD","_AXE","BOW","CROSSBOW","TRIDENT","SHIELD","HELMET","CHESTPLATE","LEGGINGS","BOOTS","ARROW","MACE","HORSE_ARMOR","WOLF_ARMOR")),
 ("tools",("PICKAXE","SHOVEL","_HOE","SHEARS","FLINT_AND_STEEL","FISHING_ROD","BRUSH","COMPASS","CLOCK","SPYGLASS","BUCKET")),
 ("food",("APPLE","BREAD","BEEF","PORKCHOP","CHICKEN","MUTTON","RABBIT","COD","SALMON","CARROT","POTATO","BEETROOT","COOKIE","CAKE","PIE","STEW","SOUP","MELON_SLICE","BERRIES","HONEY_BOTTLE","DRIED_KELP","MILK","ROTTEN_FLESH","SPIDER_EYE","PUFFERFISH","TROPICAL_FISH")),
 ("brewing",("POTION","BREWING_STAND","BLAZE_POWDER","GHAST_TEAR","FERMENTED_SPIDER_EYE","NETHER_WART","DRAGON_BREATH","GLASS_BOTTLE","CAULDRON")),
 ("redstone",("REDSTONE","REPEATER","COMPARATOR","PISTON","OBSERVER","HOPPER","DISPENSER","DROPPER","LEVER","DAYLIGHT","NOTE_BLOCK","TARGET","TRIPWIRE","SCULK","LIGHTNING_ROD","TNT","CRAFTER","BULB","PRESSURE_PLATE","_BUTTON","SLIME_BLOCK","HONEY_BLOCK","RAIL")),
 ("transport",("MINECART","BOAT","RAFT","SADDLE","ELYTRA","LEAD","CARROT_ON_A_STICK","FUNGUS_ON_A_STICK")),
 ("minerals",("INGOT","NUGGET","DIAMOND","EMERALD","LAPIS","QUARTZ","RAW_","COAL","_ORE","ANCIENT_DEBRIS","AMETHYST","NETHERITE","COPPER","IRON_BLOCK","GOLD_BLOCK","PRISMARINE_SHARD","PRISMARINE_CRYSTALS")),
 ("nether",("NETHER","BLAZE","GHAST","MAGMA","PIGLIN","WITHER","SOUL_","CRIMSON","WARPED","BLACKSTONE","BASALT","SHROOMLIGHT","GLOWSTONE","RESPAWN","CRYING","STRIDER")),
 ("end",("END_","CHORUS","PURPUR","SHULKER","DRAGON")),
 ("aquatic",("FISH","KELP","SEAGRASS","CORAL","PRISMARINE","NAUTILUS","HEART_OF_THE_SEA","CONDUIT","SPONGE","SEA_","TURTLE","SCUTE","GLOW_INK","INK_SAC")),
 ("farming",("SEEDS","WHEAT","FARMLAND","COMPOSTER","BONE_MEAL","SUGAR_CANE","PUMPKIN","MELON","HAY_BLOCK","EGG","COCOA","_PROPAGULE","POD")),
 ("nature",("SAPLING","LEAVES","TULIP","DAISY","ORCHID","FERN","GRASS","VINE","MOSS","MUSHROOM","ROOTS","LILY_PAD","AZALEA","CACTUS","DANDELION","POPPY","ALLIUM","BLUET","CORNFLOWER","LILAC","ROSE","PEONY","SUNFLOWER","FLOWER","PETALS","DRIPLEAF","DRIPSTONE","LICHEN","BAMBOO","DEAD_BUSH","TORCHFLOWER","PITCHER","SPORE")),
 ("decoration",("BANNER","CANDLE","PAINTING","ITEM_FRAME","FLOWER_POT","_HEAD","_SKULL","CARPET","ARMOR_STAND","POTTERY","SHERD","DISC","TRIM","TEMPLATE","BELL","LANTERN","TORCH","CHAIN","WOOL","BED","TERRACOTTA","GLASS","CONCRETE","DYE")),
 ("utility",("CHEST","BARREL","SHULKER_BOX","BOOK","MAP","PAPER","NAME_TAG","BUNDLE","ENDER_PEARL","ENDER_EYE","ENDER_CHEST","ANVIL","GRINDSTONE","SMITHING_TABLE","ENCHANTING_TABLE","CRAFTING_TABLE","FURNACE","SMOKER","LOOM","STONECUTTER","LECTERN","CARTOGRAPHY","FLETCHING","JUKEBOX","BEACON","TOTEM","EXPERIENCE_BOTTLE","FIREWORK","LADDER","SCAFFOLDING","SIGN","DOOR","TRAPDOOR","BEEHIVE","BEE_NEST","LODESTONE","RECOVERY","GOAT_HORN","FIRE_CHARGE","STRING","STICK","BOWL")),
 ("building",("PLANKS","_LOG","_WOOD","_STAIRS","_SLAB","_WALL","_FENCE","_BRICKS","_BRICK","STONE","SANDSTONE","DEEPSLATE","TUFF","GRANITE","DIORITE","ANDESITE","COBBLE","DIRT","SAND","GRAVEL","CLAY","MUD","SNOW","ICE","OBSIDIAN","QUARTZ","BRICKS")),
]
def category(n):
    for c,toks in CATS:
        if any(t in n for t in toks): return c
    return "misc"

CAT_DEFAULT = {"building":3,"decoration":4,"nature":2,"misc":6,"redstone":10,"utility":10,"minerals":12,"nether":6,"end":14,"aquatic":4,"farming":2,"food":4,"brewing":10,"tools":15,"combat":15,"transport":12}

rows = []
for n in sorted(set(items)):
    if n in CREATIVE_ONLY or n.endswith("_SPAWN_EGG") or n.startswith("INFESTED_"): price,basis = 5000,"creative_only"
    elif n in P: price,basis = P[n], BASIS.get(n,"derived")
    else:
        d = derived_price(n) or family(n)
        if d: price,basis = d
        else:
            price,basis = CAT_DEFAULT[category(n)], "generic"
    price = max(1, int(price))
    rows.append((category(n), n, price, basis))
rows.sort(key=lambda r:(r[0], r[2], r[1]))
out = []
out.append("# AETHERIUM-ECONOMY-AC — catálogo COMPLETO de precios (Minecraft 1.21.4) — BORRADOR PARA REVISIÓN")
out.append("# Generado con tools/generate_price_catalog.py. No se aplica hasta que el Arquitecto lo apruebe (ver docs/PRICE-CATALOG-FULL.md).")
out.append("schema_version: 1"); out.append("catalog_id: aetherium:vanilla"); out.append("currency: AC")
out.append("activation:"); out.append("  enabled: false"); out.append("  approval_required: true"); out.append("  mode: draft")
out.append("  source: tools/generate_price_catalog.py (reglas + anclas del catálogo maestro)")
out.append("pricing:"); out.append("  buyback:"); out.append("    enabled: false")
out.append("products:")
for cat,n,price,basis in rows:
    out += [f"  - item: {n}", f"    category: {cat}", f"    proposed_unit_price_ac: {price}", f"    basis: {basis}", f"    status: proposed"]
open(sys.argv[2],"w").write("\n".join(out)+"\n")
from collections import Counter
print(len(rows),"ítems;",dict(Counter(r[3] for r in rows)))
print("por categoría:",dict(Counter(r[0] for r in rows)))
open(sys.argv[2]+".generic.txt","w").write("\n".join(f"{r[1]} {r[2]} [{r[0]}]" for r in rows if r[3]=="generic"))

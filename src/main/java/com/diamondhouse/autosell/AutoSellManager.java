package com.diamondhouse.autosell;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.manager.AuctionManager;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Converts an ItemStack into auto-sell XP. Values are XP per item; the GUI
 * multiplies by stack amount. 100 XP = 1 diamond by default, so a diamond is
 * worth exactly one diamond and cannot be farmed in a loop.
 */
public class AutoSellManager {

    private final Plugin plugin;
    private final PluginConfig config;
    private final AuctionManager auctions;

    /** Material name -> XP per item; also serves as an explicit "not sellable" set at 0. */
    private volatile Map<String, Double> values = Map.of();
    /** Name suffix -> XP per item (e.g. _LOG, _WOOL), evaluated in insertion order. */
    private volatile Map<String, Double> groups = Map.of();

    /** Items that must never be bought automatically, even with a fallback value. */
    private static final Set<String> NEVER_SELLABLE = Set.of(
            "BEDROCK", "BARRIER", "LIGHT", "STRUCTURE_BLOCK", "STRUCTURE_VOID", "JIGSAW",
            "COMMAND_BLOCK", "CHAIN_COMMAND_BLOCK", "REPEATING_COMMAND_BLOCK",
            "COMMAND_BLOCK_MINECART", "SPAWNER", "TRIAL_SPAWNER", "VAULT", "OMINOUS_VAULT",
            "END_PORTAL_FRAME", "BUDDING_AMETHYST", "REINFORCED_DEEPSLATE",
            "TEST_BLOCK", "TEST_INSTANCE_BLOCK",
            "KNOWLEDGE_BOOK", "DEBUG_STICK");

    private static final Map<String, Double> DEFAULT_VALUES = new HashMap<>();
    private static final Map<String, Double> DEFAULT_GROUPS = new LinkedHashMap<>();

    static {
        // Common blocks
        put("DIRT", 0.05); put("GRASS_BLOCK", 0.05); put("COARSE_DIRT", 0.05);
        put("ROOTED_DIRT", 0.05); put("PODZOL", 0.05); put("MYCELIUM", 0.05);
        put("COBBLESTONE", 0.05); put("STONE", 0.1); put("STONE_BRICKS", 0.1);
        put("DEEPSLATE", 0.1); put("COBBLED_DEEPSLATE", 0.1); put("SAND", 0.05);
        put("RED_SAND", 0.05); put("GRAVEL", 0.05); put("CLAY", 0.1);
        put("NETHERRACK", 0.02); put("SOUL_SAND", 0.05); put("SOUL_SOIL", 0.05);
        put("END_STONE", 0.05); put("OBSIDIAN", 0.2); put("CRYING_OBSIDIAN", 0.5);
        put("GLASS", 0.1); put("GLOWSTONE", 0.3); put("SEA_LANTERN", 0.5);
        put("CHEST", 0.5); put("TRAPPED_CHEST", 0.6); put("BARREL", 0.5);
        put("FURNACE", 0.2); put("BLAST_FURNACE", 0.5); put("SMOKER", 0.5);
        put("HOPPER", 3.0); put("TNT", 0.5); put("END_CRYSTAL", 10.0);
        put("RESPAWN_ANCHOR", 10.0); put("LODESTONE", 10.0); put("SHULKER_BOX", 10.0);
        put("BUNDLE", 5.0); put("BEACON", 100.0); put("CONDUIT", 50.0);
        put("ENCHANTING_TABLE", 10.0); put("ANVIL", 3.0); put("JUKEBOX", 2.0);

        // Ores, ingots and gems
        put("COAL", 0.5); put("CHARCOAL", 0.5); put("RAW_IRON", 1.0);
        put("IRON_INGOT", 5.0); put("RAW_COPPER", 0.5); put("COPPER_INGOT", 1.0);
        put("RAW_GOLD", 1.5); put("GOLD_INGOT", 6.0); put("REDSTONE", 0.5);
        put("LAPIS_LAZULI", 1.0); put("QUARTZ", 0.5); put("AMETHYST_SHARD", 2.0);
        put("EMERALD", 80.0); put("DIAMOND", 100.0); put("NETHERITE_SCRAP", 100.0);
        put("NETHERITE_INGOT", 400.0);
        put("IRON_ORE", 3.0); put("DEEPSLATE_IRON_ORE", 3.0);
        put("GOLD_ORE", 4.0); put("DEEPSLATE_GOLD_ORE", 4.0);
        put("DIAMOND_ORE", 100.0); put("DEEPSLATE_DIAMOND_ORE", 100.0);
        put("EMERALD_ORE", 80.0); put("DEEPSLATE_EMERALD_ORE", 80.0);
        put("ANCIENT_DEBRIS", 150.0);
        put("COAL_ORE", 0.5); put("DEEPSLATE_COAL_ORE", 0.5);
        put("COPPER_ORE", 0.5); put("DEEPSLATE_COPPER_ORE", 0.5);
        put("REDSTONE_ORE", 0.5); put("DEEPSLATE_REDSTONE_ORE", 0.5);
        put("LAPIS_ORE", 1.0); put("DEEPSLATE_LAPIS_ORE", 1.0);
        put("NETHER_QUARTZ_ORE", 0.5); put("NETHER_GOLD_ORE", 0.5);

        // Compact blocks
        put("DIAMOND_BLOCK", 900.0); put("NETHERITE_BLOCK", 3600.0);
        put("EMERALD_BLOCK", 720.0); put("IRON_BLOCK", 45.0);
        put("GOLD_BLOCK", 54.0); put("COPPER_BLOCK", 9.0);
        put("COAL_BLOCK", 4.5); put("LAPIS_BLOCK", 9.0);
        put("REDSTONE_BLOCK", 4.5); put("QUARTZ_BLOCK", 2.0);
        put("AMETHYST_BLOCK", 8.0); put("SLIME_BLOCK", 4.5);
        put("HONEY_BLOCK", 1.0); put("HAY_BLOCK", 1.8);

        // Food
        put("WHEAT", 0.2); put("BREAD", 0.5); put("CARROT", 0.1);
        put("POTATO", 0.1); put("BAKED_POTATO", 0.3); put("BEETROOT", 0.1);
        put("APPLE", 0.3); put("GOLDEN_APPLE", 20.0);
        put("ENCHANTED_GOLDEN_APPLE", 200.0); put("SWEET_BERRIES", 0.05);
        put("GLOW_BERRIES", 0.1); put("MELON_SLICE", 0.05); put("PUMPKIN", 0.2);
        put("BEEF", 0.2); put("COOKED_BEEF", 0.5); put("PORKCHOP", 0.2);
        put("COOKED_PORKCHOP", 0.5); put("CHICKEN", 0.2); put("COOKED_CHICKEN", 0.5);
        put("MUTTON", 0.2); put("COOKED_MUTTON", 0.5); put("RABBIT", 0.2);
        put("COOKED_RABBIT", 0.5); put("COD", 0.2); put("COOKED_COD", 0.4);
        put("SALMON", 0.2); put("COOKED_SALMON", 0.4); put("ROTTEN_FLESH", 0.05);
        put("SPIDER_EYE", 0.2); put("POISONOUS_POTATO", 0.05);

        // Drops and special items
        put("BONE", 0.1); put("BONE_MEAL", 0.05); put("STRING", 0.1);
        put("FEATHER", 0.1); put("LEATHER", 0.3); put("RABBIT_HIDE", 0.1);
        put("GUNPOWDER", 0.5); put("BLAZE_ROD", 2.0); put("BLAZE_POWDER", 0.5);
        put("ENDER_PEARL", 5.0); put("ENDER_EYE", 8.0); put("SLIME_BALL", 0.5);
        put("MAGMA_CREAM", 1.0); put("PHANTOM_MEMBRANE", 1.0);
        put("SHULKER_SHELL", 50.0); put("NETHER_STAR", 500.0);
        put("DRAGON_EGG", 1000.0); put("TOTEM_OF_UNDYING", 300.0);
        put("ELYTRA", 500.0); put("TRIDENT", 100.0); put("BOW", 2.0);
        put("CROSSBOW", 5.0); put("SHIELD", 10.0); put("FISHING_ROD", 1.0);
        put("SHEARS", 1.0); put("FLINT_AND_STEEL", 1.0); put("MACE", 500.0);
        put("ARROW", 0.05); put("SPECTRAL_ARROW", 0.1); put("TIPPED_ARROW", 0.2);
        put("EXPERIENCE_BOTTLE", 5.0); put("HONEY_BOTTLE", 1.0);
        put("BOOK", 0.5); put("ENCHANTED_BOOK", 20.0); put("PAPER", 0.05);
        put("NAME_TAG", 0.5); put("SADDLE", 2.0); put("LEAD", 0.5);
        put("POTION", 1.0); put("SPLASH_POTION", 1.5); put("LINGERING_POTION", 2.0);
        put("DRAGON_BREATH", 5.0); put("NETHERITE_UPGRADE_SMITHING_TEMPLATE", 50.0);
        put("HEAVY_CORE", 500.0); put("HEART_OF_THE_SEA", 200.0);
        put("NAUTILUS_SHELL", 20.0); put("ECHO_SHARD", 20.0);
        put("DISC_FRAGMENT_5", 5.0); put("RECOVERY_COMPASS", 10.0);
        put("COMPASS", 1.0); put("CLOCK", 1.0); put("LAVA_BUCKET", 2.0);
        put("MILK_BUCKET", 1.5); put("TRIAL_KEY", 10.0);
        put("OMINOUS_TRIAL_KEY", 20.0); put("WIND_CHARGE", 0.5);
        put("BREEZE_ROD", 10.0); put("OMINOUS_BOTTLE", 5.0);

        // Stone, plants and block families
        put("CALCITE", 0.05); put("TUFF", 0.05); put("DRIPSTONE_BLOCK", 0.1);
        put("POINTED_DRIPSTONE", 0.1); put("MUD", 0.05);
        put("MUDDY_MANGROVE_ROOTS", 0.1); put("MANGROVE_ROOTS", 0.1);
        put("MOSS_BLOCK", 0.05); put("MOSS_CARPET", 0.02);
        put("PALE_MOSS_BLOCK", 0.05); put("PALE_MOSS_CARPET", 0.02);
        put("PALE_HANGING_MOSS", 0.02); put("BUSH", 0.02);
        put("FIREFLY_BUSH", 0.02); put("LEAF_LITTER", 0.02);
        put("WILDFLOWERS", 0.02); put("SHORT_GRASS", 0.02);
        put("TALL_GRASS", 0.02); put("FERN", 0.02); put("LARGE_FERN", 0.02);
        put("SHORT_DRY_GRASS", 0.02); put("TALL_DRY_GRASS", 0.02);
        put("DEAD_BUSH", 0.02); put("HANGING_ROOTS", 0.02);
        put("VINES", 0.02); put("GLOW_LICHEN", 0.05);
        put("SPORE_BLOSSOM", 0.2); put("BIG_DRIPLEAF", 0.05);
        put("SMALL_DRIPLEAF", 0.05); put("CAVE_VINES", 0.02);
        put("SEAGRASS", 0.02); put("TALL_SEAGRASS", 0.02);
        put("KELP", 0.05); put("SUGAR_CANE", 0.05);
        put("CACTUS", 0.1); put("CACTUS_FLOWER", 0.2);
        put("BAMBOO", 0.05); put("BAMBOO_SHOOT", 0.05);
        put("SNOW", 0.02); put("SNOW_BLOCK", 0.05);
        put("ICE", 0.1); put("PACKED_ICE", 1.0); put("BLUE_ICE", 2.5);
        put("SPONGE", 1.0); put("WET_SPONGE", 0.2);
        put("BEE_NEST", 2.0); put("BEEHIVE", 2.0);
        put("BONE_BLOCK", 1.0); put("HONEYCOMB_BLOCK", 1.0);
        put("DRIED_KELP_BLOCK", 0.9); put("RESIN_BLOCK", 4.5);
        put("RESIN_CLUMP", 0.2); put("GILDED_BLACKSTONE", 5.0);
        put("CHORUS_FLOWER", 1.0); put("CHORUS_PLANT", 1.0);
        put("CREAKING_HEART", 50.0);
        put("MUSHROOM_STEM", 0.1); put("BROWN_MUSHROOM_BLOCK", 0.3);
        put("RED_MUSHROOM_BLOCK", 0.3);
        put("RAW_COPPER_BLOCK", 4.5); put("RAW_IRON_BLOCK", 9.0);
        put("RAW_GOLD_BLOCK", 13.5); put("NETHER_WART_BLOCK", 0.9);

        // Copper oxidation/wax variants (blocks are nine ingots; shapes scale down)
        put("EXPOSED_COPPER", 9.0); put("WEATHERED_COPPER", 9.0);
        put("OXIDIZED_COPPER", 9.0); put("WAXED_EXPOSED_COPPER", 9.0);
        put("WAXED_WEATHERED_COPPER", 9.0); put("WAXED_OXIDIZED_COPPER", 9.0);
        put("CUT_COPPER", 9.0); put("CHISELED_COPPER", 9.0);
        // Base copper item names do not carry a leading "_", so the suffix groups need these exacts;
        // waxed/oxidized variants share the same tail and are covered by the groups below.
        put("COPPER_GRATE", 9.0); put("COPPER_BULB", 7.0);
        put("COPPER_CHEST", 9.0); put("COPPER_GOLEM_STATUE", 9.0);
        put("COPPER_BARS", 0.5); put("COPPER_CHAIN", 1.0);
        put("COPPER_LANTERN", 1.5); put("COPPER_TORCH", 0.5);
        put("COPPER_DOOR", 2.0); put("COPPER_TRAPDOOR", 1.0);

        // Stone families (blocks that would otherwise take the 0.02 fallback)
        put("ANDESITE", 0.1); put("DIORITE", 0.1); put("GRANITE", 0.1);
        put("BASALT", 0.05); put("BLACKSTONE", 0.1);
        put("SANDSTONE", 0.1); put("PRISMARINE", 0.15);
        put("DARK_PRISMARINE", 0.15); put("PURPUR_BLOCK", 0.2);
        put("TINTED_GLASS", 0.1); put("TERRACOTTA", 0.1);
        put("MOSSY_COBBLESTONE", 0.05); put("BAMBOO_BLOCK", 0.1);
        put("POLISHED_ANDESITE", 0.05); put("POLISHED_BASALT", 0.05);
        put("POLISHED_BLACKSTONE", 0.1); put("POLISHED_DEEPSLATE", 0.1);
        put("POLISHED_DIORITE", 0.05); put("POLISHED_GRANITE", 0.05);
        put("POLISHED_TUFF", 0.05); put("SMOOTH_BASALT", 0.05);
        put("CHISELED_DEEPSLATE", 0.1); put("CHISELED_POLISHED_BLACKSTONE", 0.1);
        put("AZALEA", 0.05); put("FLOWERING_AZALEA", 0.05);
        put("FARMLAND", 0.05); put("DIRT_PATH", 0.05);
        put("MELON", 0.2); put("CARVED_PUMPKIN", 0.2);
        put("JACK_O_LANTERN", 0.3); put("CRAFTING_TABLE", 0.5);
        put("BANNER", 0.1); put("DRIED_GHAST", 5.0);
        put("AMETHYST_CLUSTER", 8.0);
        put("SCULK", 1.0); put("SCULK_VEIN", 0.1);
        put("SCULK_SENSOR", 5.0); put("SCULK_CATALYST", 10.0);
        put("SCULK_SHRIEKER", 10.0);

        // Functional blocks
        put("CHIPPED_ANVIL", 2.0); put("DAMAGED_ANVIL", 1.0);
        put("MINECART", 1.0); put("RAIL", 0.1);
        put("TORCH", 0.1); put("SOUL_TORCH", 0.2); put("REDSTONE_TORCH", 0.3);
        put("LANTERN", 1.0); put("SOUL_LANTERN", 1.5);
        put("IRON_BARS", 0.5); put("IRON_CHAIN", 0.3); put("CHAIN", 0.3);
        put("IRON_DOOR", 2.0); put("IRON_TRAPDOOR", 1.5);
        put("LADDER", 0.1); put("SCAFFOLDING", 0.1);
        put("ITEM_FRAME", 0.3); put("GLOW_ITEM_FRAME", 0.5);
        put("PAINTING", 1.0); put("ARMOR_STAND", 1.0); put("FLOWER_POT", 0.1);
        put("BOOKSHELF", 1.5); put("CHISELED_BOOKSHELF", 2.0);
        put("LECTERN", 1.5); put("CARTOGRAPHY_TABLE", 1.5);
        put("FLETCHING_TABLE", 1.0); put("SMITHING_TABLE", 2.0);
        put("LOOM", 1.0); put("STONECUTTER", 1.5); put("GRINDSTONE", 1.5);
        put("COMPOSTER", 1.0); put("CAULDRON", 3.0);
        put("WATER_CAULDRON", 3.0); put("LAVA_CAULDRON", 3.5);
        put("POWDER_SNOW_CAULDRON", 3.0); put("BREWING_STAND", 2.0);
        put("CAMPFIRE", 1.5); put("SOUL_CAMPFIRE", 2.0); put("BELL", 15.0);
        put("DAYLIGHT_DETECTOR", 1.0); put("OBSERVER", 3.0);
        put("PISTON", 2.0); put("STICKY_PISTON", 2.5);
        put("DISPENSER", 2.0); put("DROPPER", 1.5); put("CRAFTER", 5.0);
        put("TARGET", 3.0); put("TRIPWIRE", 0.1); put("TRIPWIRE_HOOK", 0.3);
        put("LEVER", 0.1); put("NOTE_BLOCK", 1.0); put("REDSTONE_LAMP", 1.5);
        put("REDSTONE_COMPARATOR", 1.5); put("REDSTONE_REPEATER", 1.5);
        put("END_ROD", 1.0); put("ENDER_CHEST", 8.0);
        put("LIGHTNING_ROD", 2.0); put("DECORATED_POT", 2.0);

        // Food and materials
        put("COOKIE", 0.3); put("CAKE", 1.5); put("BEETROOT_SOUP", 0.5);
        put("MUSHROOM_STEW", 0.5); put("RABBIT_STEW", 0.5);
        put("SUSPICIOUS_STEW", 0.8); put("PUMPKIN_PIE", 0.5);
        put("GOLDEN_CARROT", 10.0); put("DRIED_KELP", 0.2);
        put("PUFFERFISH", 0.2); put("TROPICAL_FISH", 0.2);
        put("CLAY_BALL", 0.05); put("COPPER_NUGGET", 0.1);
        put("GOLD_NUGGET", 0.15); put("IRON_NUGGET", 0.05);
        put("NETHER_BRICK", 0.1); put("MUD_BRICK", 0.1);
        put("FLINT", 0.1); put("GHAST_TEAR", 2.0);
        put("GLISTERING_MELON_SLICE", 0.5); put("GLOW_INK_SAC", 0.3);
        put("INK_SAC", 0.2); put("GLOWSTONE_DUST", 0.2);
        put("HONEYCOMB", 0.5); put("FERMENTED_SPIDER_EYE", 0.5);
        put("RABBIT_FOOT", 0.5); put("ARMADILLO_SCUTE", 0.5);
        put("TURTLE_SCUTE", 0.5); put("SCUTE", 0.5);
        put("SUGAR", 0.05); put("STICK", 0.02); put("BRICK", 0.1);
        put("NETHER_WART", 0.1); put("COCOA_BEANS", 0.1); put("BRICKS", 0.15);

        // Tools and odd items
        put("BRUSH", 2.0); put("SPYGLASS", 3.0); put("GOAT_HORN", 5.0);
        put("FIREWORK_ROCKET", 1.0); put("FIREWORK_STAR", 2.0);
        put("FIRE_CHARGE", 0.5); put("SNOWBALL", 0.02); put("EGG", 0.05);
        put("GLASS_BOTTLE", 0.1); put("CHORUS_FRUIT", 0.2);
        put("POPPED_CHORUS_FRUIT", 0.3);
        put("PRISMARINE_CRYSTALS", 0.5); put("PRISMARINE_SHARD", 0.5);
        put("WRITABLE_BOOK", 0.5); put("WRITTEN_BOOK", 1.0);
        put("MAP", 0.5); put("FILLED_MAP", 2.0);
        put("CARROT_ON_A_STICK", 1.0); put("WARPED_FUNGUS_ON_A_STICK", 1.0);
        put("TURTLE_HELMET", 3.0); put("WOLF_ARMOR", 3.0);
        put("BUCKET", 1.0); put("CANDLE", 0.1);
        put("PITCHER_POD", 0.05);

        // Broad suffix groups (checked after exact values, most specific first)
        DEFAULT_GROUPS.put("_COPPER_SLAB", 4.5);
        DEFAULT_GROUPS.put("_COPPER_STAIRS", 6.0);
        DEFAULT_GROUPS.put("_COPPER_DOOR", 2.0);
        DEFAULT_GROUPS.put("_COPPER_TRAPDOOR", 1.0);
        DEFAULT_GROUPS.put("_COPPER_GRATE", 9.0);
        DEFAULT_GROUPS.put("_COPPER_BULB", 7.0);
        DEFAULT_GROUPS.put("_COPPER_GOLEM_STATUE", 9.0);
        DEFAULT_GROUPS.put("_COPPER_CHEST", 9.0);
        DEFAULT_GROUPS.put("_COPPER_BARS", 0.5);
        DEFAULT_GROUPS.put("_COPPER_CHAIN", 1.0);
        DEFAULT_GROUPS.put("_COPPER_LANTERN", 1.5);
        DEFAULT_GROUPS.put("_COPPER_TORCH", 0.5);
        DEFAULT_GROUPS.put("_COPPER_BLOCK", 9.0);
        DEFAULT_GROUPS.put("_CHISELED_COPPER", 9.0);
        DEFAULT_GROUPS.put("_CUT_COPPER", 9.0);
        DEFAULT_GROUPS.put("_COPPER", 1.0);

        DEFAULT_GROUPS.put("_CHEST_BOAT", 0.2);
        DEFAULT_GROUPS.put("_RAFT", 0.2);
        DEFAULT_GROUPS.put("_BOAT", 0.2);
        DEFAULT_GROUPS.put("_MINECART", 1.0);
        DEFAULT_GROUPS.put("_SHELF", 0.15);
        DEFAULT_GROUPS.put("_HANGING_SIGN", 0.1);
        DEFAULT_GROUPS.put("_SIGN", 0.1);
        DEFAULT_GROUPS.put("_LOG", 0.2);
        DEFAULT_GROUPS.put("_WOOD", 0.2);
        DEFAULT_GROUPS.put("_STEM", 0.2);
        DEFAULT_GROUPS.put("_HYPHAE", 0.2);
        DEFAULT_GROUPS.put("_NYLIUM", 0.1);
        DEFAULT_GROUPS.put("_WART_BLOCK", 0.9);
        DEFAULT_GROUPS.put("_FUNGUS", 0.05);
        DEFAULT_GROUPS.put("_ROOTS", 0.02);
        DEFAULT_GROUPS.put("_PLANKS", 0.05);
        DEFAULT_GROUPS.put("_MOSAIC", 0.1);
        DEFAULT_GROUPS.put("_BAMBOO_BLOCK", 0.1);

        DEFAULT_GROUPS.put("_BANNER_PATTERN", 5.0);
        DEFAULT_GROUPS.put("_BANNER", 0.1);
        DEFAULT_GROUPS.put("_BED", 0.2);
        DEFAULT_GROUPS.put("_CANDLE", 0.1);
        DEFAULT_GROUPS.put("_HARNESS", 2.0);
        DEFAULT_GROUPS.put("_DYE", 0.2);
        DEFAULT_GROUPS.put("_SHULKER_BOX", 10.0);
        DEFAULT_GROUPS.put("_WOOL", 0.15);
        DEFAULT_GROUPS.put("_CARPET", 0.05);
        DEFAULT_GROUPS.put("_GLAZED_TERRACOTTA", 0.15);
        DEFAULT_GROUPS.put("_TERRACOTTA", 0.1);
        DEFAULT_GROUPS.put("_CONCRETE_POWDER", 0.05);
        DEFAULT_GROUPS.put("_CONCRETE", 0.1);
        DEFAULT_GROUPS.put("_STAINED_GLASS_PANE", 0.03);
        DEFAULT_GROUPS.put("_STAINED_GLASS", 0.1);
        DEFAULT_GROUPS.put("_GLASS_PANE", 0.01);

        DEFAULT_GROUPS.put("_SLAB", 0.05);
        DEFAULT_GROUPS.put("_STAIRS", 0.075);
        DEFAULT_GROUPS.put("_WALL", 0.05);
        DEFAULT_GROUPS.put("_BRICKS", 0.15);
        DEFAULT_GROUPS.put("_BRICK", 0.1);
        DEFAULT_GROUPS.put("_PILLAR", 0.1);
        DEFAULT_GROUPS.put("_TILES", 0.1);
        DEFAULT_GROUPS.put("_SANDSTONE", 0.1);
        DEFAULT_GROUPS.put("_PRISMARINE", 0.15);
        DEFAULT_GROUPS.put("_TUFF", 0.05);
        DEFAULT_GROUPS.put("_FROGLIGHT", 2.0);
        DEFAULT_GROUPS.put("_AMETHYST_CLUSTER", 8.0);
        DEFAULT_GROUPS.put("_AMETHYST_BUD", 4.0);
        DEFAULT_GROUPS.put("_SCULK_SENSOR", 5.0);
        DEFAULT_GROUPS.put("_SCULK_CATALYST", 10.0);
        DEFAULT_GROUPS.put("_SCULK_SHRIEKER", 10.0);
        DEFAULT_GROUPS.put("_SCULK_VEIN", 0.1);
        DEFAULT_GROUPS.put("_SCULK", 1.0);

        DEFAULT_GROUPS.put("_FENCE_GATE", 0.1);
        DEFAULT_GROUPS.put("_FENCE", 0.1);
        DEFAULT_GROUPS.put("_DOOR", 0.1);
        DEFAULT_GROUPS.put("_TRAPDOOR", 0.1);
        DEFAULT_GROUPS.put("_BUTTON", 0.02);
        DEFAULT_GROUPS.put("_PRESSURE_PLATE", 0.02);

        DEFAULT_GROUPS.put("_CORAL_BLOCK", 0.1);
        DEFAULT_GROUPS.put("_CORAL_FAN", 0.05);
        DEFAULT_GROUPS.put("_CORAL", 0.05);
        DEFAULT_GROUPS.put("_LEAVES", 0.02);
        DEFAULT_GROUPS.put("_SAPLING", 0.05);
        DEFAULT_GROUPS.put("_PROPAGULE", 0.05);
        DEFAULT_GROUPS.put("_SEEDS", 0.02);
        DEFAULT_GROUPS.put("_TULIP", 0.05);

        DEFAULT_GROUPS.put("_ORE", 2.0);
        DEFAULT_GROUPS.put("_RAIL", 0.1);
        DEFAULT_GROUPS.put("_BUCKET", 1.0);
        DEFAULT_GROUPS.put("_MUSIC_DISC", 5.0);
        DEFAULT_GROUPS.put("_POTTERY_SHERD", 2.0);
        DEFAULT_GROUPS.put("_SMITHING_TEMPLATE", 20.0);
        DEFAULT_GROUPS.put("_NUGGET", 0.1);
        DEFAULT_GROUPS.put("_SCUTE", 0.5);
        DEFAULT_GROUPS.put("_STEW", 0.5);
        DEFAULT_GROUPS.put("_SOUP", 0.5);
        DEFAULT_GROUPS.put("_BARS", 0.5);
        DEFAULT_GROUPS.put("_CHAIN", 0.3);
        DEFAULT_GROUPS.put("_LANTERN", 1.0);
        DEFAULT_GROUPS.put("_TORCH", 0.1);
        DEFAULT_GROUPS.put("_BUNDLE", 5.0);
        DEFAULT_GROUPS.put("_SPAWN_EGG", 0.0);
    }

    private static void put(String material, double xp) {
        DEFAULT_VALUES.put(material, xp);
    }

    public AutoSellManager(DiamondHouse plugin) {
        this(plugin, plugin.getPluginConfig(), plugin.getAuctionManager());
    }

    /** Testable constructor. */
    public AutoSellManager(Plugin plugin, PluginConfig config, AuctionManager auctions) {
        this.plugin = plugin;
        this.config = config;
        this.auctions = auctions;
        reload();
    }

    /** Re-reads values/groups from config; built-in defaults remain the base. */
    public void reload() {
        Map<String, Double> newValues = new HashMap<>(DEFAULT_VALUES);
        ConfigurationSection valueSection = plugin.getConfig().getConfigurationSection("autosell.values");
        if (valueSection != null) {
            for (String key : valueSection.getKeys(false)) {
                newValues.put(key.toUpperCase(Locale.ROOT), Math.max(0.0, valueSection.getDouble(key, 0.0)));
            }
        }

        Map<String, Double> newGroups = new LinkedHashMap<>(DEFAULT_GROUPS);
        ConfigurationSection groupSection = plugin.getConfig().getConfigurationSection("autosell.groups");
        if (groupSection != null) {
            for (String key : groupSection.getKeys(false)) {
                newGroups.put(key.toUpperCase(Locale.ROOT), Math.max(0.0, groupSection.getDouble(key, 0.0)));
            }
        }

        this.values = newValues;
        this.groups = newGroups;
    }

    /** Total XP for the whole stack, or 0 when the item cannot be sold. */
    public double getValue(ItemStack item) {
        return getValue(item, 0);
    }

    private double getValue(ItemStack item, int depth) {
        if (item == null || item.getType().isAir() || depth > 4) return 0.0;
        Material material = item.getType();

        if (NEVER_SELLABLE.contains(material.name())) return 0.0;
        if (auctions != null && auctions.isMaterialBlacklisted(material)) return 0.0;

        ItemMeta meta = item.getItemMeta();
        if (meta != null && config.isAutoSellSkipCustomItems()
                && (meta.hasDisplayName() || meta.hasLore())) {
            // Never destroy another plugin's custom/quest item by accident.
            return 0.0;
        }

        double base = baseValue(material);
        if (base <= 0.0) return 0.0;

        double multiplier = 1.0;
        if (meta instanceof Damageable damageable && material.getMaxDurability() > 0 && damageable.hasDamage()) {
            double remaining = (material.getMaxDurability() - damageable.getDamage())
                    / (double) material.getMaxDurability();
            multiplier *= Math.max(config.getAutoSellMinDurabilityMultiplier(),
                    Math.min(1.0, remaining));
        }
        if (meta != null && meta.hasEnchants()) {
            multiplier *= config.getAutoSellEnchantedMultiplier();
        }

        double contents = 0.0;
        if (meta instanceof BlockStateMeta blockState && blockState.getBlockState() instanceof ShulkerBox box) {
            for (ItemStack child : box.getInventory().getContents()) {
                if (child == null || child.getType().isAir()) continue;
                double childValue = getValue(child, depth + 1);
                if (childValue <= 0.0) return 0.0; // container holds something we must not destroy
                contents += childValue;
            }
        } else if (meta instanceof BundleMeta bundle) {
            for (ItemStack child : bundle.getItems()) {
                if (child == null || child.getType().isAir()) continue;
                double childValue = getValue(child, depth + 1);
                if (childValue <= 0.0) return 0.0;
                contents += childValue;
            }
        }

        return (base * multiplier + contents) * item.getAmount();
    }

    private double baseValue(Material material) {
        String name = material.name();

        Double exact = values.get(name);
        if (exact != null) return exact;

        // Music disc names carry a number/suffix (MUSIC_DISC_13), so a suffix group cannot match them.
        if (name.startsWith("MUSIC_DISC")) return 5.0;

        for (Map.Entry<String, Double> group : groups.entrySet()) {
            if (name.endsWith(group.getKey())) return group.getValue();
        }

        double tool = toolBase(name);
        if (tool >= 0.0) return tool;

        return material.isBlock()
                ? config.getAutoSellBlockDefaultXp()
                : config.getAutoSellItemDefaultXp();
    }

    /** Base value for vanilla tools, armor and horse/nautilus armor, scaled by material tier. */
    private double toolBase(String name) {
        boolean gear = name.endsWith("_SWORD") || name.endsWith("_PICKAXE") || name.endsWith("_AXE")
                || name.endsWith("_SHOVEL") || name.endsWith("_HOE") || name.endsWith("_SPEAR")
                || name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS")
                || name.endsWith("_HORSE_ARMOR") || name.endsWith("_NAUTILUS_ARMOR");
        if (!gear) return -1.0;
        if (name.startsWith("NETHERITE_")) return 500.0;
        if (name.startsWith("DIAMOND_")) return 120.0;
        if (name.startsWith("GOLDEN_")) return 10.0;
        if (name.startsWith("CHAINMAIL_")) return 10.0;
        if (name.startsWith("IRON_")) return 8.0;
        if (name.startsWith("COPPER_")) return 3.0;
        if (name.startsWith("LEATHER_")) return 2.0;
        if (name.startsWith("STONE_")) return 1.0;
        if (name.startsWith("WOODEN_")) return 0.5;
        return -1.0;
    }
}

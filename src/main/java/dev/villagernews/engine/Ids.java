package dev.villagernews.engine;

import java.util.Locale;
import java.util.Map;

/** Maps Bedrock identifiers used by the add-on data to their Java Edition equivalents. */
public final class Ids {
    private Ids() {}

    private static final Map<String, String> ENTITY = Map.ofEntries(
            Map.entry("minecraft:villager_v2", "minecraft:villager"),
            Map.entry("oreville_vn:villager", "minecraft:villager"),
            Map.entry("minecraft:zombie_villager_v2", "minecraft:zombie_villager"),
            Map.entry("minecraft:xp_orb", "minecraft:experience_orb"),
            Map.entry("minecraft:snow_golem", "minecraft:snow_golem"),
            Map.entry("minecraft:ender_crystal", "minecraft:end_crystal"),
            Map.entry("minecraft:evocation_illager", "minecraft:evoker"),
            Map.entry("minecraft:evocation_fang", "minecraft:evoker_fangs"),
            Map.entry("minecraft:thrown_trident", "minecraft:trident"),
            Map.entry("minecraft:xp_bottle", "minecraft:experience_bottle"),
            Map.entry("minecraft:fireworks_rocket", "minecraft:firework_rocket"),
            Map.entry("minecraft:lightning_bolt", "minecraft:lightning_bolt"),
            Map.entry("minecraft:mooshroom", "minecraft:mooshroom"),
            Map.entry("minecraft:tnt", "minecraft:tnt"),
            Map.entry("minecraft:lingering_potion", "minecraft:lingering_potion"),
            Map.entry("minecraft:boat", "minecraft:oak_boat"),
            Map.entry("minecraft:chest_boat", "minecraft:oak_chest_boat"),
            Map.entry("minecraft:npc", "minecraft:villager"),
            Map.entry("oreville_vn:txczvv", "minecraft:wandering_trader"),
            Map.entry("minecraft:zombie_pigman", "minecraft:zombified_piglin"),
            Map.entry("minecraft:tropicalfish", "minecraft:tropical_fish"));

    private static final Map<String, String> BLOCK = Map.ofEntries(
            Map.entry("minecraft:grass_path", "minecraft:dirt_path"),
            Map.entry("minecraft:hardened_clay", "minecraft:terracotta"),
            Map.entry("minecraft:undyed_shulker_box", "minecraft:shulker_box"),
            Map.entry("minecraft:lit_redstone_lamp", "minecraft:redstone_lamp"),
            Map.entry("minecraft:unpowered_repeater", "minecraft:repeater"),
            Map.entry("minecraft:powered_repeater", "minecraft:repeater"),
            Map.entry("minecraft:unpowered_comparator", "minecraft:comparator"),
            Map.entry("minecraft:powered_comparator", "minecraft:comparator"),
            Map.entry("minecraft:frame", "minecraft:item_frame"),
            Map.entry("minecraft:glow_frame", "minecraft:glow_item_frame"),
            Map.entry("minecraft:standing_banner", "minecraft:white_banner"),
            Map.entry("minecraft:wall_banner", "minecraft:white_wall_banner"),
            Map.entry("minecraft:flowing_water", "minecraft:water"),
            Map.entry("minecraft:flowing_lava", "minecraft:lava"),
            Map.entry("minecraft:lit_furnace", "minecraft:furnace"),
            Map.entry("minecraft:lit_smoker", "minecraft:smoker"),
            Map.entry("minecraft:lit_blast_furnace", "minecraft:blast_furnace"),
            Map.entry("minecraft:light_block", "minecraft:light"),
            Map.entry("minecraft:portal", "minecraft:nether_portal"),
            Map.entry("minecraft:mob_spawner", "minecraft:spawner"),
            Map.entry("minecraft:noteblock", "minecraft:note_block"),
            Map.entry("minecraft:golden_rail", "minecraft:powered_rail"),
            Map.entry("minecraft:web", "minecraft:cobweb"),
            Map.entry("minecraft:snow_layer", "minecraft:snow"),
            Map.entry("minecraft:snow", "minecraft:snow_block"),
            Map.entry("minecraft:reeds", "minecraft:sugar_cane"),
            Map.entry("minecraft:waterlily", "minecraft:lily_pad"),
            Map.entry("minecraft:carved_pumpkin", "minecraft:carved_pumpkin"),
            Map.entry("minecraft:lit_pumpkin", "minecraft:jack_o_lantern"),
            Map.entry("minecraft:bed", "minecraft:red_bed"),
            Map.entry("minecraft:fence_gate", "minecraft:oak_fence_gate"),
            Map.entry("minecraft:wooden_door", "minecraft:oak_door"),
            Map.entry("minecraft:trapdoor", "minecraft:oak_trapdoor"),
            Map.entry("minecraft:wooden_button", "minecraft:oak_button"),
            Map.entry("minecraft:wooden_pressure_plate", "minecraft:oak_pressure_plate"),
            Map.entry("minecraft:stonebrick", "minecraft:stone_bricks"),
            Map.entry("minecraft:brick_block", "minecraft:bricks"),
            Map.entry("minecraft:nether_brick", "minecraft:nether_bricks"),
            Map.entry("minecraft:slime", "minecraft:slime_block"),
            Map.entry("minecraft:sea_lantern", "minecraft:sea_lantern"),
            Map.entry("minecraft:invisible_bedrock", "minecraft:barrier"),
            Map.entry("minecraft:yellow_flower", "minecraft:dandelion"),
            Map.entry("minecraft:red_flower", "minecraft:poppy"),
            Map.entry("minecraft:tallgrass", "minecraft:short_grass"),
            Map.entry("minecraft:deadbush", "minecraft:dead_bush"),
            Map.entry("minecraft:melon_block", "minecraft:melon"),
            Map.entry("minecraft:quartz_ore", "minecraft:nether_quartz_ore"),
            Map.entry("minecraft:concretepowder", "minecraft:white_concrete_powder"));

    private static final Map<String, String> ITEM = Map.ofEntries(
            Map.entry("minecraft:boat", "minecraft:oak_boat"),
            Map.entry("minecraft:chest_boat", "minecraft:oak_chest_boat"),
            Map.entry("minecraft:bed", "minecraft:red_bed"),
            Map.entry("minecraft:frame", "minecraft:item_frame"),
            Map.entry("minecraft:glow_frame", "minecraft:glow_item_frame"),
            Map.entry("minecraft:banner", "minecraft:white_banner"),
            Map.entry("minecraft:spawn_egg", "minecraft:villager_spawn_egg"),
            Map.entry("minecraft:appleenchanted", "minecraft:enchanted_golden_apple"),
            Map.entry("minecraft:carrotonastick", "minecraft:carrot_on_a_stick"),
            Map.entry("minecraft:fireworks", "minecraft:firework_rocket"),
            Map.entry("minecraft:muttonraw", "minecraft:mutton"),
            Map.entry("minecraft:record_11", "minecraft:music_disc_11"),
            Map.entry("minecraft:turtle_shell_piece", "minecraft:turtle_scute"),
            Map.entry("minecraft:scute", "minecraft:turtle_scute"),
            Map.entry("minecraft:grass_path", "minecraft:dirt_path"));

    public static String entity(String id) {
        String n = normalize(id);
        return ENTITY.getOrDefault(n, custom(n));
    }

    public static String block(String id) {
        String n = normalize(id);
        if (n.startsWith("minecraft:light_block_")) return "minecraft:light";
        if (n.endsWith("_standing_sign")) return n.replace("_standing_sign", "_sign");
        if (n.endsWith("_double_slab")) return n.replace("_double_slab", "_slab");
        if (n.equals("minecraft:standing_sign")) return "minecraft:oak_sign";
        if (n.equals("minecraft:wall_sign")) return "minecraft:oak_wall_sign";
        return BLOCK.getOrDefault(n, custom(n));
    }

    public static String item(String id) {
        String n = normalize(id);
        return ITEM.getOrDefault(n, custom(n));
    }

    public static String effect(String id) {
        String n = normalize(id).replace("minecraft:", "");
        return switch (n) {
            case "village_hero" -> "hero_of_the_village";
            case "fatal_poison" -> "poison";
            default -> n;
        };
    }

    public static String biome(String id) {
        return normalize(id);
    }

    private static String custom(String id) {
        return id.startsWith("oreville_vn:") ? "villagernews:" + id.substring("oreville_vn:".length()) : id;
    }

    private static String normalize(String id) {
        String n = id.toLowerCase(Locale.ROOT);
        return n.indexOf(':') < 0 ? "minecraft:" + n : n;
    }
}

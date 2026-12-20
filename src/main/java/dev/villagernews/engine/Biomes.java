package dev.villagernews.engine;

import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

/**
 * The add-on names biomes the Bedrock way. Rules compare against those names, so the
 * current Java biome is translated to its Bedrock name before matching.
 */
public final class Biomes {
    private Biomes() {}

    private static final Map<String, String> JAVA_TO_BEDROCK = Map.ofEntries(
            Map.entry("snowy_plains", "ice_plains"),
            Map.entry("ice_spikes", "ice_plains_spikes"),
            Map.entry("swamp", "swampland"),
            Map.entry("dark_forest", "roofed_forest"),
            Map.entry("old_growth_birch_forest", "birch_forest_mutated"),
            Map.entry("old_growth_pine_taiga", "mega_taiga"),
            Map.entry("old_growth_spruce_taiga", "redwood_taiga_mutated"),
            Map.entry("snowy_taiga", "cold_taiga"),
            Map.entry("windswept_hills", "extreme_hills"),
            Map.entry("windswept_gravelly_hills", "extreme_hills_mutated"),
            Map.entry("windswept_forest", "extreme_hills_plus_trees"),
            Map.entry("windswept_savanna", "savanna_mutated"),
            Map.entry("sparse_jungle", "jungle_edge"),
            Map.entry("badlands", "mesa"),
            Map.entry("eroded_badlands", "mesa_bryce"),
            Map.entry("wooded_badlands", "mesa_plateau_stone"),
            Map.entry("snowy_beach", "cold_beach"),
            Map.entry("stony_shore", "stone_beach"),
            Map.entry("mushroom_fields", "mushroom_island"),
            Map.entry("nether_wastes", "hell"),
            Map.entry("soul_sand_valley", "soulsand_valley"),
            Map.entry("end_highlands", "the_end"),
            Map.entry("end_midlands", "the_end"),
            Map.entry("end_barrens", "the_end"),
            Map.entry("small_end_islands", "the_end"));

    /** "minecraft:snowy_taiga" to "minecraft:cold_taiga". */
    public static String bedrockName(String javaId) {
        int c = javaId.indexOf(':');
        String ns = c < 0 ? "minecraft" : javaId.substring(0, c);
        String path = javaId.substring(c + 1);
        if (!"minecraft".equals(ns)) return javaId;
        return "minecraft:" + JAVA_TO_BEDROCK.getOrDefault(path, path);
    }

    /** Bedrock biome tags (desert, mesa, savanna, ...) checked against Java biome tags. */
    public static boolean hasTag(Holder<Biome> biome, String javaId, String tag) {
        String t = tag.startsWith("minecraft:") ? tag.substring(10) : tag;
        String path = javaId.substring(javaId.indexOf(':') + 1);
        return switch (t) {
            case "desert" -> path.equals("desert");
            case "mesa" -> is(biome, "is_badlands");
            case "savanna" -> is(biome, "is_savanna");
            case "taiga" -> is(biome, "is_taiga");
            case "jungle" -> is(biome, "is_jungle");
            case "forest" -> is(biome, "is_forest");
            case "ocean" -> is(biome, "is_ocean");
            case "river" -> is(biome, "is_river");
            case "beach" -> is(biome, "is_beach");
            case "mountain", "mountains", "extreme_hills" -> is(biome, "is_mountain") || is(biome, "is_hill");
            case "nether" -> is(biome, "is_nether");
            case "the_end" -> is(biome, "is_end");
            case "overworld" -> is(biome, "is_overworld");
            case "cold", "frozen" -> biome.value().coldEnoughToSnow(net.minecraft.core.BlockPos.ZERO, 64);
            case "swamp" -> path.contains("swamp");
            case "plains" -> path.contains("plains");
            case "mushroom_island" -> path.equals("mushroom_fields");
            default -> {
                Identifier id = Identifier.tryParse(tag);
                yield id != null && biome.is(TagKey.create(Registries.BIOME, id));
            }
        };
    }

    private static boolean is(Holder<Biome> biome, String tag) {
        return biome.is(TagKey.create(Registries.BIOME, Identifier.withDefaultNamespace(tag)));
    }
}

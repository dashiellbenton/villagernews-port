package dev.villagernews.block;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.VillagerNews;
import dev.villagernews.addon.AddonData;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
//? if >=26.4 {
import net.minecraft.world.level.block.sounds.BlockSoundSets;
//?} else {
/*import net.minecraft.world.level.block.SoundType;
*///?}
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;

/** Registers the add-on's blocks, read from the imported behavior pack, as {@code villagernews:<name>}. */
public final class AddonBlocks {
    private AddonBlocks() {}

    private static final Map<String, AddonBlock> BLOCKS = new LinkedHashMap<>();

    public static AddonBlock get(String addonId) {
        return BLOCKS.get(addonId.substring(addonId.indexOf(':') + 1));
    }

    public static Map<String, AddonBlock> all() {
        return BLOCKS;
    }

    public static void register(AddonData data) {
        for (Map.Entry<String, JsonElement> e : data.blocks().entrySet()) {
            BedrockBlockDef def;
            try {
                def = new BedrockBlockDef(e.getKey(), e.getValue().getAsJsonObject());
            } catch (RuntimeException ex) {
                VillagerNews.LOG.warn("Skipping add-on block {}: {}", e.getKey(), ex.toString());
                continue;
            }
            if (!def.path.matches("[a-z0-9_./-]+") || BLOCKS.containsKey(def.path)) continue;
            AddonBlock.Spec spec = AddonBlock.Spec.of(def);
            ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, VillagerNews.id(def.path));
            AddonBlock block = Registry.register(BuiltInRegistries.BLOCK, key,
                    AddonBlock.create(spec, properties(key, spec, data.blockSounds())));
            if ("fairy_lights".equals(def.path)) block.behavior = new FairyLights();
            BLOCKS.put(def.path, block);
        }
    }

    private static BlockBehaviour.Properties properties(ResourceKey<Block> key, AddonBlock.Spec spec, JsonObject sounds) {
        JsonObject c = spec.def().components(Map.of());
        BlockBehaviour.Properties p = BlockBehaviour.Properties.of().setId(key);
        float seconds = 1;
        if (c.has("minecraft:destructible_by_mining")) {
            JsonElement m = c.get("minecraft:destructible_by_mining");
            if (m.isJsonObject() && m.getAsJsonObject().has("seconds_to_destroy")) {
                seconds = m.getAsJsonObject().get("seconds_to_destroy").getAsFloat();
            } else if (m.isJsonPrimitive() && !m.getAsBoolean()) {
                seconds = -1;
            }
        }
        float resistance = 1;
        if (c.has("minecraft:destructible_by_explosion") && c.get("minecraft:destructible_by_explosion").isJsonObject()) {
            JsonObject x = c.getAsJsonObject("minecraft:destructible_by_explosion");
            if (x.has("explosion_resistance")) resistance = x.get("explosion_resistance").getAsFloat() / 5;
        }
        // Java breaks a block by hand in 1.5x its hardness when no tool is needed.
        p.strength(seconds < 0 ? -1 : seconds / 1.5f, resistance);
        p.sound(sound(sounds.has(spec.def().id) ? sounds.get(spec.def().id).getAsString() : ""));
        p.lightLevel(state -> AddonBlock.light(spec, state));
        if (!fullCube(spec)) p.noOcclusion().isSuffocating((s, l, pos) -> false);
        if (c.has("minecraft:replaceable")) p.replaceable();
        JsonObject movable = c.getAsJsonObject("minecraft:movable");
        if (movable != null && movable.has("movement_type")) {
            switch (movable.get("movement_type").getAsString()) {
                case "popped" -> p.pushReaction(pushReaction("POPPED", "DESTROY"));
                case "immovable" -> p.pushReaction(pushReaction("IMMOVEABLE", "BLOCK"));
                default -> { }
            }
        }
        if (c.has("minecraft:flammable")) p.ignitedByLava();
        return p;
    }

    /** The enum constant under whichever name this game version uses. */
    private static PushReaction pushReaction(String... names) {
        for (String n : names) {
            try {
                return PushReaction.valueOf(n);
            } catch (IllegalArgumentException ignored) {
                // try the next name
            }
        }
        return PushReaction.values()[0];
    }

    /** Whether every state is drawn as a plain full cube, so it can hide its neighbors' faces. */
    private static boolean fullCube(AddonBlock.Spec spec) {
        for (Map<String, String> combo : spec.def().combinations()) {
            JsonObject c = spec.def().components(combo);
            JsonElement g = c.get("minecraft:geometry");
            String id = g == null ? "minecraft:geometry.full_block"
                    : g.isJsonObject() ? g.getAsJsonObject().get("identifier").getAsString() : g.getAsString();
            if (!"minecraft:geometry.full_block".equals(id)) return false;
        }
        return true;
    }

    //? if >=26.4 {
    private static net.minecraft.resources.ResourceKey<net.minecraft.world.level.block.sounds.BlockSoundSet> sound(String name) {
        return switch (name) {
            case "gcdpub", "cloth" -> BlockSoundSets.WOOL;
            case "lantern" -> BlockSoundSets.LANTERN;
            case "bone_block" -> BlockSoundSets.BONE_BLOCK;
            case "snow" -> BlockSoundSets.SNOW;
            case "grass" -> BlockSoundSets.GRASS;
            case "wood" -> BlockSoundSets.WOOD;
            case "glass" -> BlockSoundSets.GLASS;
            case "metal" -> BlockSoundSets.METAL;
            default -> BlockSoundSets.STONE;
        };
    }
    //?} else {
    /*private static SoundType sound(String name) {
        return switch (name) {
            case "gcdpub", "cloth" -> SoundType.WOOL;
            case "lantern" -> SoundType.LANTERN;
            case "bone_block" -> SoundType.BONE_BLOCK;
            case "snow" -> SoundType.SNOW;
            case "grass" -> SoundType.GRASS;
            case "wood" -> SoundType.WOOD;
            case "glass" -> SoundType.GLASS;
            case "metal" -> SoundType.METAL;
            default -> SoundType.STONE;
        };
    }
    *///?}
}

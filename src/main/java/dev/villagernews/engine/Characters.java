package dev.villagernews.engine;

import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.monster.Zoglin;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.entity.player.Player;

/** Who can talk, and the add-on's code name for each speaker ("character kind"). */
public final class Characters {
    private Characters() {}

    /** Java entity id path (under the mod namespace) to the add-on's character code. */
    private static final Map<String, String> CUSTOM = Map.ofEntries(
            Map.entry("ilvfra", "mywqes"),
            Map.entry("poztxf", "poztxf"),
            Map.entry("vwpagn", "vbcyvo"),
            Map.entry("xcrjxf", "hbgekt"),
            Map.entry("ghibss", "ghibss"),
            Map.entry("eeeppe", "eeeppe"),
            Map.entry("ulaaut", "ogqbdq"),
            Map.entry("sbhzfv", "sbhzfv"),
            Map.entry("mlkxjo", "mlkxjo"),
            Map.entry("xvahmf", "xvahmf"),
            Map.entry("nwwimu", "nwwimu"));

    /** Speakers allowed by default when a rule names none. */
    public static final Set<String> DEFAULT_SPEAKERS =
            Set.of("villager", "mywqes", "wandering_trader", "poztxf", "vbcyvo", "hbgekt", "eeeppe");

    public static String kind(Entity e) {
        if (e instanceof Villager) return "villager";
        if (e instanceof WanderingTrader) return "wandering_trader";
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        if ("villagernews".equals(key.getNamespace())) return CUSTOM.get(key.getPath());
        return null;
    }

    /** Characters that use the "special" line list (the elves); babies do too. */
    public static boolean isSpecial(String kind) {
        return "eeeppe".equals(kind);
    }

    public static boolean isBaby(Entity e) {
        return e instanceof LivingEntity le && le.isBaby();
    }

    public static boolean isVillager(Entity e) {
        return e instanceof Villager;
    }

    /** Bedrock "type family" checks for the families the rules use. */
    public static boolean hasFamily(Entity e, String family) {
        return switch (family) {
            case "brlgoc" -> {
                String k = kind(e);
                yield k != null && !"mlkxjo".equals(k);
            }
            case "monster" -> e instanceof Enemy;
            case "player" -> e instanceof Player;
            case "inanimate" -> !(e instanceof LivingEntity);
            case "mob" -> e instanceof Mob;
            case "animal" -> e instanceof Animal;
            case "villager", "npc" -> e instanceof Villager;
            case "zombie" -> e.getType().builtInRegistryHolder().is(EntityTypeTags.ZOMBIES);
            case "skeleton" -> e.getType().builtInRegistryHolder().is(EntityTypeTags.SKELETONS);
            case "undead" -> e.getType().builtInRegistryHolder().is(EntityTypeTags.UNDEAD);
            case "illager" -> e.getType().builtInRegistryHolder().is(EntityTypeTags.ILLAGER);
            case "arthropod" -> e.getType().builtInRegistryHolder().is(EntityTypeTags.ARTHROPOD);
            case "vex" -> e instanceof Vex;
            case "zoglin" -> e instanceof Zoglin;
            default -> false;
        };
    }

    public static String typeId(Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
    }
}

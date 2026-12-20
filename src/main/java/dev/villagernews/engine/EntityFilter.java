package dev.villagernews.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.addon.AddonData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Matches entities by type, add-on entity tag, family and scoreboard tag. */
public final class EntityFilter {
    private final Set<String> types;
    private final Set<String> typeFamilies = new HashSet<>();
    private final Set<String> excludeTypes = new HashSet<>();
    private final Set<String> families = new HashSet<>();
    private final Set<String> excludeFamilies = new HashSet<>();
    private final Set<String> scoreTags = new HashSet<>();

    private EntityFilter(JsonElement spec, AddonData data) {
        JsonObject o;
        if (spec.isJsonPrimitive()) {
            o = new JsonObject();
            var arr = new com.google.gson.JsonArray();
            arr.add(spec.getAsString());
            o.add("whnnqe", arr);
        } else {
            o = spec.getAsJsonObject();
        }
        if (o.has("whnnqe")) {
            AddonData.Resolved r = data.resolve("rvirvh", IdFilter.strings(o.get("whnnqe")));
            types = new HashSet<>();
            r.ids().forEach(i -> types.add(Ids.entity(i)));
            typeFamilies.addAll(r.nativeTags());
        } else {
            types = null;
        }
        AddonData.Resolved ex = data.resolve("rvirvh", IdFilter.strings(o.get("tdiusl")));
        ex.ids().forEach(i -> excludeTypes.add(Ids.entity(i)));
        excludeFamilies.addAll(ex.nativeTags());
        families.addAll(IdFilter.strings(o.get("families")));
        excludeFamilies.addAll(IdFilter.strings(o.get("nwuhrt")));
        scoreTags.addAll(IdFilter.strings(o.get("eoeqov")));
    }

    public static EntityFilter of(JsonElement spec, AddonData data) {
        if (spec == null || spec.isJsonNull()) return null;
        return new EntityFilter(spec, data);
    }

    /** The exact type ids this filter accepts, or null when it also checks other things. */
    public Set<String> plainTypes() {
        return types != null && typeFamilies.isEmpty() && families.isEmpty() && excludeTypes.isEmpty()
                && excludeFamilies.isEmpty() && scoreTags.isEmpty() ? types : null;
    }

    public boolean matches(Entity e) {
        if (e == null || e.isRemoved()) return false;
        String id = Characters.typeId(e);
        if (excludeTypes.contains(id)) return false;
        for (String f : excludeFamilies) if (Characters.hasFamily(e, f)) return false;
        if (types != null) {
            boolean ok = types.contains(id);
            if (!ok) for (String f : typeFamilies) if (Characters.hasFamily(e, f)) ok = true;
            if (!ok) return false;
        }
        for (String f : families) if (!Characters.hasFamily(e, f)) return false;
        for (String t : scoreTags) if (!e.entityTags().contains(t)) return false;
        return true;
    }

    /** Matching entities within {@code radius} of {@code pos}, closest first. */
    public List<Entity> query(ServerLevel level, Vec3 pos, double radius) {
        return nearby(level, pos, radius, this::matches);
    }

    public static List<Entity> nearby(ServerLevel level, Vec3 pos, double radius, java.util.function.Predicate<Entity> test) {
        List<Entity> out = new ArrayList<>();
        AABB box = new AABB(pos, pos).inflate(radius);
        double r2 = radius * radius;
        for (Entity e : level.getEntities((Entity) null, box, x -> !x.isRemoved() && x.position().distanceToSqr(pos) <= r2)) {
            if (test.test(e)) out.add(e);
        }
        out.sort(Comparator.comparingDouble(x -> x.position().distanceToSqr(pos)));
        return out;
    }
}

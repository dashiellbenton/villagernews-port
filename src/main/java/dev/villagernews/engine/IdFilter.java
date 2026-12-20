package dev.villagernews.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.addon.AddonData;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Matches blocks, items or biomes against a rule's id list: plain ids, add-on tags, the
 * game's own tags, and prefix/suffix/substring tests, minus an exclusion list.
 */
public final class IdFilter {
    private final Set<String> ids = new HashSet<>();
    private final Set<String> tags = new HashSet<>();
    private final Set<String> excludeIds = new HashSet<>();
    private final Set<String> excludeTags = new HashSet<>();
    private final String prefix;
    private final String suffix;
    private final String contains;

    public interface Subject {
        String id();

        boolean hasTag(String tag);
    }

    private IdFilter(JsonElement spec, String kind, AddonData data, Function<String, String> mapper) {
        JsonObject o;
        if (spec.isJsonPrimitive()) {
            o = new JsonObject();
            var arr = new com.google.gson.JsonArray();
            arr.add(spec.getAsString());
            o.add("pponmd", arr);
        } else {
            o = spec.getAsJsonObject();
        }
        AddonData.Resolved inc = data.resolve(kind, strings(o.get("pponmd")));
        AddonData.Resolved exc = data.resolve(kind, strings(o.get("qowgum")));
        inc.ids().forEach(i -> ids.add(mapper.apply(i)));
        tags.addAll(inc.nativeTags());
        exc.ids().forEach(i -> excludeIds.add(mapper.apply(i)));
        excludeTags.addAll(exc.nativeTags());
        prefix = str(o, "prefix");
        suffix = str(o, "qlhhnt");
        contains = str(o, "includes");
    }

    public static IdFilter of(JsonElement spec, String kind, AddonData data) {
        if (spec == null || spec.isJsonNull()) return null;
        Function<String, String> mapper = switch (kind) {
            case "block" -> Ids::block;
            case "item" -> Ids::item;
            default -> Ids::biome;
        };
        return new IdFilter(spec, kind, data, mapper);
    }

    /** True when this filter is a plain id set (no tags or patterns). */
    public Set<String> plainIds() {
        return tags.isEmpty() && prefix == null && suffix == null && contains == null ? ids : null;
    }

    public boolean matches(Subject s) {
        if (s == null) return false;
        String id = s.id();
        if (excludeIds.contains(id)) return false;
        for (String t : excludeTags) if (s.hasTag(t)) return false;
        if (ids.contains(id)) return true;
        String path = id.substring(id.indexOf(':') + 1);
        if (prefix != null && path.startsWith(prefix.replace("minecraft:", ""))) return true;
        if (suffix != null && path.endsWith(suffix)) return true;
        if (contains != null && path.contains(contains)) return true;
        for (String t : tags) if (s.hasTag(t)) return true;
        return false;
    }

    public Predicate<Subject> asPredicate() {
        return this::matches;
    }

    static List<String> strings(JsonElement e) {
        List<String> out = new ArrayList<>();
        if (e == null || e.isJsonNull()) return out;
        if (e.isJsonPrimitive()) {
            out.add(e.getAsString());
        } else {
            for (JsonElement x : e.getAsJsonArray()) out.add(x.getAsString());
        }
        return out;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsString() : null;
    }
}

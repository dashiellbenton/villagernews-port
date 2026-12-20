package dev.villagernews.speech;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The add-on's voice line table. Each line is {@code id<TAB>[variants]<TAB>optionIndex};
 * a variant is {@code [duration, weight, [subtitle cues], soundOverride?]}. Lines are parsed
 * on first use.
 */
public final class DialogTable {
    private static final String SOUND_PREFIX = "";
    private static final String ANIM_PREFIX = "animation.oreville_vn.villager_dialog.";
    private static final String SUB_PREFIX = "subtitles.oreville_vn:";

    private final Map<String, String> lines = new HashMap<>();
    private final List<JsonObject> options = new ArrayList<>();
    private final Map<String, DialogSet> cache = new ConcurrentHashMap<>();
    private final Map<String, DialogSet> registered = new ConcurrentHashMap<>();

    public DialogTable(String table, JsonArray optionStrings) {
        for (String line : table.split("\n")) {
            if (line.isEmpty()) continue;
            int tab = line.indexOf('\t');
            if (tab > 0) lines.put(line.substring(0, tab), line);
        }
        for (JsonElement el : optionStrings) {
            options.add(JsonParser.parseString(el.getAsString()).getAsJsonObject());
        }
    }

    public int size() {
        return lines.size();
    }

    public Iterable<String> ids() {
        return lines.keySet();
    }

    /** Lets code add sets that are not in the table (for example Wooly's bleats). */
    public void register(DialogSet set) {
        registered.put(set.id(), set);
    }

    public DialogSet get(String id) {
        DialogSet r = registered.get(id);
        if (r != null) return r;
        return cache.computeIfAbsent(id, this::load);
    }

    private DialogSet load(String id) {
        int hash = id.lastIndexOf('#');
        if (hash > 0) {
            try {
                int n = Integer.parseInt(id.substring(hash + 1));
                DialogSet base = get(id.substring(0, hash));
                if (base == null || n < 1 || n > base.variants().size()) return null;
                return new DialogSet(id, List.of(base.variants().get(n - 1)), base.globalAll(), base.globalSpecific(),
                        base.entityAll(), base.entitySpecific(), base.tags());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        String line = lines.get(id);
        if (line == null) return null;
        String[] parts = line.split("\t");
        JsonArray variants = JsonParser.parseString(parts[1]).getAsJsonArray();
        List<DialogSet.Variant> list = new ArrayList<>();
        for (int i = 0; i < variants.size(); i++) list.add(variant(id, variants.get(i).getAsJsonArray(), i));
        JsonObject opt = parts.length > 2 && !parts[2].isEmpty() ? options.get(Integer.parseInt(parts[2].trim())) : new JsonObject();
        JsonObject global = opt.getAsJsonObject("globalCooldown");
        JsonObject entity = opt.getAsJsonObject("entityCooldown");
        Map<String, DialogSet.TagCooldown> tags = new LinkedHashMap<>();
        JsonObject tagObj = opt.getAsJsonObject("tags");
        if (tagObj != null) {
            for (Map.Entry<String, JsonElement> t : tagObj.entrySet()) {
                JsonObject o = t.getValue().getAsJsonObject();
                tags.put(t.getKey(), new DialogSet.TagCooldown(num(o, "allEntities", 30), num(o, "specificEntity", 15)));
            }
        }
        return new DialogSet(id, List.copyOf(list),
                num(global, "allDialogs", 1), num(global, "specificDialog", 10),
                num(entity, "allDialogs", 10), num(entity, "specificDialog", 40),
                Map.copyOf(tags));
    }

    private static double num(JsonObject o, String key, double def) {
        return o != null && o.has(key) ? o.get(key).getAsDouble() : def;
    }

    private static DialogSet.Variant variant(String id, JsonArray v, int index) {
        int number = index + 1;
        double duration = v.get(0).getAsDouble();
        double weight = v.size() > 1 && !v.get(1).isJsonNull() ? v.get(1).getAsDouble() : 1.0;
        List<DialogSet.Cue> cues = new ArrayList<>();
        if (v.size() > 2 && v.get(2).isJsonArray()) {
            JsonArray subs = v.get(2).getAsJsonArray();
            for (int i = 0; i < subs.size(); i++) {
                JsonElement s = subs.get(i);
                if (s.isJsonArray()) {
                    JsonArray pair = s.getAsJsonArray();
                    if (pair.get(1).isJsonNull()) continue;
                    String key = pair.get(1).getAsString();
                    key = key.startsWith("=") ? key.substring(1) : SUB_PREFIX + id + "." + key;
                    cues.add(new DialogSet.Cue(pair.get(0).getAsDouble(), key));
                } else {
                    cues.add(new DialogSet.Cue(s.getAsDouble(), SUB_PREFIX + id + "." + number + "." + (i + 1)));
                }
            }
        }
        String sound;
        String anim;
        if (v.size() > 3 && v.get(3).isJsonArray()) {
            JsonArray o = v.get(3).getAsJsonArray();
            anim = o.get(0).getAsString();
            sound = stripNs(o.get(1).getAsString());
        } else {
            int n = v.size() > 3 && v.get(3).isJsonPrimitive() ? v.get(3).getAsInt() : number;
            String nn = n < 10 ? "0" + n : Integer.toString(n);
            anim = ANIM_PREFIX + id + "." + nn;
            sound = SOUND_PREFIX + id + "." + nn;
        }
        return new DialogSet.Variant(sound, anim, duration, weight, List.copyOf(cues));
    }

    private static String stripNs(String s) {
        int i = s.indexOf(':');
        return i < 0 ? s : s.substring(i + 1);
    }
}

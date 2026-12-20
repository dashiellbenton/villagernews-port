package dev.villagernews.addon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.villagernews.speech.DialogTable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** The server-side data imported from the add-on: rules, voice lines and tag lists. */
public final class AddonData {
    private final JsonArray rules;
    private final DialogTable dialogs;
    /** "kind|#oreville_vn:name" to raw values (may contain nested tag references). */
    private final Map<String, Set<String>> tags = new HashMap<>();
    private final JsonObject entities;
    private final JsonObject trades;
    private final JsonObject items;
    private final JsonObject catalog;
    private final JsonObject blocks;
    private final JsonObject blockSounds;
    private final JsonObject records;

    private AddonData(JsonObject root) {
        this.rules = root.getAsJsonArray("rules");
        this.dialogs = new DialogTable(root.get("dialogs").getAsString(), root.getAsJsonArray("dialogOptions"));
        for (JsonElement t : root.getAsJsonArray("tags")) {
            JsonArray pair = t.getAsJsonArray();
            String path = pair.get(0).getAsString();
            int slash = path.lastIndexOf('/');
            String kind = path.substring(0, slash);
            String name = path.substring(slash + 1).replace(".json", "");
            Set<String> values = new LinkedHashSet<>();
            JsonObject body = pair.get(1).getAsJsonObject();
            if (body.has("values")) for (JsonElement v : body.getAsJsonArray("values")) values.add(v.getAsString());
            tags.put(kind + "|#oreville_vn:" + name, values);
        }
        this.entities = obj(root, "entities");
        this.trades = obj(root, "trades");
        this.items = obj(root, "items");
        this.catalog = obj(root, "catalog");
        this.blocks = obj(root, "blocks");
        this.blockSounds = obj(root, "blockSounds");
        this.records = obj(root, "records");
    }

    private static JsonObject obj(JsonObject root, String key) {
        return root.has(key) ? root.getAsJsonObject(key) : new JsonObject();
    }

    public static AddonData load(Path file) throws IOException {
        return new AddonData(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
    }

    public JsonArray rules() {
        return rules;
    }

    public DialogTable dialogs() {
        return dialogs;
    }

    public JsonObject entities() {
        return entities;
    }

    public JsonObject trades() {
        return trades;
    }

    /** The add-on's creative inventory layout ({@code crafting_item_catalog.json}). */
    public JsonObject catalog() {
        return catalog;
    }

    public JsonObject items() {
        return items;
    }

    /** Bedrock block definitions by identifier. */
    public JsonObject blocks() {
        return blocks;
    }

    /** Music discs by item id: song length, comparator signal and the song's part sounds. */
    public JsonObject records() {
        return records;
    }

    /** Bedrock block sound names by identifier, from the resource pack's {@code blocks.json}. */
    public JsonObject blockSounds() {
        return blockSounds;
    }

    /**
     * Expands a list of ids and tag references for one kind ("block", "item", "rvirvh" for
     * entities, "pckdda/apzgds" for biomes). Add-on tags are inlined; other {@code #tags}
     * are returned separately to be checked against the game's own tags.
     */
    public Resolved resolve(String kind, Iterable<String> values) {
        Resolved r = new Resolved(new LinkedHashSet<>(), new LinkedHashSet<>());
        resolveInto(kind, values, r, 0);
        return r;
    }

    private void resolveInto(String kind, Iterable<String> values, Resolved r, int depth) {
        for (String v : values) {
            if (v.startsWith("#")) {
                Set<String> inner = tags.get(kind + "|" + v);
                if (inner != null && depth < 8) resolveInto(kind, inner, r, depth + 1);
                else r.nativeTags().add(v.substring(1));
            } else {
                r.ids().add(v);
            }
        }
    }

    public record Resolved(Set<String> ids, Set<String> nativeTags) {}
}

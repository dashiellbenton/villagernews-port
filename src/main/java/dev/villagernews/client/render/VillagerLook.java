package dev.villagernews.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.villagernews.VillagerNews;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;

/**
 * Texture lists and the animation setup the importer wrote for the villager renderer.
 * Read once, on first use, from the generated pack.
 */
final class VillagerLook {
    private VillagerLook() {}

    static List<Identifier> skin = List.of();
    static List<Identifier> babySkin = List.of();
    static List<Identifier> type = List.of();
    static List<Identifier> babyType = List.of();
    static List<Identifier> profession = List.of();
    static List<Identifier> level = List.of();

    static dev.villagernews.client.anim.AnimLibrary animations;
    private static boolean loaded;
    private static boolean available;

    /** True when the imported pack had the villager files. */
    static boolean available() {
        load();
        return available;
    }

    static Identifier pick(List<Identifier> list, int index) {
        if (list.isEmpty()) return null;
        Identifier id = list.get(Math.floorMod(index, list.size()));
        return id;
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Path assets = VillagerNews.importer().packDir().resolve("assets/" + VillagerNews.MOD_ID);
        try {
            Path lookFile = assets.resolve("villager_look.json");
            if (!Files.exists(lookFile)) return;
            JsonObject look = JsonParser.parseString(Files.readString(lookFile)).getAsJsonObject();
            skin = ids(look, "skin");
            babySkin = ids(look, "babySkin");
            type = ids(look, "type");
            babyType = ids(look, "babyType");
            profession = ids(look, "profession");
            level = ids(look, "level");
            Path anim = assets.resolve("villager_anim.json");
            if (Files.exists(anim)) {
                animations = new dev.villagernews.client.anim.AnimLibrary(
                        JsonParser.parseString(Files.readString(anim)).getAsJsonObject());
            }
            available = !skin.isEmpty() && animations != null;
        } catch (Exception ex) {
            VillagerNews.LOG.warn("Could not read villager look files", ex);
            available = false;
        }
    }

    private static List<Identifier> ids(JsonObject o, String key) {
        List<Identifier> out = new ArrayList<>();
        JsonArray arr = o.getAsJsonArray(key);
        if (arr == null) return out;
        for (JsonElement e : arr) {
            String s = e.getAsString();
            out.add(s.isEmpty() ? null : Identifier.parse(s));
        }
        return out;
    }
}

package dev.villagernews.addon;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Converts the add-on's resource pack into a Java resource pack under {@code generated/pack}. */
final class ResourcePackBuilder {
    private static final Logger LOG = LoggerFactory.getLogger("VillagerNews/Import");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String NS = AddonImporter.NS;

    private final ZipFile zip;
    private final Path out;
    private final String prefix;
    private final JsonObject data;

    ResourcePackBuilder(ZipFile zip, Path out, JsonObject data) {
        this.zip = zip;
        this.out = out;
        this.data = data;
        ZipEntry manifest = AddonImporter.findEntry(zip, "manifest.json");
        this.prefix = manifest.getName().substring(0, manifest.getName().length() - "manifest.json".length());
    }

    void build() throws IOException {
        Files.createDirectories(out);
        Files.writeString(out.resolve("pack.mcmeta"), """
            {"pack":{"description":"Villager News assets, converted from your own add-on copy","min_format":1,"max_format":9999}}
            """);
        Path assets = out.resolve("assets/" + NS);
        int sounds = 0;
        int textures = 0;
        JsonObject geometries = new JsonObject();
        JsonObject animations = new JsonObject();
        JsonObject clientEntities = new JsonObject();
        JsonObject attachables = new JsonObject();
        JsonObject renderControllers = new JsonObject();
        JsonObject animControllers = new JsonObject();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String name = e.getName();
            if (e.isDirectory() || !name.startsWith(prefix)) continue;
            String rel = name.substring(prefix.length());
            String lower = rel.toLowerCase(Locale.ROOT);
            try {
                if (lower.startsWith("sounds/") && lower.endsWith(".ogg")) {
                    AddonImporter.copy(zip, e, assets.resolve(lower));
                    sounds++;
                } else if (lower.startsWith("textures/") && lower.endsWith(".png")) {
                    AddonImporter.copy(zip, e, assets.resolve(lower));
                    textures++;
                } else if (lower.startsWith("textures/") && lower.endsWith(".tga")) {
                    byte[] png = TgaConverter.toPng(zip.getInputStream(e).readAllBytes());
                    Path target = assets.resolve(lower.substring(0, lower.length() - 4) + ".png");
                    Files.createDirectories(target.getParent());
                    Files.write(target, png);
                    textures++;
                } else if (lower.startsWith("models/") && lower.endsWith(".json")) {
                    collectGeometry(JsonParser.parseString(AddonImporter.read(zip, e)), geometries);
                } else if (lower.startsWith("animations/") && lower.endsWith(".json")) {
                    JsonObject anims = JsonParser.parseString(AddonImporter.read(zip, e)).getAsJsonObject()
                            .getAsJsonObject("animations");
                    if (anims != null) anims.entrySet().forEach(a -> animations.add(a.getKey(), a.getValue()));
                } else if (lower.startsWith("animation_controllers/") && lower.endsWith(".json")) {
                    JsonObject c = JsonParser.parseString(AddonImporter.read(zip, e)).getAsJsonObject()
                            .getAsJsonObject("animation_controllers");
                    if (c != null) c.entrySet().forEach(a -> animControllers.add(a.getKey(), a.getValue()));
                } else if (lower.startsWith("entity/") && lower.endsWith(".json")) {
                    JsonObject o = JsonParser.parseString(AddonImporter.read(zip, e)).getAsJsonObject()
                            .getAsJsonObject("minecraft:client_entity");
                    if (o != null) clientEntities.add(o.getAsJsonObject("description").get("identifier").getAsString(), o);
                } else if (lower.startsWith("attachables/") && lower.endsWith(".json")) {
                    JsonObject o = JsonParser.parseString(AddonImporter.read(zip, e)).getAsJsonObject()
                            .getAsJsonObject("minecraft:attachable");
                    if (o != null) attachables.add(o.getAsJsonObject("description").get("identifier").getAsString(), o);
                } else if (lower.startsWith("render_controllers/") && lower.endsWith(".json")) {
                    JsonObject o = JsonParser.parseString(AddonImporter.read(zip, e)).getAsJsonObject()
                            .getAsJsonObject("render_controllers");
                    if (o != null) o.entrySet().forEach(r -> renderControllers.add(r.getKey(), r.getValue()));
                }
            } catch (RuntimeException ex) {
                LOG.warn("Skipping {}: {}", rel, ex.toString());
            }
        }
        writeSounds(assets);
        writeLang(assets);
        // Staged next to the pack, not inside it: GeckoLib loads every file under
        // assets/*/geckolib, and these are only needed once the villager renderer uses them.
        Path staging = out.getParent().resolve("geckolib");
        writeGeometry(staging, geometries);
        writeAnimations(staging, animations);
        writeItems(assets);
        int blockModels = 0;
        if (data.has("blocks")) {
            blockModels = new BlockModelWriter(assets, geometries, readJson("textures/terrain_texture.json"),
                    readJson("textures/flipbook_textures.json")).write(data.getAsJsonObject("blocks"));
        }
        writeVillager(assets, geometries, clientEntities, renderControllers);
        writeAnimSetup(assets, "villager", clientEntities.getAsJsonObject("oreville_vn:villager"), animations, animControllers);
        JsonObject meta = new JsonObject();
        meta.add("clientEntities", clientEntities);
        meta.add("attachables", attachables);
        meta.add("renderControllers", renderControllers);
        meta.add("itemTextures", readJson("textures/item_texture.json"));
        meta.add("terrainTextures", readJson("textures/terrain_texture.json"));
        meta.add("blocks", readJson("blocks.json"));
        Files.writeString(assets.resolve("addon_client.json"), GSON.toJson(meta), StandardCharsets.UTF_8);
        LOG.info("Converted {} sounds, {} textures, {} models, {} animations, {} block models", sounds, textures,
                geometries.size(), animations.size(), blockModels);
    }

    /**
     * Gives every add-on item icon a Java item model. Icons are copied under
     * {@code textures/item/}, which the item atlas picks up on its own.
     */
    private void writeItems(Path assets) throws IOException {
        JsonElement root = readJson("textures/item_texture.json");
        if (!root.isJsonObject() || !root.getAsJsonObject().has("texture_data")) return;
        JsonObject icons = root.getAsJsonObject().getAsJsonObject("texture_data");
        // Each item names its icon in minecraft:icon; that key is often not the item's own id.
        Map<String, String> iconOf = new java.util.LinkedHashMap<>();
        JsonObject items = data.has("items") ? data.getAsJsonObject("items") : new JsonObject();
        for (Map.Entry<String, JsonElement> e : items.entrySet()) {
            String id = AddonImporter.stripNs(e.getKey());
            JsonObject c = e.getValue().getAsJsonObject().getAsJsonObject("components");
            JsonElement icon = c == null ? null : c.get("minecraft:icon");
            String key = null;
            if (icon != null && icon.isJsonPrimitive()) key = icon.getAsString();
            else if (icon != null && icon.isJsonObject() && icon.getAsJsonObject().has("textures")) {
                key = icon.getAsJsonObject().getAsJsonObject("textures").get("default").getAsString();
            } else if (icon != null && icon.isJsonObject() && icon.getAsJsonObject().has("texture")) {
                key = icon.getAsJsonObject().get("texture").getAsString();
            }
            if (key != null) iconOf.put(id, key);
        }
        for (String key : icons.keySet()) {
            if (!key.startsWith("oreville_vn.")) continue;
            String id = key.substring("oreville_vn.".length()).toLowerCase(Locale.ROOT);
            iconOf.putIfAbsent(id, key);
        }
        for (Map.Entry<String, String> e : iconOf.entrySet()) {
            String id = e.getKey();
            if (!id.matches("[a-z0-9_]+") || !icons.has(e.getValue())) continue;
            JsonElement tex = icons.getAsJsonObject(e.getValue()).get("textures");
            String path = tex.isJsonArray() ? tex.getAsJsonArray().get(0).getAsString() : tex.getAsString();
            Path src = assets.resolve(path.toLowerCase(Locale.ROOT) + ".png");
            if (!Files.exists(src)) continue;
            Path dst = assets.resolve("textures/item/" + id + ".png");
            Files.createDirectories(dst.getParent());
            Files.copy(src, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Path model = assets.resolve("models/item/" + id + ".json");
            Files.createDirectories(model.getParent());
            Files.writeString(model, "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\""
                    + NS + ":item/" + id + "\"}}", StandardCharsets.UTF_8);
            Path def = assets.resolve("items/" + id + ".json");
            Files.createDirectories(def.getParent());
            Files.writeString(def, "{\"model\":{\"type\":\"minecraft:model\",\"model\":\""
                    + NS + ":item/" + id + "\"}}", StandardCharsets.UTF_8);
        }
    }

    /**
     * Writes what the villager renderer needs: the adult and baby models (as GeckoLib files),
     * a placeholder animation file, and {@code villager_look.json}, which lists the texture
     * for each skin, biome type, profession and level, read from the add-on's render controllers.
     */
    private static void writeVillager(Path assets, JsonObject geometries, JsonObject clientEntities,
                                      JsonObject controllers) throws IOException {
        JsonObject entity = clientEntities.getAsJsonObject("oreville_vn:villager");
        if (entity == null) return;
        JsonObject desc = entity.getAsJsonObject("description");
        JsonObject geo = desc.getAsJsonObject("geometry");
        JsonObject tex = desc.getAsJsonObject("textures");
        Path models = assets.resolve("geckolib/models/entity");
        Files.createDirectories(models);
        String[][] variants = {{"villager", "default"}, {"villager_baby", "kxollf"}};
        for (String[] v : variants) {
            JsonElement g = geometries.get(geo.get(v[1]).getAsString());
            if (g == null) continue;
            JsonObject copy = g.deepCopy().getAsJsonObject();
            fixCubes(copy);
            JsonObject file = new JsonObject();
            file.addProperty("format_version", "1.12.0");
            JsonArray arr = new JsonArray();
            arr.add(copy);
            file.add("minecraft:geometry", arr);
            Files.writeString(models.resolve(v[0] + ".geo.json"), GSON.toJson(file), StandardCharsets.UTF_8);
        }
        Path anims = assets.resolve("geckolib/animations/entity");
        Files.createDirectories(anims);
        Files.writeString(anims.resolve("villager.animation.json"),
                "{\"format_version\":\"1.8.0\",\"animations\":{\"animation.villagernews.villager.idle\":{\"loop\":true,\"bones\":{}}}}",
                StandardCharsets.UTF_8);

        JsonObject look = new JsonObject();
        look.add("skin", textureArray(controllers, "controller.render.oreville_vn.ghrwyb", "Array.akvyuz", tex));
        look.add("babySkin", textureArray(controllers, "controller.render.oreville_vn.ghrwyb", "Array.iwnjgl", tex));
        look.add("type", textureArray(controllers, "controller.render.oreville_vn.eprcto", "Array.ynqvgw", tex));
        look.add("babyType", textureArray(controllers, "controller.render.oreville_vn.eprcto", "Array.jqmqwf", tex));
        look.add("profession", textureArray(controllers, "controller.render.oreville_vn.eprcto", "Array.sxbcqn", tex));
        look.add("level", textureArray(controllers, "controller.render.oreville_vn.level", "Array.levels", tex));
        Files.writeString(assets.resolve("villager_look.json"), GSON.toJson(look), StandardCharsets.UTF_8);
    }

    private static JsonArray textureArray(JsonObject controllers, String controller, String array, JsonObject textures) {
        JsonArray out = new JsonArray();
        JsonObject rc = controllers.getAsJsonObject(controller);
        if (rc == null || !rc.has("arrays") || !rc.getAsJsonObject("arrays").has("textures")) return out;
        JsonArray src = rc.getAsJsonObject("arrays").getAsJsonObject("textures").getAsJsonArray(array);
        if (src == null) return out;
        for (JsonElement e : src) {
            JsonElement path = textures.get(e.getAsString().replace("Texture.", ""));
            out.add(path == null ? "" : NS + ":" + path.getAsString().toLowerCase(Locale.ROOT) + ".png");
        }
        return out;
    }

    /** GeckoLib needs a UV on every cube; Bedrock lets a cube leave it out. */
    private static void fixCubes(JsonObject geometry) {
        JsonArray bones = geometry.getAsJsonArray("bones");
        if (bones == null) return;
        for (JsonElement b : bones) {
            JsonArray cubes = b.getAsJsonObject().getAsJsonArray("cubes");
            if (cubes == null) continue;
            for (JsonElement c : cubes) {
                JsonObject cube = c.getAsJsonObject();
                if (!cube.has("uv")) {
                    JsonArray uv = new JsonArray();
                    uv.add(0);
                    uv.add(0);
                    cube.add("uv", uv);
                }
            }
        }
    }

    /**
     * Writes {@code <name>_anim.json}: a client entity's scripts and animation map, the
     * animations and controllers it can reach, and every dialog animation (played by name
     * when a voice line starts).
     */
    private static void writeAnimSetup(Path assets, String name, JsonObject entity, JsonObject animations,
                                       JsonObject controllers) throws IOException {
        if (entity == null) return;
        JsonObject desc = entity.getAsJsonObject("description");
        JsonObject map = desc.has("animations") ? desc.getAsJsonObject("animations") : new JsonObject();
        JsonObject anims = new JsonObject();
        JsonObject ctrls = new JsonObject();
        for (Map.Entry<String, JsonElement> e : map.entrySet()) {
            String full = e.getValue().getAsString();
            if (animations.has(full)) anims.add(full, animations.get(full));
            else if (controllers.has(full)) ctrls.add(full, controllers.get(full));
        }
        JsonObject oneShots = new JsonObject();
        for (Map.Entry<String, JsonElement> a : animations.entrySet()) {
            if (a.getKey().startsWith("animation.oreville_vn.villager_dialog.")
                    || a.getKey().startsWith("animation.oreville_vn.dqgnzc")
                    || a.getKey().equals("animation.oreville_vn.xepxjq")) oneShots.add(a.getKey(), a.getValue());
        }
        JsonObject out = new JsonObject();
        out.add("scripts", desc.has("scripts") ? desc.get("scripts") : new JsonObject());
        out.add("animations", map);
        out.add("anims", anims);
        out.add("controllers", ctrls);
        out.add("oneShots", oneShots);
        Files.writeString(assets.resolve(name + "_anim.json"), GSON.toJson(out), StandardCharsets.UTF_8);
    }

    private JsonElement readJson(String rel) throws IOException {
        ZipEntry e = zip.getEntry(prefix + rel);
        return e == null ? new JsonObject() : JsonParser.parseString(AddonImporter.read(zip, e));
    }

    private void writeSounds(Path assets) throws IOException {
        ZipEntry defs = zip.getEntry(prefix + "sounds/sound_definitions.json");
        if (defs == null) return;
        JsonObject src = JsonParser.parseString(AddonImporter.read(zip, defs)).getAsJsonObject()
                .getAsJsonObject("sound_definitions");
        JsonObject dst = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : src.entrySet()) {
            JsonObject def = entry.getValue().getAsJsonObject();
            JsonObject event = new JsonObject();
            JsonArray list = new JsonArray();
            int range = def.has("max_distance") ? Math.max(1, Math.round(def.get("max_distance").getAsFloat())) : 16;
            for (JsonElement s : def.getAsJsonArray("sounds")) {
                JsonObject so = new JsonObject();
                String file;
                if (s.isJsonPrimitive()) {
                    file = s.getAsString();
                } else {
                    JsonObject in = s.getAsJsonObject();
                    file = in.get("name").getAsString();
                    if (in.has("volume")) so.addProperty("volume", Math.min(1.0f, in.get("volume").getAsFloat()));
                    if (in.has("pitch")) so.addProperty("pitch", in.get("pitch").getAsFloat());
                    if (in.has("weight")) so.addProperty("weight", Math.max(1, in.get("weight").getAsInt()));
                    if (in.has("stream") && in.get("stream").getAsBoolean()) so.addProperty("stream", true);
                }
                file = file.toLowerCase(Locale.ROOT);
                if (file.endsWith(".ogg")) file = file.substring(0, file.length() - 4);
                if (!file.startsWith("sounds/")) continue; // vanilla Bedrock sound, no Java file
                so.addProperty("name", NS + ":" + file.substring("sounds/".length()));
                so.addProperty("attenuation_distance", range);
                // Song parts start together and must stay in step: load them up front so none
                // starts late while it decodes.
                boolean song = entry.getKey().contains(":choir_")
                        || (def.has("category") && def.get("category").getAsString().equals("record"));
                if (song) so.addProperty("preload", true);
                list.add(so);
            }
            if (list.isEmpty()) continue;
            event.add("sounds", list);
            if (def.has("subtitle")) event.addProperty("subtitle", def.get("subtitle").getAsString());
            dst.add(AddonImporter.stripNs(entry.getKey()), event);
        }
        Files.createDirectories(assets);
        Files.writeString(assets.resolve("sounds.json"), GSON.toJson(dst), StandardCharsets.UTF_8);
    }

    private void writeLang(Path assets) throws IOException {
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            if (!n.startsWith(prefix + "texts/") || !n.endsWith(".lang")) continue;
            String locale = n.substring(n.lastIndexOf('/') + 1, n.length() - 5).toLowerCase(Locale.ROOT);
            JsonObject json = new JsonObject();
            Map<String, String> lang = AddonImporter.parseLang(AddonImporter.read(zip, e));
            for (Map.Entry<String, String> kv : lang.entrySet()) {
                json.addProperty(kv.getKey(), kv.getValue());
                // Java item names: item.oreville_vn:<id>.name becomes item.villagernews.<id>,
                // keeping only the first line (Bedrock packs usage hints after ~LINEBREAK~).
                String k = kv.getKey();
                if (k.startsWith("item.oreville_vn:") && k.endsWith(".name")) {
                    String id = k.substring("item.oreville_vn:".length(), k.length() - ".name".length());
                    json.addProperty("item." + NS + "." + id.toLowerCase(Locale.ROOT), kv.getValue().split("~LINEBREAK~")[0]);
                    json.addProperty("block." + NS + "." + id.toLowerCase(Locale.ROOT), kv.getValue().split("~LINEBREAK~")[0]);
                } else if (k.startsWith("tile.oreville_vn:") && k.endsWith(".tooltip")) {
                    // Music discs only have a track tooltip; Bedrock names them "Music Disc".
                    String id = k.substring("tile.oreville_vn:".length(), k.length() - ".tooltip".length());
                    String key = "item." + NS + "." + id.toLowerCase(Locale.ROOT);
                    if (!lang.containsKey("item.oreville_vn:" + id + ".name")) json.addProperty(key, "Music Disc");
                    json.addProperty(key + ".desc", kv.getValue());
                }
            }
            Path target = assets.resolve("lang/" + locale + ".json");
            Files.createDirectories(target.getParent());
            Files.writeString(target, GSON.toJson(json), StandardCharsets.UTF_8);
        }
    }

    private static void collectGeometry(JsonElement root, JsonObject into) {
        JsonObject obj = root.getAsJsonObject();
        JsonArray list = obj.getAsJsonArray("minecraft:geometry");
        if (list == null) return;
        for (JsonElement g : list) {
            String id = g.getAsJsonObject().getAsJsonObject("description").get("identifier").getAsString();
            into.add(id, g);
        }
    }

    /** GeckoLib reads one geometry per file, so each Bedrock geometry gets its own file. */
    private static void writeGeometry(Path staging, JsonObject geometries) throws IOException {
        Path dir = staging.resolve("models");
        Files.createDirectories(dir);
        for (Map.Entry<String, JsonElement> g : geometries.entrySet()) {
            JsonObject file = new JsonObject();
            file.addProperty("format_version", "1.12.0");
            JsonArray arr = new JsonArray();
            arr.add(g.getValue());
            file.add("minecraft:geometry", arr);
            Files.writeString(dir.resolve(geometryFile(g.getKey()) + ".geo.json"), GSON.toJson(file), StandardCharsets.UTF_8);
        }
    }

    /** Animations are grouped by name prefix, so a model only loads the files it uses. */
    private static void writeAnimations(Path staging, JsonObject animations) throws IOException {
        Path dir = staging.resolve("animations");
        Files.createDirectories(dir);
        Map<String, JsonObject> files = new java.util.HashMap<>();
        for (Map.Entry<String, JsonElement> a : animations.entrySet()) {
            String file = animationFile(a.getKey());
            files.computeIfAbsent(file, k -> new JsonObject()).add(a.getKey(), a.getValue());
        }
        for (Map.Entry<String, JsonObject> f : files.entrySet()) {
            JsonObject root = new JsonObject();
            root.addProperty("format_version", "1.8.0");
            root.add("animations", f.getValue());
            Files.writeString(dir.resolve(f.getKey() + ".animation.json"), GSON.toJson(root), StandardCharsets.UTF_8);
        }
    }

    public static String geometryFile(String identifier) {
        return identifier.toLowerCase(Locale.ROOT).replace("geometry.", "").replaceAll("[^a-z0-9_.-]", "_");
    }

    /** Dialog mouth animations go to one file per speaker table; everything else to "main". */
    public static String animationFile(String name) {
        String prefix = "animation.oreville_vn.villager_dialog.";
        if (name.startsWith(prefix)) return "dialog";
        return "main";
    }
}

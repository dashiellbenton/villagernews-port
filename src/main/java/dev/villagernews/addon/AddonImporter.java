package dev.villagernews.addon;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns the player's own copy of the add-on into the files the mod runs on:
 * <ul>
 *   <li>{@code generated/data/addon_data.json}: reaction rules, voice line table and tags,
 *   read by the server side;</li>
 *   <li>{@code generated/pack}: a resource pack with the voice lines, subtitles, textures,
 *   models and animations, used by the client.</li>
 * </ul>
 * The jar itself carries none of the add-on's content.
 */
public final class AddonImporter {
    /** Bump when the generated layout changes, so existing imports are redone. */
    private static final int IMPORT_VERSION = 11;
    private static final Logger LOG = LoggerFactory.getLogger("VillagerNews/Import");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    public static final String NS = "villagernews";

    private final Path root;
    private final boolean client;

    public AddonImporter(Path root, boolean client) {
        this.root = root;
        this.client = client;
    }

    public Path root() {
        return root;
    }

    public Path dataFile() {
        return root.resolve("generated/data/addon_data.json");
    }

    public Path packDir() {
        return root.resolve("generated/pack");
    }

    /** Finds the add-on file the player dropped into the mod's folder. */
    public Path findAddon() throws IOException {
        Files.createDirectories(root);
        Path readme = root.resolve("README.txt");
        if (!Files.exists(readme)) {
            Files.writeString(readme, """
                Villager News (Java Port)
                =========================
                Put your own copy of VillagerNews.mcaddon in this folder, then restart the game.
                The mod reads its voice lines, subtitles, textures and reaction rules from it
                and stores the converted files under generated/. Nothing is downloaded.
                """);
        }
        Path found;
        try (Stream<Path> files = Files.list(root)) {
            found = files.filter(p -> {
                        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return n.endsWith(".mcaddon") || n.endsWith(".zip");
                    })
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified()))
                    .orElse(null);
        }
        return found != null ? found : unpackBundled();
    }

    /**
     * A personal build can carry the player's own add-on inside the jar (see the bundledJar
     * Gradle task); it is copied out to the mod's folder on first launch. Release jars have none.
     */
    private Path unpackBundled() throws IOException {
        try (java.io.InputStream in = AddonImporter.class.getResourceAsStream("/" + BUNDLED)) {
            if (in == null) return null;
            Path out = root.resolve("VillagerNews.mcaddon");
            Files.copy(in, out);
            LOG.info("Unpacked the add-on bundled in the mod jar to {}", out);
            return out;
        }
    }

    private static final String BUNDLED = "villagernews_bundled/VillagerNews.mcaddon";

    /**
     * Imports the add-on when it changed since the last run.
     *
     * @return false when no add-on file is present
     */
    public boolean importIfNeeded() throws IOException {
        Path addon = findAddon();
        if (addon == null) {
            LOG.warn("No VillagerNews.mcaddon found in {}. Villager News stays inactive until one is added.", root);
            return Files.exists(dataFile());
        }
        String base = IMPORT_VERSION + "|" + addon.getFileName() + "|" + Files.size(addon) + "|"
                + Files.getLastModifiedTime(addon).toMillis() + "|";
        String stamp = base + (client ? "client" : "server");
        Path stampFile = root.resolve("generated/stamp.txt");
        if (Files.exists(stampFile) && Files.exists(dataFile())) {
            String old = Files.readString(stampFile);
            // A client import also covers the server (same folder in single player).
            if (old.equals(stamp) || (!client && old.equals(base + "client"))) return true;
        }
        long t0 = System.currentTimeMillis();
        LOG.info("Importing {} ...", addon.getFileName());
        Path generated = root.resolve("generated");
        deleteTree(generated);
        Path tmp = generated.resolve("tmp");
        Files.createDirectories(tmp);
        List<Path> packs = unpackOuter(addon, tmp);
        Path bp = null;
        Path rp = null;
        for (Path pack : packs) {
            try (ZipFile zip = new ZipFile(pack.toFile())) {
                String type = packType(zip);
                if ("data".equals(type) || "script".equals(type)) bp = pack;
                else if ("resources".equals(type)) rp = pack;
            }
        }
        if (bp == null) throw new IOException("The add-on has no behavior pack");
        JsonObject data;
        try (ZipFile zip = new ZipFile(bp.toFile())) {
            data = importBehaviorPack(zip);
        }
        if (rp != null) {
            try (ZipFile zip = new ZipFile(rp.toFile())) {
                writeCaptions(zip);
                data.add("blockSounds", blockSounds(zip));
            }
        }
        Path dataOut = dataFile();
        Files.createDirectories(dataOut.getParent());
        Files.writeString(dataOut, GSON.toJson(data), StandardCharsets.UTF_8);
        if (client) {
            if (rp == null) throw new IOException("The add-on has no resource pack");
            try (ZipFile zip = new ZipFile(rp.toFile())) {
                new ResourcePackBuilder(zip, packDir(), data).build();
            }
        }
        deleteTree(tmp);
        Files.writeString(stampFile, stamp);
        LOG.info("Imported Villager News add-on in {} ms", System.currentTimeMillis() - t0);
        return true;
    }

    public Path captionsFile() {
        return root.resolve("generated/data/captions.json");
    }

    /** English subtitle text, so the server can look lines up by what they say. */
    private void writeCaptions(ZipFile zip) throws IOException {
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (!e.getName().toLowerCase(Locale.ROOT).endsWith("texts/en_us.lang")) continue;
            JsonObject out = new JsonObject();
            for (Map.Entry<String, String> kv : parseLang(read(zip, e)).entrySet()) {
                if (kv.getKey().startsWith("subtitles.")) out.addProperty(kv.getKey(), kv.getValue());
            }
            Files.createDirectories(captionsFile().getParent());
            Files.writeString(captionsFile(), GSON.toJson(out), StandardCharsets.UTF_8);
            return;
        }
    }

    /** Block sound names from the resource pack's {@code blocks.json}; the server plays them too. */
    private static JsonObject blockSounds(ZipFile zip) throws IOException {
        JsonObject out = new JsonObject();
        ZipEntry e = findEntry(zip, "blocks.json");
        if (e == null) return out;
        for (Map.Entry<String, JsonElement> b : JsonParser.parseString(read(zip, e)).getAsJsonObject().entrySet()) {
            if (b.getValue().isJsonObject() && b.getValue().getAsJsonObject().has("sound")) {
                out.add(b.getKey(), b.getValue().getAsJsonObject().get("sound"));
            }
        }
        return out;
    }

    /** An .mcaddon is a zip of .mcpack zips; a plain zip of pack folders also works. */
    private static List<Path> unpackOuter(Path addon, Path tmp) throws IOException {
        List<Path> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(addon.toFile())) {
            boolean nested = false;
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName().toLowerCase(Locale.ROOT);
                if (!e.isDirectory() && (n.endsWith(".mcpack") || n.endsWith(".zip"))) {
                    nested = true;
                    Path target = tmp.resolve("pack" + out.size() + ".zip");
                    try (InputStream in = zip.getInputStream(e)) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    out.add(target);
                }
            }
            if (!nested) out.add(addon);
        }
        return out;
    }

    private static String packType(ZipFile zip) throws IOException {
        ZipEntry manifest = findEntry(zip, "manifest.json");
        if (manifest == null) return "";
        JsonObject json = JsonParser.parseString(read(zip, manifest)).getAsJsonObject();
        for (JsonElement m : json.getAsJsonArray("modules")) {
            String type = m.getAsJsonObject().get("type").getAsString();
            if (!"script".equals(type)) return type;
        }
        return "script";
    }

    private JsonObject importBehaviorPack(ZipFile zip) throws IOException {
        ZipEntry manifest = findEntry(zip, "manifest.json");
        String prefix = manifest.getName().substring(0, manifest.getName().length() - "manifest.json".length());
        JsonObject json = JsonParser.parseString(read(zip, manifest)).getAsJsonObject();
        String entry = null;
        for (JsonElement m : json.getAsJsonArray("modules")) {
            JsonObject mod = m.getAsJsonObject();
            if ("script".equals(mod.get("type").getAsString())) entry = mod.get("entry").getAsString();
        }
        if (entry == null) throw new IOException("The behavior pack has no script module");
        String js = read(zip, zip.getEntry(prefix + entry));
        JsonObject data = ScriptExtractor.extract(js);
        data.addProperty("version", json.getAsJsonObject("header").get("version").toString());

        // Server-side durations let the server time lines without the client.
        ZipEntry soundDefs = zip.getEntry(prefix + "sounds/sound_definitions.json");
        if (soundDefs != null) {
            JsonObject sd = JsonParser.parseString(read(zip, soundDefs)).getAsJsonObject();
            JsonObject durations = new JsonObject();
            JsonArray list = sd.getAsJsonArray("minecraft:server_sound_definitions");
            if (list != null) {
                for (JsonElement el : list) {
                    JsonObject o = el.getAsJsonObject();
                    JsonObject info = o.getAsJsonObject("duration_info");
                    if (info != null && info.has("seconds")) {
                        durations.addProperty(stripNs(o.get("sound_event_name").getAsString()), info.get("seconds").getAsDouble());
                    }
                }
            }
            data.add("soundDurations", durations);
        }
        // Bedrock entity definitions: kept for trading tables and character data.
        JsonObject entities = new JsonObject();
        JsonObject trades = new JsonObject();
        JsonObject items = new JsonObject();
        JsonObject blocks = new JsonObject();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            if (e.isDirectory() || !n.startsWith(prefix) || !n.endsWith(".json")) continue;
            String rel = n.substring(prefix.length());
            try {
                if (rel.startsWith("entities/")) {
                    JsonObject o = JsonParser.parseString(read(zip, e)).getAsJsonObject().getAsJsonObject("minecraft:entity");
                    if (o != null) entities.add(o.getAsJsonObject("description").get("identifier").getAsString(), o);
                } else if (rel.startsWith("item_catalog/")) {
                    data.add("catalog", JsonParser.parseString(read(zip, e)));
                } else if (rel.startsWith("trading/")) {
                    trades.add(rel, JsonParser.parseString(read(zip, e)));
                } else if (rel.startsWith("items/")) {
                    JsonObject o = JsonParser.parseString(read(zip, e)).getAsJsonObject().getAsJsonObject("minecraft:item");
                    if (o != null) items.add(o.getAsJsonObject("description").get("identifier").getAsString(), o);
                } else if (rel.startsWith("blocks/")) {
                    JsonObject o = JsonParser.parseString(read(zip, e)).getAsJsonObject().getAsJsonObject("minecraft:block");
                    if (o != null) blocks.add(o.getAsJsonObject("description").get("identifier").getAsString(), o);
                }
            } catch (RuntimeException ex) {
                LOG.debug("Skipping unreadable {}: {}", rel, ex.toString());
            }
        }
        data.add("entities", entities);
        data.add("trades", trades);
        data.add("items", items);
        data.add("blocks", blocks);
        data.add("records", records(js, items, data.getAsJsonObject("soundDurations")));
        writeDataPack(data.getAsJsonObject("records"));
        return data;
    }

    public Path dataPackDir() {
        return root.resolve("generated/datapack");
    }

    /**
     * Music discs. A Bedrock disc has no sound of its own: the add-on's script plays a song
     * split into parts (instruments, bass, vocals). Each disc lists the song length and the
     * first take of every part, from the script's song table and the server sound list.
     */
    private static JsonObject records(String js, JsonObject items, JsonObject durations) {
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> e : items.entrySet()) {
            JsonObject c = e.getValue().getAsJsonObject().getAsJsonObject("components");
            if (c == null || !c.has("minecraft:record")) continue;
            JsonObject rec = c.getAsJsonObject("minecraft:record");
            String id = stripNs(e.getKey());
            // The song table is a JSON.parse('[["<song>.json",{...,"zxrsql":"<disc>",...}],...]') literal.
            JsonObject song = null;
            String songName = null;
            int at = js.indexOf("\"zxrsql\":\"" + e.getKey() + "\"");
            int parse = at < 0 ? -1 : js.lastIndexOf("JSON.parse(", at);
            if (parse >= 0) {
                try {
                    JsonArray table = JsonParser.parseString(JsLiteralParser.readString(js, literalStart(js, parse + "JSON.parse(".length()))).getAsJsonArray();
                    for (JsonElement entry : table) {
                        JsonArray pair = entry.getAsJsonArray();
                        JsonObject o = pair.get(1).getAsJsonObject();
                        if (o.has("zxrsql") && e.getKey().equals(o.get("zxrsql").getAsString())) {
                            song = o;
                            songName = pair.get(0).getAsString().replace(".json", "");
                        }
                    }
                } catch (RuntimeException ex) {
                    LOG.warn("Could not read the song for {}: {}", e.getKey(), ex.toString());
                }
            }
            JsonArray stems = new JsonArray();
            if (songName != null && durations != null) {
                List<String> names = new ArrayList<>(durations.keySet());
                java.util.Collections.sort(names);
                for (String n : names) if (n.startsWith("choir_" + songName + "_") && n.endsWith("_1.01")) stems.add(n);
            }
            JsonObject r = new JsonObject();
            r.addProperty("duration", rec.has("duration") ? rec.get("duration").getAsDouble() : 60);
            r.addProperty("comparator", rec.has("comparator_signal") ? rec.get("comparator_signal").getAsInt() : 1);
            r.add("stems", stems);
            if (song != null) r.add("song", song);
            out.add(id, r);
        }
        return out;
    }

    /** A data pack with a Java jukebox song per disc, offered to the server as a required pack. */
    private void writeDataPack(JsonObject records) throws IOException {
        Path dir = dataPackDir();
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pack.mcmeta"), """
            {"pack":{"description":"Villager News data, converted from your own add-on copy","min_format":1,"max_format":9999}}
            """);
        for (Map.Entry<String, JsonElement> e : records.entrySet()) {
            JsonObject r = e.getValue().getAsJsonObject();
            // The jukebox plays the song's backing track; villagers sing the parts on top.
            JsonObject songData = r.has("song") ? r.getAsJsonObject("song") : null;
            String main = songData != null && songData.has("ldgnbj") ? stripNs(songData.get("ldgnbj").getAsString()) : null;
            if (main == null) {
                JsonArray stems = r.getAsJsonArray("stems");
                if (stems.isEmpty()) continue;
                main = stems.get(0).getAsString();
            }
            JsonObject song = new JsonObject();
            JsonObject sound = new JsonObject();
            sound.addProperty("sound_id", NS + ":" + main);
            song.add("sound_event", sound);
            JsonObject desc = new JsonObject();
            desc.addProperty("translate", "item.oreville_vn:" + e.getKey() + ".track_name");
            song.add("description", desc);
            song.addProperty("length_in_seconds", r.get("duration").getAsDouble());
            song.addProperty("comparator_output", Math.clamp(r.get("comparator").getAsInt(), 0, 15));
            Path f = dir.resolve("data/" + NS + "/jukebox_song/" + e.getKey() + ".json");
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(song), StandardCharsets.UTF_8);
        }
    }

    private static int literalStart(String js, int i) {
        while (i < js.length() && Character.isWhitespace(js.charAt(i))) i++;
        return i;
    }

    static String stripNs(String id) {
        int i = id.indexOf(':');
        return (i < 0 ? id : id.substring(i + 1)).toLowerCase(Locale.ROOT);
    }

    static ZipEntry findEntry(ZipFile zip, String name) {
        ZipEntry best = null;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.getName().equals(name) || e.getName().endsWith("/" + name)) {
                if (best == null || e.getName().length() < best.getName().length()) best = e;
            }
        }
        return best;
    }

    static String read(ZipFile zip, ZipEntry e) throws IOException {
        try (InputStream in = zip.getInputStream(e)) {
            String s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return s.startsWith("\uFEFF") ? s.substring(1) : s;
        }
    }

    static void copy(ZipFile zip, ZipEntry e, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try (InputStream in = zip.getInputStream(e); OutputStream out = Files.newOutputStream(target)) {
            in.transferTo(out);
        }
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }

    static Map<String, String> parseLang(String text) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (String line : text.split("\r?\n")) {
            if (line.isEmpty() || line.startsWith("##")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String value = line.substring(eq + 1);
            int comment = value.indexOf("\t#");
            if (comment >= 0) value = value.substring(0, comment);
            out.put(line.substring(0, eq), value.stripTrailing());
        }
        return out;
    }
}

package dev.villagernews;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.villagernews.speech.DialogSet;
import dev.villagernews.speech.DialogTable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds voice lines by their English subtitle text, for {@code /villagernews say "<text>"}.
 * Built on first use from the imported captions and the voice line table.
 */
final class Captions {
    private Captions() {}

    /** One variant of one dialog set, with its full subtitle text. */
    record Entry(String text, String setId, int variant) {}

    private static List<Entry> entries;
    private static Map<String, List<Entry>> byText;

    static synchronized List<Entry> all(DialogTable table) {
        if (entries != null) return entries;
        entries = new ArrayList<>();
        byText = new LinkedHashMap<>();
        Map<String, String> lang = new java.util.HashMap<>();
        Path file = VillagerNews.importer().captionsFile();
        try {
            if (Files.exists(file)) {
                JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                for (Map.Entry<String, JsonElement> e : o.entrySet()) lang.put(e.getKey(), e.getValue().getAsString());
            }
        } catch (Exception ex) {
            VillagerNews.LOG.warn("Could not read captions", ex);
        }
        for (String id : table.ids()) {
            DialogSet set;
            try {
                set = table.get(id);
            } catch (RuntimeException ex) {
                continue;
            }
            if (set == null) continue;
            for (int i = 0; i < set.variants().size(); i++) {
                StringBuilder sb = new StringBuilder();
                for (DialogSet.Cue c : set.variants().get(i).cues()) {
                    String t = lang.get(c.key());
                    if (t == null || t.isBlank()) continue;
                    if (!sb.isEmpty()) sb.append(' ');
                    sb.append(clean(t));
                }
                if (sb.isEmpty()) continue;
                Entry entry = new Entry(sb.toString(), id, i);
                entries.add(entry);
                byText.computeIfAbsent(key(entry.text()), k -> new ArrayList<>()).add(entry);
            }
        }
        entries.sort(java.util.Comparator.comparing(Entry::text));
        return entries;
    }

    /** Variants whose subtitle is exactly {@code text} (quotes, case and formatting ignored). */
    static List<Entry> find(DialogTable table, String text) {
        all(table);
        return byText.getOrDefault(key(unquote(text)), List.of());
    }

    static String unquote(String s) {
        s = s.strip();
        if (s.startsWith("\"")) s = s.substring(1);
        if (s.endsWith("\"")) s = s.substring(0, s.length() - 1);
        return s.replace("\\\"", "\"");
    }

    static String key(String s) {
        return clean(s).toLowerCase(Locale.ROOT).strip();
    }

    private static String clean(String s) {
        return s.replaceAll("§.", "").replace("~LINEBREAK~", " ").strip();
    }
}

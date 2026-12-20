package dev.villagernews.addon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls the data tables out of the add-on's bundled script: the reaction rules, the voice
 * line timing table, the per-table cooldown options and the block/item/entity tag lists.
 * Nothing here is executed; the tables are read as literals.
 */
public final class ScriptExtractor {
    private static final Pattern RULES = Pattern.compile("\\{([A-Za-z$_][\\w$]*):\\[\\{path:\"");
    private static final Pattern DIALOGS = Pattern.compile("new [\\w$]+\\((['\"])\\\\n[a-z]");
    private static final Pattern TAGS = Pattern.compile("JSON\\.parse\\((['\"])\\[\\[\\\\?\"block/");

    private ScriptExtractor() {}

    public static JsonObject extract(String js) {
        JsonObject out = new JsonObject();
        out.add("rules", rules(js));
        int dialogStart = dialogTableStart(js);
        out.addProperty("dialogs", JsLiteralParser.readString(js, dialogStart));
        out.add("dialogOptions", dialogOptions(js, dialogStart));
        out.add("tags", tags(js));
        return out;
    }

    private static JsonArray rules(String js) {
        Matcher m = RULES.matcher(js);
        while (m.find()) {
            JsonObject obj = JsLiteralParser.parse(js, m.start()).value().getAsJsonObject();
            JsonArray arr = obj.getAsJsonArray(m.group(1));
            if (arr != null && arr.size() > 100) return arr;
        }
        throw new IllegalStateException("reaction table not found in add-on script");
    }

    private static int dialogTableStart(String js) {
        Matcher m = DIALOGS.matcher(js);
        while (m.find()) {
            int quote = m.start(1);
            int probe = js.indexOf("\\t[[", quote);
            if (probe > 0 && probe - quote < 200) return quote;
        }
        throw new IllegalStateException("voice line table not found in add-on script");
    }

    /** The cooldown option strings follow the {animation, sound, subtitle} prefix object. */
    private static JsonArray dialogOptions(String js, int dialogStart) {
        int marker = js.indexOf("subtitle:\"subtitles.oreville_vn:\"");
        if (marker < 0) return new JsonArray();
        int open = js.indexOf('[', marker);
        if (open < 0 || open - marker > 80) return new JsonArray();
        JsonElement arr = JsLiteralParser.parse(js, open).value();
        return arr.isJsonArray() ? arr.getAsJsonArray() : new JsonArray();
    }

    private static JsonArray tags(String js) {
        Matcher m = TAGS.matcher(js);
        if (!m.find()) return new JsonArray();
        String json = JsLiteralParser.readString(js, m.start(1));
        return JsonParser.parseString(json).getAsJsonArray();
    }
}

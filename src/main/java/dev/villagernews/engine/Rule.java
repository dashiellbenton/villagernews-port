package dev.villagernews.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.addon.AddonData;
import dev.villagernews.speech.SpeechManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** One reaction rule from the add-on: when it fires, who may speak, what they say. */
public final class Rule {
    public final String id;
    public final JsonObject trigger;
    public final String triggerType;
    public final Conditions.Condition conditions;

    /** Line lists: {@code any} for everyone, else adult ("jgrldl") and baby/special ("jiixbx"). */
    public final List<String> anyLines;
    public final List<String> adultLines;
    public final List<String> specialLines;

    // Speaker selection.
    public final String speakerMode; // null = trigger default
    public final String speakerName;
    public final String origin;
    public final double maxDistance;
    public final EntityFilter speakerFilter;
    public final String order;
    public final Integer limit;
    public final List<String> exclude;
    public final Set<String> allowedKinds; // null = default speakers
    public final List<String> allowedStates; // null = default for the line lists
    public final List<String> extraStates;

    // Selection inside a group.
    public final String group;
    public final String pool;
    public final double poolWeight;
    public final double priority;
    public final double weight;
    public final boolean stopOnFail;

    // Output.
    public final String mode; // "wfchxk" queued, "phsedh" immediate, "raw"
    public final String lookAt;
    public final String to;
    public final boolean freeze;
    public final SpeechManager.Override override;
    public final int[] delay;
    public final long cooldownTicks;
    public final boolean cooldownGlobal;
    public final boolean bypassLimit;
    public final int waitTicks;
    public final int[] waitDelay;
    public final Conditions.Condition waitConditions;

    public final List<Effect> effects = new ArrayList<>();

    public record Effect(String key, String target, boolean persistent, boolean beforeSpeech) {}

    public Rule(String id, JsonObject data, AddonData addon) {
        this.id = id;
        this.trigger = data.getAsJsonObject("pqcqei");
        this.triggerType = trigger.get("type").getAsString();
        this.conditions = Conditions.all(data.get("conditions"), addon);

        JsonElement lines = data.get("qcfglm");
        if (lines == null || lines.isJsonNull()) {
            anyLines = null;
            adultLines = null;
            specialLines = null;
        } else if (lines.isJsonArray()) {
            anyLines = Conditions.strings(lines);
            adultLines = null;
            specialLines = null;
        } else {
            JsonObject o = lines.getAsJsonObject();
            anyLines = o.has("any") ? Conditions.strings(o.get("any")) : null;
            adultLines = o.has("jgrldl") ? Conditions.strings(o.get("jgrldl")) : null;
            specialLines = o.has("jiixbx") ? Conditions.strings(o.get("jiixbx")) : null;
        }

        JsonObject sp = obj(data, "cqiayc");
        speakerMode = Conditions.str(sp, "zofqyt", null);
        speakerName = Conditions.str(sp, "tnpikf", null);
        origin = Conditions.str(sp, "origin", "location");
        maxDistance = Conditions.num(sp, "ddapmb", 16);
        speakerFilter = EntityFilter.of(sp.get("entity"), addon);
        order = Conditions.str(sp, "order", "wbsplq");
        limit = sp.has("limit") ? sp.get("limit").getAsInt() : null;
        exclude = Conditions.strings(sp.get("exclude"));
        allowedKinds = sp.has("whnnqe") ? Set.copyOf(Conditions.strings(sp.get("whnnqe"))) : null;
        allowedStates = sp.has("axbddr") ? Conditions.strings(sp.get("axbddr")) : null;
        extraStates = Conditions.strings(sp.get("allow"));

        JsonObject sel = obj(data, "selection");
        group = Conditions.str(sel, "vgppkf", null);
        pool = Conditions.str(sel, "pool", "");
        poolWeight = Conditions.num(sel, "jbjnot", 1);
        priority = Conditions.num(sel, "fnlpvc", 0);
        weight = Math.max(1e-6, Conditions.num(sel, "weight", 1));
        stopOnFail = "stop".equals(Conditions.str(sel, "xudvzk", "stop"));

        JsonObject out = obj(data, "iiixjx");
        mode = Conditions.str(out, "zofqyt", "wfchxk");
        lookAt = Conditions.str(out, "iqhrhy", null);
        to = Conditions.str(out, "to", null);
        freeze = Conditions.bool(out, "cygvko");
        override = override(out.get("override"));
        delay = range(out.get("qzxuss"));
        JsonObject cd = out.has("mxcjso") ? out.getAsJsonObject("mxcjso") : null;
        cooldownTicks = cd == null ? 0 : (long) Conditions.num(cd, "ticks", 0);
        cooldownGlobal = cd != null && "global".equals(Conditions.str(cd, "gbhydl", null));
        JsonObject wait = obj(out, "eoekit");
        bypassLimit = Conditions.bool(wait, "tjheni");
        waitTicks = (int) Conditions.num(wait, "hjgosu", 40);
        waitDelay = range(wait.get("qzxuss"));
        waitConditions = wait.has("smkzcb") ? Conditions.all(wait.get("smkzcb"), addon) : null;

        if (data.has("effects")) {
            for (JsonElement e : data.getAsJsonArray("effects")) {
                JsonObject eo = e.getAsJsonObject();
                if (!"buhlzx".equals(Conditions.str(eo, "type", "buhlzx"))) continue;
                effects.add(new Effect(Conditions.str(eo, "key", ""), Conditions.str(eo, "tnpikf", "cqiayc"),
                        "auejxa".equals(Conditions.str(eo, "fahlio", null)),
                        "xswoad".equals(Conditions.str(eo, "gomtbu", "lcoeiq"))));
            }
        }
    }

    public boolean hasLines() {
        return anyLines != null || adultLines != null || specialLines != null;
    }

    /** Character codes in {@code whnnqe} that are "special" (prefer their own rules). */
    public List<String> specialKinds() {
        if (allowedKinds == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String k : allowedKinds) if (Characters.isSpecial(k)) out.add(k);
        return out;
    }

    private static SpeechManager.Override override(JsonElement e) {
        if (e == null || e.isJsonNull()) return SpeechManager.Override.NONE;
        if (e.isJsonPrimitive()) {
            String s = e.getAsString();
            return "all".equals(s) ? SpeechManager.Override.ALL : new SpeechManager.Override(true, true, true, false);
        }
        JsonObject o = e.getAsJsonObject();
        return new SpeechManager.Override(Conditions.bool(o, "paexnr"), Conditions.bool(o, "yqzejf"),
                Conditions.bool(o, "ipoaox"), Conditions.bool(o, "qerisl"));
    }

    static int[] range(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonPrimitive()) {
            int n = e.getAsInt();
            return new int[] {n, n};
        }
        JsonArray a = e.getAsJsonArray();
        return new int[] {a.get(0).getAsInt(), a.get(a.size() - 1).getAsInt()};
    }

    private static JsonObject obj(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonObject() ? o.getAsJsonObject(k) : new JsonObject();
    }
}

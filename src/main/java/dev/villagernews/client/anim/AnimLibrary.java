package dev.villagernews.client.anim;

import dev.villagernews.molang.Molang;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One client entity's animation setup from the add-on: scripts, its short-name animation
 * map, and the animations and controllers those names point to.
 */
public final class AnimLibrary {
    final List<Molang.Expr> initialize = new ArrayList<>();
    final List<Molang.Expr> preAnimation = new ArrayList<>();
    final List<Entry> animate = new ArrayList<>();
    final Molang.Expr scale;
    final Map<String, String> shortNames = new HashMap<>();
    final Map<String, BedrockAnimation> animations = new HashMap<>();
    final Map<String, Controller> controllers = new HashMap<>();
    /** Dialog animations, played by name when a voice line starts. */
    final Map<String, BedrockAnimation> oneShots = new HashMap<>();

    /** A reference to an animation or controller by short name, with an optional blend expression. */
    record Entry(String name, Molang.Expr blend) {
        static Entry parse(JsonElement el) {
            if (el.isJsonPrimitive()) return new Entry(el.getAsString(), null);
            Map.Entry<String, JsonElement> e = el.getAsJsonObject().entrySet().iterator().next();
            return new Entry(e.getKey(), Molang.of(e.getValue()));
        }
    }

    record Transition(String target, Molang.Expr condition) {}

    /**
     * @param blendTimes when leaving this state, the old state's weight follows this curve
     *                   (times in seconds, values from 1 to 0); empty for an instant switch
     */
    record State(String name, List<Entry> animations, List<Transition> transitions,
                 List<Molang.Expr> onEntry, List<Molang.Expr> onExit, double[] blendTimes, double[] blendValues) {
        double blendLength() {
            return blendTimes.length == 0 ? 0 : blendTimes[blendTimes.length - 1];
        }

        /** Weight of this (old) state {@code t} seconds after leaving it. */
        double blendOut(double t) {
            int n = blendTimes.length;
            if (n == 0 || t >= blendTimes[n - 1]) return 0;
            if (t <= blendTimes[0]) return blendValues[0];
            int i = 0;
            while (i < n - 2 && t >= blendTimes[i + 1]) i++;
            double a = (t - blendTimes[i]) / (blendTimes[i + 1] - blendTimes[i]);
            return blendValues[i] + (blendValues[i + 1] - blendValues[i]) * a;
        }
    }

    record Controller(String name, String initial, Map<String, State> states) {}

    /**
     * @param json {@code {scripts, animations (short to full), anims {full: def},
     *             controllers {full: def}, oneShots {full: def}}}
     */
    public AnimLibrary(JsonObject json) {
        JsonObject scripts = json.getAsJsonObject("scripts");
        if (scripts != null) {
            addAll(scripts.get("initialize"), initialize);
            addAll(scripts.get("pre_animation"), preAnimation);
            if (scripts.has("animate")) for (JsonElement e : scripts.getAsJsonArray("animate")) animate.add(Entry.parse(e));
            scale = scripts.has("scale") ? Molang.of(scripts.get("scale")) : null;
        } else {
            scale = null;
        }
        for (Map.Entry<String, JsonElement> e : json.getAsJsonObject("animations").entrySet()) {
            shortNames.put(e.getKey(), e.getValue().getAsString());
        }
        for (Map.Entry<String, JsonElement> e : json.getAsJsonObject("anims").entrySet()) {
            animations.put(e.getKey(), new BedrockAnimation(e.getKey(), e.getValue().getAsJsonObject()));
        }
        if (json.has("oneShots")) {
            for (Map.Entry<String, JsonElement> e : json.getAsJsonObject("oneShots").entrySet()) {
                oneShots.put(e.getKey(), new BedrockAnimation(e.getKey(), e.getValue().getAsJsonObject()));
            }
        }
        for (Map.Entry<String, JsonElement> e : json.getAsJsonObject("controllers").entrySet()) {
            controllers.put(e.getKey(), parseController(e.getKey(), e.getValue().getAsJsonObject()));
        }
    }

    private static void addAll(JsonElement el, List<Molang.Expr> out) {
        if (el == null) return;
        if (el.isJsonArray()) for (JsonElement e : el.getAsJsonArray()) out.add(Molang.of(e));
        else out.add(Molang.of(el));
    }

    private static Controller parseController(String name, JsonObject json) {
        Map<String, State> states = new HashMap<>();
        JsonObject st = json.getAsJsonObject("states");
        for (Map.Entry<String, JsonElement> s : st.entrySet()) {
            JsonObject o = s.getValue().getAsJsonObject();
            List<Entry> anims = new ArrayList<>();
            if (o.has("animations")) for (JsonElement a : o.getAsJsonArray("animations")) anims.add(Entry.parse(a));
            List<Transition> trans = new ArrayList<>();
            if (o.has("transitions")) {
                for (JsonElement t : o.getAsJsonArray("transitions")) {
                    Map.Entry<String, JsonElement> te = t.getAsJsonObject().entrySet().iterator().next();
                    trans.add(new Transition(te.getKey(), Molang.of(te.getValue())));
                }
            }
            List<Molang.Expr> entry = new ArrayList<>();
            List<Molang.Expr> exit = new ArrayList<>();
            addAll(o.get("on_entry"), entry);
            addAll(o.get("on_exit"), exit);
            java.util.TreeMap<Double, Double> curve = new java.util.TreeMap<>();
            JsonElement bt = o.get("blend_transition");
            if (bt != null && bt.isJsonPrimitive() && bt.getAsDouble() > 0) {
                curve.put(0.0, 1.0);
                curve.put(bt.getAsDouble(), 0.0);
            } else if (bt != null && bt.isJsonObject()) {
                for (Map.Entry<String, JsonElement> k : bt.getAsJsonObject().entrySet()) {
                    try {
                        curve.put(Double.parseDouble(k.getKey()), k.getValue().getAsDouble());
                    } catch (RuntimeException ignored) {
                        // not a time
                    }
                }
            }
            double[] times = curve.keySet().stream().mapToDouble(Double::doubleValue).toArray();
            double[] values = curve.values().stream().mapToDouble(Double::doubleValue).toArray();
            states.put(s.getKey(), new State(s.getKey(), anims, trans, entry, exit, times, values));
        }
        String initial = json.has("initial_state") ? json.get("initial_state").getAsString() : "default";
        if (!states.containsKey(initial) && !states.isEmpty()) initial = states.keySet().iterator().next();
        return new Controller(name, initial, states);
    }

    static JsonArray emptyArray() {
        return new JsonArray();
    }
}

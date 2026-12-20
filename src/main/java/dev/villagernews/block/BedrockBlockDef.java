package dev.villagernews.block;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.molang.Molang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One block from the add-on's behavior pack: its states, traits and components, with the
 * permutations worked out per state. Used by the server (shapes, light, placement) and by
 * the importer (models), so both see the same states in the same order.
 */
public final class BedrockBlockDef {
    /** Bedrock's horizontal directions, in the order Bedrock lists them for the trait. */
    public static final List<String> CARDINAL = List.of("south", "west", "north", "east");
    public static final List<String> FACES = List.of("down", "up", "north", "south", "west", "east");

    public final String id;
    public final String path;
    public final List<State> states = new ArrayList<>();
    /** Degrees added to the player's facing for {@code minecraft:cardinal_direction}, or -1 without the trait. */
    public final int cardinalOffset;
    public final boolean blockFace;
    private final JsonObject base;
    private final List<Perm> perms = new ArrayList<>();
    private final Map<String, JsonObject> resolved = new HashMap<>();

    /**
     * A Bedrock state.
     *
     * @param bedrockName e.g. {@code oreville_vn:asbhkv}
     * @param javaName the Java property name, the part after the colon
     * @param values Bedrock values (String, Boolean or Double)
     * @param names the same values as Java property value names
     */
    public record State(String bedrockName, String javaName, List<Object> values, List<String> names) {
        public Object value(String name) {
            int i = names.indexOf(name);
            return i < 0 ? values.getFirst() : values.get(i);
        }
    }

    private record Perm(Molang.Expr condition, JsonObject components) {}

    public BedrockBlockDef(String id, JsonObject json) {
        this.id = id;
        this.path = id.substring(id.indexOf(':') + 1).toLowerCase(Locale.ROOT);
        JsonObject desc = json.getAsJsonObject("description");
        JsonObject traits = desc.has("traits") ? desc.getAsJsonObject("traits") : new JsonObject();
        int offset = -1;
        boolean face = false;
        if (traits.has("minecraft:placement_direction")) {
            JsonObject t = traits.getAsJsonObject("minecraft:placement_direction");
            if (t.toString().contains("minecraft:cardinal_direction")) {
                offset = t.has("y_rotation_offset") ? Math.floorMod(t.get("y_rotation_offset").getAsInt(), 360) : 0;
                states.add(state("minecraft:cardinal_direction", new ArrayList<>(CARDINAL)));
            }
        }
        if (traits.has("minecraft:placement_position")
                && traits.getAsJsonObject("minecraft:placement_position").toString().contains("minecraft:block_face")) {
            face = true;
            states.add(state("minecraft:block_face", new ArrayList<>(FACES)));
        }
        this.cardinalOffset = offset;
        this.blockFace = face;
        if (desc.has("states")) {
            for (Map.Entry<String, JsonElement> s : desc.getAsJsonObject("states").entrySet()) {
                List<Object> values = new ArrayList<>();
                JsonElement v = s.getValue();
                if (v.isJsonArray()) {
                    for (JsonElement e : v.getAsJsonArray()) values.add(value(e));
                } else if (v.isJsonObject() && v.getAsJsonObject().has("values")) {
                    JsonObject range = v.getAsJsonObject().getAsJsonObject("values");
                    for (int i = range.get("min").getAsInt(); i <= range.get("max").getAsInt(); i++) values.add((double) i);
                }
                if (!values.isEmpty()) states.add(state(s.getKey(), values));
            }
        }
        this.base = json.has("components") ? json.getAsJsonObject("components") : new JsonObject();
        if (json.has("permutations")) {
            for (JsonElement p : json.getAsJsonArray("permutations")) {
                JsonObject o = p.getAsJsonObject();
                perms.add(new Perm(Molang.of(o.get("condition")), o.getAsJsonObject("components")));
            }
        }
    }

    private static Object value(JsonElement e) {
        if (e.getAsJsonPrimitive().isBoolean()) return e.getAsBoolean();
        if (e.getAsJsonPrimitive().isNumber()) return e.getAsDouble();
        return e.getAsString();
    }

    private static State state(String name, List<Object> values) {
        List<String> names = new ArrayList<>();
        for (Object v : values) names.add(name(v));
        return new State(name, name.substring(name.indexOf(':') + 1).toLowerCase(Locale.ROOT), values, names);
    }

    public static String name(Object v) {
        if (v instanceof Double d) return Integer.toString(d.intValue());
        return String.valueOf(v).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
    }

    public State state(String bedrockName) {
        for (State s : states) if (s.bedrockName.equals(bedrockName)) return s;
        return null;
    }

    /** Every combination of state values, as Java value names keyed by Java property name. */
    public List<Map<String, String>> combinations() {
        List<Map<String, String>> out = new ArrayList<>();
        out.add(new LinkedHashMap<>());
        for (State s : states) {
            List<Map<String, String>> next = new ArrayList<>();
            for (Map<String, String> m : out) {
                for (String n : s.names) {
                    Map<String, String> c = new LinkedHashMap<>(m);
                    c.put(s.javaName, n);
                    next.add(c);
                }
            }
            out = next;
        }
        return out;
    }

    /**
     * The block's components for one combination of states (Java names), with every
     * permutation whose condition holds applied over the base components in order.
     */
    public synchronized JsonObject components(Map<String, String> names) {
        String key = names.toString();
        JsonObject cached = resolved.get(key);
        if (cached != null) return cached;
        Map<String, Object> values = new HashMap<>();
        for (State s : states) values.put(s.bedrockName, s.value(names.getOrDefault(s.javaName, s.names.getFirst())));
        Molang.Scope scope = new BlockScope(values);
        JsonObject out = base.deepCopy();
        for (Perm p : perms) {
            if (!Molang.truthy(p.condition.eval(scope))) continue;
            for (Map.Entry<String, JsonElement> c : p.components.entrySet()) out.add(c.getKey(), c.getValue());
        }
        resolved.put(key, out);
        return out;
    }

    /**
     * Bedrock's {@code minecraft:transformation} as a matrix in Java block pixels (0..16),
     * turning about the block's center.
     */
    public static org.joml.Matrix4f transformation(JsonObject components) {
        org.joml.Matrix4f m = new org.joml.Matrix4f();
        JsonObject t = components.getAsJsonObject("minecraft:transformation");
        if (t == null) return m;
        float[] translation = vec(t, "translation", 0);
        float[] rotation = vec(t, "rotation", 0);
        float[] scale = vec(t, "scale", 1);
        float[] pivot = vec(t, "rotation_pivot", 0);
        float[] scalePivot = vec(t, "scale_pivot", 0);
        m.translate(translation[0] * 16, translation[1] * 16, translation[2] * 16);
        m.translate(8 + pivot[0] * 16, 8 + pivot[1] * 16, 8 + pivot[2] * 16);
        m.rotateXYZ((float) Math.toRadians(rotation[0]), (float) Math.toRadians(rotation[1]), (float) Math.toRadians(rotation[2]));
        m.translate(-pivot[0] * 16, -pivot[1] * 16, -pivot[2] * 16);
        m.translate(scalePivot[0] * 16, scalePivot[1] * 16, scalePivot[2] * 16);
        m.scale(scale[0], scale[1], scale[2]);
        m.translate(-8 - scalePivot[0] * 16, -8 - scalePivot[1] * 16, -8 - scalePivot[2] * 16);
        return m;
    }

    private static float[] vec(JsonObject o, String key, float def) {
        if (!o.has(key)) return new float[] {def, def, def};
        com.google.gson.JsonArray a = o.getAsJsonArray(key);
        return new float[] {a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()};
    }

    /** A value that may be a Molang condition, worked out for one combination of states. */
    public boolean test(JsonElement value, Map<String, String> names) {
        if (value == null || value.isJsonNull()) return true;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) return value.getAsBoolean();
        Map<String, Object> values = new HashMap<>();
        for (State s : states) values.put(s.bedrockName, s.value(names.getOrDefault(s.javaName, s.names.getFirst())));
        return Molang.truthy(Molang.of(value).eval(new BlockScope(values)));
    }

    /** Answers {@code q.block_state('name')} for permutation conditions. */
    private record BlockScope(Map<String, Object> states) implements Molang.Scope {
        @Override
        public Map<String, Object> variables() {
            return new HashMap<>();
        }

        @Override
        public Map<String, Object> temps() {
            return new HashMap<>();
        }

        @Override
        public Object query(String name, List<Object> args) {
            if (!"block_state".equals(name) || args.isEmpty()) return 0.0;
            Object v = states.get(String.valueOf(args.getFirst()));
            if (v instanceof Boolean b) return b ? 1.0 : 0.0;
            return v == null ? 0.0 : v;
        }

        @Override
        public double self() {
            return 0;
        }
    }
}

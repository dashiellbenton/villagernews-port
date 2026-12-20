package dev.villagernews.client.anim;

import dev.villagernews.molang.Molang;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A parsed Bedrock animation: bone channels, timeline events and play settings. */
final class BedrockAnimation {
    enum Loop { ONCE, LOOP, HOLD }

    final String name;
    final Loop loop;
    final double length;
    final Molang.Expr animTimeUpdate;
    final Molang.Expr blendWeight;
    final boolean overridePrevious;
    final List<BoneChannels> bones = new ArrayList<>();
    /** Timeline events: time to compiled statements. */
    final TreeMap<Double, List<Molang.Expr>> timeline = new TreeMap<>();

    BedrockAnimation(String name, JsonObject json) {
        this.name = name;
        JsonElement l = json.get("loop");
        if (l == null) loop = Loop.ONCE;
        else if (l.isJsonPrimitive() && l.getAsJsonPrimitive().isBoolean()) loop = l.getAsBoolean() ? Loop.LOOP : Loop.ONCE;
        else loop = "hold_on_last_frame".equals(l.getAsString()) ? Loop.HOLD : Loop.ONCE;
        animTimeUpdate = json.has("anim_time_update") ? Molang.of(json.get("anim_time_update")) : null;
        blendWeight = json.has("blend_weight") ? Molang.of(json.get("blend_weight")) : null;
        overridePrevious = json.has("override_previous_animation") && json.get("override_previous_animation").getAsBoolean();
        double maxKey = 0;
        if (json.has("bones")) {
            for (Map.Entry<String, JsonElement> b : json.getAsJsonObject("bones").entrySet()) {
                JsonObject bj = b.getValue().getAsJsonObject();
                BoneChannels bc = new BoneChannels(b.getKey(),
                        Channel.parse(bj.get("rotation")), Channel.parse(bj.get("position")), Channel.parse(bj.get("scale")),
                        bj.has("relative_to") && bj.getAsJsonObject("relative_to").has("rotation"));
                for (Channel c : new Channel[] {bc.rotation, bc.position, bc.scale}) {
                    if (c != null && c.keys != null) maxKey = Math.max(maxKey, c.times[c.times.length - 1]);
                }
                bones.add(bc);
            }
        }
        if (json.has("timeline")) {
            for (Map.Entry<String, JsonElement> t : json.getAsJsonObject("timeline").entrySet()) {
                double time;
                try {
                    time = Double.parseDouble(t.getKey());
                } catch (NumberFormatException e) {
                    continue;
                }
                List<Molang.Expr> list = new ArrayList<>();
                JsonElement v = t.getValue();
                if (v.isJsonArray()) for (JsonElement s : v.getAsJsonArray()) list.add(Molang.compile(s.getAsString()));
                else list.add(Molang.compile(v.getAsString()));
                timeline.put(time, list);
                maxKey = Math.max(maxKey, time);
            }
        }
        length = json.has("animation_length") ? json.get("animation_length").getAsDouble() : maxKey;
    }

    record BoneChannels(String bone, Channel rotation, Channel position, Channel scale, boolean rotationRelativeToEntity) {}

    /** One transform channel: either three expressions, or keyframes. */
    static final class Channel {
        Molang.Expr[] constant;
        double[] times;
        Key[] keys;

        record Key(Molang.Expr[] pre, Molang.Expr[] post, boolean catmull) {}

        static Channel parse(JsonElement el) {
            if (el == null || el.isJsonNull()) return null;
            Channel c = new Channel();
            if (el.isJsonObject() && !isVecObject(el.getAsJsonObject())) {
                TreeMap<Double, Key> map = new TreeMap<>();
                for (Map.Entry<String, JsonElement> k : el.getAsJsonObject().entrySet()) {
                    double t;
                    try {
                        t = Double.parseDouble(k.getKey());
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    JsonElement v = k.getValue();
                    if (v.isJsonObject() && (v.getAsJsonObject().has("post") || v.getAsJsonObject().has("pre"))) {
                        JsonObject o = v.getAsJsonObject();
                        Molang.Expr[] post = vec(o.has("post") ? o.get("post") : o.get("pre"));
                        Molang.Expr[] pre = o.has("pre") ? vec(o.get("pre")) : post;
                        boolean cm = o.has("lerp_mode") && "catmullrom".equals(o.get("lerp_mode").getAsString());
                        map.put(t, new Key(pre, post, cm));
                    } else {
                        Molang.Expr[] vv = vec(v);
                        map.put(t, new Key(vv, vv, false));
                    }
                }
                if (map.isEmpty()) return null;
                c.times = map.keySet().stream().mapToDouble(Double::doubleValue).toArray();
                c.keys = map.values().toArray(Key[]::new);
            } else {
                c.constant = vec(el);
            }
            return c;
        }

        private static boolean isVecObject(JsonObject o) {
            return o.has("vector");
        }

        static Molang.Expr[] vec(JsonElement el) {
            if (el.isJsonObject() && el.getAsJsonObject().has("vector")) el = el.getAsJsonObject().get("vector");
            if (el.isJsonArray()) {
                JsonArray a = el.getAsJsonArray();
                Molang.Expr x = a.size() > 0 ? Molang.of(a.get(0)) : Molang.ZERO;
                Molang.Expr y = a.size() > 1 ? Molang.of(a.get(1)) : x;
                Molang.Expr z = a.size() > 2 ? Molang.of(a.get(2)) : x;
                return new Molang.Expr[] {x, y, z};
            }
            Molang.Expr one = Molang.of(el);
            return new Molang.Expr[] {one, one, one};
        }

        /** Works out the channel at {@code time} into {@code out}, axis by axis. */
        void eval(AnimScope s, double time, double[] out, double[] current) {
            if (constant != null) {
                for (int i = 0; i < 3; i++) {
                    s.self = current[i];
                    out[i] = constant[i].num(s);
                }
                return;
            }
            int n = times.length;
            if (n == 1 || time <= times[0]) {
                evalVec(s, time <= times[0] ? keys[0].pre : keys[0].post, out, current);
                return;
            }
            if (time >= times[n - 1]) {
                evalVec(s, keys[n - 1].post, out, current);
                return;
            }
            int i = 0;
            while (i < n - 2 && time >= times[i + 1]) i++;
            double t0 = times[i];
            double t1 = times[i + 1];
            double a = (time - t0) / (t1 - t0);
            double[] p1 = new double[3];
            double[] p2 = new double[3];
            evalVec(s, keys[i].post, p1, current);
            evalVec(s, keys[i + 1].pre, p2, current);
            if (keys[i].catmull || keys[i + 1].catmull) {
                double[] p0 = new double[3];
                double[] p3 = new double[3];
                if (i > 0) evalVec(s, keys[i - 1].post, p0, current);
                else System.arraycopy(p1, 0, p0, 0, 3);
                if (i + 2 < n) evalVec(s, keys[i + 2].pre, p3, current);
                else System.arraycopy(p2, 0, p3, 0, 3);
                for (int k = 0; k < 3; k++) out[k] = catmull(p0[k], p1[k], p2[k], p3[k], a);
            } else {
                for (int k = 0; k < 3; k++) out[k] = p1[k] + (p2[k] - p1[k]) * a;
            }
        }

        private static void evalVec(AnimScope s, Molang.Expr[] v, double[] out, double[] current) {
            for (int i = 0; i < 3; i++) {
                s.self = current[i];
                out[i] = v[i].num(s);
            }
        }

        private static double catmull(double p0, double p1, double p2, double p3, double t) {
            double t2 = t * t;
            double t3 = t2 * t;
            return 0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
        }
    }
}

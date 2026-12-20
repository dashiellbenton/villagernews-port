package dev.villagernews.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.VillagerNews;
import dev.villagernews.net.ChoirPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.Entity;

/**
 * Villagers singing or dancing to a jukebox disc, as the server told us. Their animation
 * scripts read the song's beat, current move, face and dance through entity properties, which
 * are worked out here from the song's timelines the same way the add-on's script does.
 */
public final class ClientChoir {
    private ClientChoir() {}

    /** Karaoke colours: sung words, words still to come, and lines with no word timings. */
    private static final String SUNG = "§f§o";
    private static final String PLAIN = "§7§o";

    /** How many bars each dance move lasts. */
    private static final Map<String, Integer> MOVE_BARS = Map.of("dance_4", 1, "dance_5", 1, "dance_6", 2);
    /** Faces that only some villagers make: the share of villagers that do (default 0.75). */
    private static final Map<String, Double> FACE_SHARE = Map.of("avypth", 0.5);

    public static final class Singer {
        final int entityId;
        final String role;
        final String part;
        final long startTick;
        final BlockPos centre;
        final boolean vocals;
        final double bpm;
        final double offset;
        final String take;
        final String lyricRole;
        final List<JsonObject> events = new ArrayList<>();
        final List<JsonObject> faces = new ArrayList<>();
        final List<JsonObject> moves = new ArrayList<>();
        final List<JsonObject> lyrics = new ArrayList<>();

        Singer(ChoirPayload p, JsonObject song) {
            entityId = p.entityId();
            role = p.role();
            part = p.part().isEmpty() ? null : p.part();
            startTick = p.startTick();
            centre = p.centre();
            vocals = p.vocals();
            double b = 120;
            double o = 0;
            String takeAnim = null;
            String lr = null;
            if (song != null) {
                if (song.has("oizfir")) {
                    JsonObject beat = song.getAsJsonObject("oizfir");
                    if (beat.has("ckxvue")) b = beat.get("ckxvue").getAsDouble();
                    if (beat.has("teckhw")) o = beat.get("teckhw").getAsDouble();
                }
                filter(song, "oepjrs", events, true);
                filter(song, "balsbu", faces, true);
                filter(song, "daeeka", moves, false);
                if (part != null && song.has("hhbech")) {
                    for (JsonElement el : song.getAsJsonArray("hhbech")) {
                        JsonObject h = el.getAsJsonObject();
                        if (!h.has("id") || !part.equals(h.get("id").getAsString())) continue;
                        if (h.has("sxoeol")) lr = h.get("sxoeol").getAsString();
                        JsonArray takes = h.getAsJsonArray("aswuwr");
                        if (takes != null && !takes.isEmpty()) {
                            JsonObject take = takes.get(0).getAsJsonObject();
                            if (take.has("animation")) takeAnim = take.get("animation").getAsString();
                            if (take.has("subtitle") && take.get("subtitle").isJsonArray()) {
                                for (JsonElement s : take.getAsJsonArray("subtitle")) lyrics.add(s.getAsJsonObject());
                                lyrics.sort((x, y) -> Double.compare(at(x), at(y)));
                            }
                        }
                    }
                }
            }
            bpm = b;
            offset = o;
            take = takeAnim;
            lyricRole = lr;
        }

        /** The song's cues that apply to this villager (the add-on's part filter). */
        private void filter(JsonObject song, String key, List<JsonObject> out, boolean needVocals) {
            if (!song.has(key)) return;
            for (JsonElement el : song.getAsJsonArray(key)) {
                JsonObject e = el.getAsJsonObject();
                if (!forPart(e)) continue;
                if (needVocals && !e.has("hhbech") && !vocals) continue;
                out.add(e);
            }
            out.sort((x, y) -> Double.compare(at(x), at(y)));
        }

        private boolean forPart(JsonObject e) {
            if (part != null && has(e, "ozndyw", part)) return false;
            return !e.has("hhbech") || (part != null && has(e, "hhbech", part));
        }

        /** Seconds since the song started. */
        public double time(float partialTick) {
            return (ClientSpeech.now() - startTick + partialTick) / 20.0;
        }

        public String role() {
            return role;
        }

        public long startTick() {
            return startTick;
        }

        public double bpm() {
            return bpm;
        }

        public double offset() {
            return offset;
        }

        /** The part's lip-sync animation, played for the whole song. */
        public String take() {
            return take;
        }

        private JsonObject event(double t) {
            JsonObject out = null;
            for (JsonObject e : events) {
                if (at(e) > t) break;
                out = e;
            }
            return out;
        }

        /** p:gcnjlh, the current one-off move. */
        public String animation(double t) {
            JsonObject e = event(t);
            return e == null ? "none" : e.get("animation").getAsString();
        }

        /** p:vskvff, when that move started. */
        public double animationTime(double t) {
            JsonObject e = event(t);
            return e == null ? 0 : at(e);
        }

        /** Where this villager stands around the jukebox, 0 to 1 from one side to the other. */
        private double side(Entity e) {
            double a = Math.toDegrees(Math.atan2(e.getZ() - (centre.getZ() + 0.5), e.getX() - (centre.getX() + 0.5)));
            double i = ((a % 360) + 540) % 360 - 180;
            return Math.min(1, Math.max(0, (i + 90) / 180));
        }

        /** p:qxjyns, the face to pull. */
        public String face(Entity e, double t) {
            String id = String.valueOf(entityId);
            String face = "none";
            for (int n = 0; n < faces.size(); n++) {
                JsonObject r = faces.get(n);
                if (at(r) > t) break;
                String f = r.get("face").getAsString();
                if (hash(id, n, 0) >= FACE_SHARE.getOrDefault(f, 0.75)) continue;
                double from = at(r) + 0.25 * hash(id, n, 1);
                double to = r.get("end").getAsDouble() + 0.15 * (2 * hash(id, n, 2) - 1);
                if (t < from || t >= to) continue;
                face = f.equals("ycewum") && hash(id, n, 3) < 0.25 ? "tfgfrl" : f;
            }
            if (face.equals("avypth")) face = side(e) < 0.5 ? "lwzmfb" : "xnxwnp";
            return face;
        }

        private double moveStart(JsonObject m, Entity e) {
            double n = side(e);
            double r = 1 - 2 * Math.abs(n - 0.5);
            double delay = m.has("mjemqi") ? m.get("mjemqi").getAsDouble() : 0;
            boolean middle = m.has("mjdfow") && m.get("mjdfow").getAsString().equals("tryfdk");
            return at(m) + delay * (middle ? r : n);
        }

        private JsonObject move(Entity e, double t) {
            double bar = 60 / bpm * 4;
            for (JsonObject m : moves) {
                String name = m.get("move").getAsString();
                if (moveStart(m, e) + MOVE_BARS.getOrDefault(name, 1) * bar + 1.5 > t) return m;
            }
            return null;
        }

        /** p:umfwal, the dance move number (0 for none). */
        public double dance(Entity e, double t) {
            JsonObject m = move(e, t);
            if (m == null) return 0;
            try {
                return Integer.parseInt(m.get("move").getAsString().replace("dance_", ""));
            } catch (NumberFormatException ex) {
                return 0;
            }
        }

        /** p:qjmbjv, when that dance move starts. */
        public double danceTime(Entity e, double t) {
            JsonObject m = move(e, t);
            return m == null ? 0 : moveStart(m, e);
        }

        /** The lyric line being sung now, with sung words highlighted, or null between lines. */
        Component lyric(double t) {
            JsonObject line = null;
            for (JsonObject l : lyrics) {
                if (at(l) > t) break;
                line = l;
            }
            if (line == null || (line.has("end") && t >= line.get("end").getAsDouble())) return null;
            String key = line.get("text").getAsString();
            JsonArray words = line.has("krosgr") ? line.getAsJsonArray("krosgr") : new JsonArray();
            boolean bright = line.has("cdomwd") && line.get("cdomwd").getAsBoolean();
            if (words.isEmpty()) return Component.literal(bright ? SUNG : PLAIN).append(Component.translatable(key));
            // The line's text marks each word with %n$s; a word is bright once its time has come.
            // (Formatting codes passed as arguments would only colour the argument itself, so the
            // line is split here and each word styled directly.)
            String text = net.minecraft.locale.Language.getInstance().getOrDefault(key);
            java.util.regex.Matcher m = WORD.matcher(text);
            MutableComponent out = Component.empty();
            int last = 0;
            boolean sung = true;
            while (m.find()) {
                if (m.start() > last) out.append(Component.literal(text.substring(last, m.start())).withStyle(style(sung)));
                int i = Integer.parseInt(m.group(1)) - 1;
                sung = i >= 0 && i < words.size() && words.get(i).getAsDouble() <= t;
                last = m.end();
            }
            if (last < text.length()) out.append(Component.literal(text.substring(last)).withStyle(style(sung)));
            return out;
        }
    }

    private static final java.util.regex.Pattern WORD = java.util.regex.Pattern.compile("%(\\d+)\\$s");

    private static ChatFormatting[] style(boolean sung) {
        return sung ? new ChatFormatting[] {ChatFormatting.WHITE, ChatFormatting.ITALIC}
                : new ChatFormatting[] {ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC};
    }

    private static final Map<Integer, Singer> SINGERS = new HashMap<>();

    static void receive(ChoirPayload p) {
        if (p.stopped()) SINGERS.remove(p.entityId());
        else SINGERS.put(p.entityId(), new Singer(p, song(p.song())));
    }

    private static double at(JsonObject e) {
        return e.has("time") ? e.get("time").getAsDouble() : 0;
    }

    private static boolean has(JsonObject e, String key, String part) {
        if (!e.has(key)) return false;
        for (JsonElement x : e.getAsJsonArray(key)) if (part.equals(x.getAsString())) return true;
        return false;
    }

    /** The add-on's per-villager random pick: FNV-1a of "id:index:salt", in [0, 1). */
    private static double hash(String id, int index, int salt) {
        int h = 0x811c9dc5;
        for (char c : (id + ":" + index + ":" + salt).toCharArray()) h = (h ^ c) * 16777619;
        return Integer.toUnsignedLong(h) / 4294967296.0;
    }

    private static JsonObject song(String disc) {
        if (VillagerNews.data() == null) return null;
        JsonObject records = VillagerNews.data().records();
        if (records == null || !records.has(disc)) return null;
        JsonObject r = records.getAsJsonObject(disc);
        return r.has("song") ? r.getAsJsonObject("song") : null;
    }

    public static Singer singer(Entity e) {
        return SINGERS.get(e.getId());
    }

    /**
     * Lyrics to show for a listener: the closest lead singer's line and the closest harmony
     * singer's line; with neither in range, the closest other singer's line.
     */
    static List<Component> lyrics(Entity listener, double range) {
        List<Component> out = new ArrayList<>();
        if (SINGERS.isEmpty() || listener.level() == null) return out;
        Component lead = closest(listener, range, "lead");
        Component harmony = closest(listener, range, "halwri");
        if (lead != null) out.add(lead);
        if (harmony != null) out.add(harmony);
        if (out.isEmpty()) {
            Component other = closest(listener, range, null);
            if (other != null) out.add(other);
        }
        return out;
    }

    private static Component closest(Entity listener, double range, String lyricRole) {
        Component best = null;
        double bestD = range;
        for (Singer s : SINGERS.values()) {
            if (s.part == null) continue;
            if (lyricRole == null ? s.lyricRole != null : !lyricRole.equals(s.lyricRole)) continue;
            Entity e = listener.level().getEntity(s.entityId);
            if (e == null) continue;
            double d = e.distanceTo(listener);
            if (d > bestD) continue;
            Component c = s.lyric(s.time(0));
            if (c == null) continue;
            best = c;
            bestD = d;
        }
        return best;
    }

    static void clear() {
        SINGERS.clear();
    }
}

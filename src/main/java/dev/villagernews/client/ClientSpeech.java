package dev.villagernews.client;

import dev.villagernews.net.SpeechPayload;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

/** Voice lines the server told us about, kept until they end, for subtitles and lip sync. */
public final class ClientSpeech {
    private ClientSpeech() {}

    public record Line(SpeechPayload payload, long startTick) {
        public long end() {
            return startTick + payload.durationTicks() + 10;
        }
    }

    private static final Map<Integer, Line> LINES = new HashMap<>();

    static void receive(SpeechPayload p) {
        if (p.stop()) {
            LINES.remove(p.entityId());
            return;
        }
        LINES.put(p.entityId(), new Line(p, now()));
    }

    static long now() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? 0 : mc.level.getGameTime();
    }

    public static Line line(Entity e) {
        Line l = LINES.get(e.getId());
        if (l != null && now() > l.end()) {
            LINES.remove(e.getId());
            return null;
        }
        return l;
    }

    static Map<Integer, Line> all() {
        long t = now();
        LINES.values().removeIf(l -> t > l.end());
        return LINES;
    }

    static void clear() {
        LINES.clear();
    }
}

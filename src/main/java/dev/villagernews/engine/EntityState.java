package dev.villagernews.engine;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.Entity;

/**
 * Small per-entity key/value store the rules read and write (timestamps of past events,
 * flags). Values live for the session; that matches the add-on, which also keeps most of
 * them in memory only.
 */
public final class EntityState {
    private static final Map<UUID, Map<String, Object>> STATE = new HashMap<>();

    private EntityState() {}

    public static Object get(Entity e, String key) {
        Map<String, Object> m = STATE.get(e.getUUID());
        return m == null ? null : m.get(key);
    }

    public static Long getLong(Entity e, String key) {
        return get(e, key) instanceof Number n ? n.longValue() : null;
    }

    public static void set(Entity e, String key, Object value) {
        if (value == null) {
            Map<String, Object> m = STATE.get(e.getUUID());
            if (m != null) m.remove(key);
            return;
        }
        STATE.computeIfAbsent(e.getUUID(), k -> new HashMap<>()).put(key, value);
    }

    public static void forget(Entity e) {
        STATE.remove(e.getUUID());
    }

    public static void clear() {
        STATE.clear();
    }
}

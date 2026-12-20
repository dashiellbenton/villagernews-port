package dev.villagernews.engine;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Everything a rule can see about one trigger firing: where it happened, who was involved,
 * the candidate speaker, and named entities/positions conditions found along the way.
 */
public final class Ctx {
    /** What happened. Shared between all candidate speakers of one firing. */
    public static final class Event {
        public ServerLevel level;
        public Vec3 pos;
        public Entity source;
        public Entity target;
        public ServerPlayer player;
        public Entity dropper;
        public Entity attacker;
        public Entity projectile;
        public Entity leashHolder;
        public ItemStack item;
        public BlockPos block;
        /** Block state before the event (broken block, block before interaction). */
        public BlockState oldState;
        public final Map<String, Object> extra = new HashMap<>();

        public Event(ServerLevel level, Vec3 pos) {
            this.level = level;
            this.pos = pos;
        }

        public static Event at(Entity e) {
            Event ev = new Event((ServerLevel) e.level(), e.position());
            ev.source = e;
            if (e instanceof ServerPlayer p) ev.player = p;
            return ev;
        }

        public Event put(String k, Object v) {
            extra.put(k, v);
            return this;
        }
    }

    public final Event event;
    public final Map<String, Object> names = new HashMap<>();
    public Entity speaker;
    /** When set, the speaker is taken from this name after conditions ran. */
    public final String speakerName;

    public Ctx(Event event, Entity speaker, String speakerName) {
        this.event = event;
        this.speaker = speaker;
        this.speakerName = speakerName;
    }

    public Ctx(Event event) {
        this(event, null, null);
    }

    /** Resolves an entity by role name ("source", "player", ...) or by a stored name. */
    public Entity entity(String name) {
        if (name == null) return null;
        Entity e = switch (name) {
            case "cqiayc" -> speaker != null ? speaker : namedSpeaker();
            case "source" -> event.source;
            case "target" -> event.target;
            case "player" -> event.player;
            case "bqsevw" -> event.attacker;
            case "projectile" -> event.projectile;
            case "dropper" -> event.dropper;
            case "qwrbxa" -> event.leashHolder != null ? event.leashHolder : leashHolderOf(event.source);
            default -> names.get(name) instanceof Entity n ? n : null;
        };
        return e != null && !e.isRemoved() ? e : null;
    }

    public static boolean isRole(String name) {
        return switch (name) {
            case "cqiayc", "iuuree", "source", "target", "player", "bqsevw", "projectile", "dropper", "qwrbxa" -> true;
            default -> false;
        };
    }

    private Entity namedSpeaker() {
        if (speakerName == null) return null;
        return names.get(speakerName) instanceof Entity e ? e : null;
    }

    private static Entity leashHolderOf(Entity e) {
        return e instanceof Leashable l ? l.getLeashHolder() : null;
    }

    /** A position by name: "location" is the event position; names may hold entities. */
    public Vec3 position(String name) {
        if (name == null || "none".equals(name)) return null;
        if ("location".equals(name)) return event.pos;
        Object v = names.get(name);
        if (v instanceof Vec3 p) return p;
        Entity e = entity(name);
        return e == null ? null : e.position();
    }

    public Object extra(String key) {
        return event.extra.get(key);
    }
}

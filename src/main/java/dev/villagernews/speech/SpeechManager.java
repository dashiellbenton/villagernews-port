package dev.villagernews.speech;

import dev.villagernews.VillagerNews;
import dev.villagernews.net.SpeechPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Plays voice lines on the server: picks a variant, applies the add-on's cooldown rules,
 * sends the sound and the subtitle cues, and tracks who is talking.
 */
public final class SpeechManager {
    /** Lines are heard (and may start) only with a player this close. */
    public static final double HEARING_RANGE = 16;
    /** How many villagers may talk at once, and the gap between new lines. */
    private static final int MAX_SPEAKERS = 3;
    private static final int MIN_GAP_TICKS = 10;

    public enum StopReason { FINISHED, INTERRUPTED }

    /** Which cooldowns a line may ignore, and whether it may cut off the current line. */
    public record Override(boolean ignoreEntity, boolean ignoreGlobal, boolean ignoreTags, boolean interrupt) {
        public static final Override NONE = new Override(false, false, false, false);
        public static final Override ALL = new Override(true, true, true, true);

        public boolean any() {
            return ignoreEntity || ignoreGlobal || ignoreTags || interrupt;
        }
    }

    public record Result(boolean success) {
        static final Result OK = new Result(true);
        static final Result FAIL = new Result(false);
    }

    public record StartEvent(Entity entity, DialogSet set, int variant, long startTick, long endTick, ServerPlayer onlyFor) {}

    public record StopEvent(Entity entity, DialogSet set, int variant, StopReason reason) {}

    private static final class Cooldown {
        long until;
    }

    private static final class Book {
        long all;
        final Map<String, Long> byDialog = new HashMap<>();
        final Map<String, Long> byTag = new HashMap<>();
        final Map<String, Long> lastSpoke = new HashMap<>();
    }

    private static final class Active {
        final Entity entity;
        final DialogSet set;
        final int variant;
        final long endTick;
        final ServerPlayer onlyFor;

        Active(Entity entity, DialogSet set, int variant, long endTick, ServerPlayer onlyFor) {
            this.entity = entity;
            this.set = set;
            this.variant = variant;
            this.endTick = endTick;
            this.onlyFor = onlyFor;
        }
    }

    /** A line waiting for its speaker to be ready (on the ground, not crowded out). */
    private static final class Pending {
        final Entity entity;
        final Supplier<Result> attempt;
        final long deadline;
        final boolean bypassLimit;
        final BooleanSupplier extra;
        final List<Runnable> onSuccess = new ArrayList<>();
        boolean done;

        Pending(Entity entity, Supplier<Result> attempt, long deadline, boolean bypassLimit, BooleanSupplier extra) {
            this.entity = entity;
            this.attempt = attempt;
            this.deadline = deadline;
            this.bypassLimit = bypassLimit;
            this.extra = extra;
        }
    }

    private final MinecraftServer server;
    private final Cooldown globalAll = new Cooldown();
    private final Map<String, Long> globalByDialog = new HashMap<>();
    private final Map<String, Long> globalByTag = new HashMap<>();
    private final Map<UUID, Book> books = new HashMap<>();
    private final Map<UUID, Active> active = new HashMap<>();
    private final Map<String, Integer> lastVariant = new HashMap<>();
    private final Map<String, Long> lastPlayed = new HashMap<>();
    private final List<Pending> pending = new ArrayList<>();
    private final List<Consumer<StartEvent>> startListeners = new ArrayList<>();
    private final List<Consumer<StopEvent>> stopListeners = new ArrayList<>();
    private long lastLineStart = -1000;

    public SpeechManager(MinecraftServer server) {
        this.server = server;
    }

    public long now() {
        return server.getTickCount();
    }

    public void onStart(Consumer<StartEvent> l) {
        startListeners.add(l);
    }

    public void onStop(Consumer<StopEvent> l) {
        stopListeners.add(l);
    }

    // ---- state queries ----

    public boolean isSpeaking(Entity e) {
        Active a = active.get(e.getUUID());
        return a != null && now() <= a.endTick;
    }

    public DialogSet current(Entity e) {
        Active a = active.get(e.getUUID());
        return a != null && now() <= a.endTick ? a.set : null;
    }

    public int speakerCount() {
        active.values().removeIf(a -> now() > a.endTick || a.entity.isRemoved());
        return active.size();
    }

    /** Ticks since this entity last said this set, or a large number if never. */
    public long sinceSpoke(Entity e, String dialogId) {
        Book b = books.get(e.getUUID());
        Long t = b == null ? null : b.lastSpoke.get(dialogId);
        return t == null ? Long.MAX_VALUE : now() - t;
    }

    public boolean hasListeners(Entity e, ServerPlayer only) {
        if (only != null) return only.level() == e.level() && only.distanceTo(e) <= HEARING_RANGE;
        for (ServerPlayer p : ((ServerLevel) e.level()).players()) {
            if (p.distanceTo(e) <= HEARING_RANGE) return true;
        }
        return false;
    }

    /** True when cooldowns allow this entity to play this set right now. */
    public boolean offCooldown(Entity e, DialogSet set, Override o) {
        long t = now();
        if (!o.ignoreGlobal) {
            if (globalAll.until > t) return false;
            if (globalByDialog.getOrDefault(set.id(), 0L) > t) return false;
        }
        Book b = books.get(e.getUUID());
        if (!o.ignoreEntity && b != null) {
            if (b.all > t) return false;
            if (b.byDialog.getOrDefault(set.id(), 0L) > t) return false;
        }
        if (!o.ignoreTags) {
            for (String tag : set.tags().keySet()) {
                if (globalByTag.getOrDefault(tag, 0L) > t) return false;
                if (b != null && b.byTag.getOrDefault(tag, 0L) > t) return false;
            }
        }
        return true;
    }

    /** Full check used when picking speakers: alive, not talking, heard, off cooldown. */
    public boolean canSpeak(Entity e, DialogSet set, ServerPlayer only, Override o) {
        if (e == null || e.isRemoved() || set == null || set.variants().isEmpty()) return false;
        if (e instanceof LivingEntity le && le.getHealth() <= 0) return false;
        if (isSpeaking(e) && !o.interrupt) return false;
        if (dev.villagernews.item.Choir.isSinging(e)) return false;
        if (!hasListeners(e, only)) return false;
        return offCooldown(e, set, o);
    }

    // ---- playing ----

    public Result play(Entity e, DialogSet set, ServerPlayer only, Override o) {
        return play(e, set, only, o, -1);
    }

    /** Plays one set; {@code forcedVariant} picks the variant, or -1 for the usual weighted pick. */
    public Result play(Entity e, DialogSet set, ServerPlayer only, Override o, int forcedVariant) {
        if (e == null || e.isRemoved() || set == null || set.variants().isEmpty()) return Result.FAIL;
        if (!hasListeners(e, only)) return Result.FAIL;
        if (dev.villagernews.item.Choir.isSinging(e)) return Result.FAIL;
        if (isSpeaking(e)) {
            if (!o.interrupt) return Result.FAIL;
            stop(e, StopReason.INTERRUPTED);
        }
        if (!offCooldown(e, set, o)) return Result.FAIL;
        int variant = forcedVariant >= 0 && forcedVariant < set.variants().size() ? forcedVariant : pickVariant(set);
        DialogSet.Variant v = set.variants().get(variant);
        int duration = (int) Math.floor(20 * v.duration());
        long start = now();
        StartEvent ev = new StartEvent(e, set, variant, start, start + duration, only);
        for (Consumer<StartEvent> l : List.copyOf(startListeners)) l.accept(ev);

        SoundEvent sound = SoundEvent.createVariableRangeEvent(VillagerNews.id(v.soundId()));
        ClientboundSoundEntityPacket packet = new ClientboundSoundEntityPacket(
                Holder.direct(sound), SoundSource.VOICE, e, 1.0f, 1.0f, ThreadLocalRandom.current().nextLong());
        List<SpeechPayload.Cue> cues = new ArrayList<>();
        for (DialogSet.Cue c : v.cues()) cues.add(new SpeechPayload.Cue((int) Math.floor(20 * c.time()), c.key()));
        SpeechPayload payload = new SpeechPayload(e.getId(), false, set.id(), variant, v.animation(), duration, cues);
        for (ServerPlayer p : audience(e, only, HEARING_RANGE + 32)) {
            p.connection.send(packet);
            if (ServerPlayNetworking.canSend(p, SpeechPayload.TYPE)) ServerPlayNetworking.send(p, payload);
        }

        active.put(e.getUUID(), new Active(e, set, variant, start + duration + 10, only));
        lastVariant.put(set.id(), variant);
        lastPlayed.put(set.id(), start);
        lastLineStart = start;
        applyCooldowns(e, set, v.duration());
        return Result.OK;
    }

    private void applyCooldowns(Entity e, DialogSet set, double duration) {
        long t = now();
        long dur = (long) Math.floor(20 * duration);
        if (set.globalAll() > 0) globalAll.until = t + ticks(set.globalAll()) + dur;
        if (set.globalSpecific() > 0) globalByDialog.put(set.id(), t + ticks(set.globalSpecific()) + dur);
        Book b = books.computeIfAbsent(e.getUUID(), k -> new Book());
        if (set.entityAll() > 0) b.all = t + ticks(set.entityAll()) + dur;
        if (set.entitySpecific() > 0) b.byDialog.put(set.id(), t + ticks(set.entitySpecific()) + dur);
        for (Map.Entry<String, DialogSet.TagCooldown> tag : set.tags().entrySet()) {
            if (tag.getValue().allEntities() > 0) globalByTag.put(tag.getKey(), t + ticks(tag.getValue().allEntities()) + dur);
            if (tag.getValue().specificEntity() > 0) b.byTag.put(tag.getKey(), t + ticks(tag.getValue().specificEntity()) + dur);
        }
        b.lastSpoke.put(set.id(), t);
    }

    private static long ticks(double seconds) {
        return (long) Math.floor(20 * seconds);
    }

    /** Weighted pick that avoids repeating the variant this set played last. */
    private int pickVariant(DialogSet set) {
        List<DialogSet.Variant> vs = set.variants();
        if (vs.size() == 1) return 0;
        int last = lastVariant.getOrDefault(set.id(), -1);
        double total = 0;
        for (int i = 0; i < vs.size(); i++) if (i != last) total += Math.max(0, vs.get(i).weight());
        if (total <= 0) return last == 0 ? 1 : 0;
        double r = ThreadLocalRandom.current().nextDouble() * total;
        for (int i = 0; i < vs.size(); i++) {
            if (i == last) continue;
            r -= Math.max(0, vs.get(i).weight());
            if (r <= 0) return i;
        }
        return last == 0 ? 1 : 0;
    }

    public void stop(Entity e, StopReason reason) {
        Active a = active.remove(e.getUUID());
        if (a == null) return;
        DialogSet.Variant v = a.set.variants().get(a.variant);
        ClientboundStopSoundPacket stop = new ClientboundStopSoundPacket(VillagerNews.id(v.soundId()), SoundSource.VOICE);
        SpeechPayload payload = SpeechPayload.stop(e.getId());
        if (e.level() instanceof ServerLevel) {
            for (ServerPlayer p : audience(e, a.onlyFor, HEARING_RANGE + 32)) {
                p.connection.send(stop);
                if (ServerPlayNetworking.canSend(p, SpeechPayload.TYPE)) ServerPlayNetworking.send(p, payload);
            }
        }
        fireStop(new StopEvent(e, a.set, a.variant, reason));
    }

    /** Clears every cooldown and line for an entity that died or left the world. */
    public void forget(Entity e) {
        stop(e, StopReason.INTERRUPTED);
        books.remove(e.getUUID());
    }

    private void fireStop(StopEvent ev) {
        for (Consumer<StopEvent> l : List.copyOf(stopListeners)) l.accept(ev);
    }

    private List<ServerPlayer> audience(Entity e, ServerPlayer only, double range) {
        if (only != null) return only.isRemoved() ? List.of() : List.of(only);
        List<ServerPlayer> out = new ArrayList<>();
        if (!(e.level() instanceof ServerLevel level)) return out;
        for (ServerPlayer p : level.players()) if (p.distanceTo(e) <= range) out.add(p);
        return out;
    }

    // ---- waiting lines ----

    /**
     * Queues a line that starts when its speaker is ready. Returns a handle that runs the
     * callbacks once the line actually starts.
     */
    public Handle request(Entity e, Supplier<Result> attempt, int waitTicks, boolean bypassLimit, BooleanSupplier extra) {
        Pending p = new Pending(e, attempt, now() + waitTicks, bypassLimit, extra);
        pending.add(p);
        return new Handle(p);
    }

    public static final class Handle {
        private final Pending p;

        Handle(Pending p) {
            this.p = p;
        }

        public void onStarted(Runnable r) {
            p.onSuccess.add(r);
        }
    }

    public void tick() {
        long t = now();
        // Finished lines.
        Iterator<Map.Entry<UUID, Active>> it = active.entrySet().iterator();
        List<StopEvent> finished = new ArrayList<>();
        while (it.hasNext()) {
            Active a = it.next().getValue();
            if (t > a.endTick || a.entity.isRemoved()) {
                it.remove();
                if (!a.entity.isRemoved()) {
                    SpeechPayload payload = SpeechPayload.stop(a.entity.getId());
                    for (ServerPlayer p : audience(a.entity, a.onlyFor, HEARING_RANGE + 32)) {
                        if (ServerPlayNetworking.canSend(p, SpeechPayload.TYPE)) ServerPlayNetworking.send(p, payload);
                    }
                }
                finished.add(new StopEvent(a.entity, a.set, a.variant, StopReason.FINISHED));
            }
        }
        finished.forEach(this::fireStop);
        if (t % 3 != 0 || pending.isEmpty()) return;
        for (Pending p : List.copyOf(pending)) {
            if (p.done) continue;
            if (p.entity.isRemoved() || t >= p.deadline) {
                p.done = true;
                continue;
            }
            if (p.extra != null && !p.extra.getAsBoolean()) continue;
            if (!p.bypassLimit && !roomForLine()) continue;
            if (!readyToTalk(p.entity)) continue;
            Result r = p.attempt.get();
            if (r.success()) {
                p.done = true;
                p.onSuccess.forEach(Runnable::run);
            }
        }
        pending.removeIf(p -> p.done);
    }

    private boolean roomForLine() {
        return now() - lastLineStart >= MIN_GAP_TICKS && speakerCount() < MAX_SPEAKERS;
    }

    private static boolean readyToTalk(Entity e) {
        if (e.isPassenger()) return true;
        return e.onGround() || e.isInWater() || !(e instanceof LivingEntity);
    }
}

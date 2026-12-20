package dev.villagernews.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.addon.AddonData;
import dev.villagernews.speech.SpeechManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The running rule engine for one server: rules, speech, timers and rule cooldowns. */
public final class Engine {
    private static final Logger LOG = LoggerFactory.getLogger("VillagerNews/Engine");
    private static Engine instance;

    private final MinecraftServer server;
    private final AddonData data;
    private final SpeechManager speech;
    private final Map<String, List<Rule>> byTrigger = new HashMap<>();
    private final Map<String, Long> ruleCooldowns = new HashMap<>();
    private final List<Task> tasks = new ArrayList<>();
    private final Map<UUID, Hold> holds = new HashMap<>();

    private record Task(long at, Runnable run) {}

    private record Hold(Entity entity, Object look, boolean freeze, Vec3 pos) {}

    private Engine(MinecraftServer server, AddonData data) {
        this.server = server;
        this.data = data;
        this.speech = new SpeechManager(server);
        int count = 0;
        int failed = 0;
        for (JsonElement e : data.rules()) {
            JsonObject o = e.getAsJsonObject();
            JsonObject d = o.getAsJsonObject("data");
            if (d.has("enabled") && !d.get("enabled").getAsBoolean()) continue;
            try {
                Rule r = new Rule(o.get("path").getAsString(), d, data);
                if (!r.hasLines()) continue; // conversations come later
                byTrigger.computeIfAbsent(r.triggerType, k -> new ArrayList<>()).add(r);
                count++;
            } catch (RuntimeException ex) {
                failed++;
                LOG.debug("Skipping rule {}: {}", o.get("path"), ex.toString());
            }
        }
        LOG.info("Loaded {} reaction rules ({} skipped)", count, failed);
    }

    public static Engine start(MinecraftServer server, AddonData data) {
        instance = new Engine(server, data);
        return instance;
    }

    public static void stop() {
        instance = null;
        EntityState.clear();
    }

    public static Engine get() {
        return instance;
    }

    public static boolean running() {
        return instance != null;
    }

    public MinecraftServer server() {
        return server;
    }

    public AddonData data() {
        return data;
    }

    public SpeechManager speech() {
        return speech;
    }

    public long now() {
        return speech.now();
    }

    public List<Rule> rules(String trigger) {
        return byTrigger.getOrDefault(trigger, List.of());
    }

    public List<Rule> rules(String trigger, Predicate<Rule> match) {
        List<Rule> out = new ArrayList<>();
        for (Rule r : rules(trigger)) if (match.test(r)) out.add(r);
        return out;
    }

    // ---- timers ----

    public void schedule(int ticks, Runnable r) {
        tasks.add(new Task(now() + Math.max(1, ticks), r));
    }

    public void tick() {
        long t = now();
        if (!tasks.isEmpty()) {
            List<Task> due = new ArrayList<>();
            Iterator<Task> it = tasks.iterator();
            while (it.hasNext()) {
                Task task = it.next();
                if (task.at <= t) {
                    due.add(task);
                    it.remove();
                }
            }
            for (Task task : due) {
                try {
                    task.run.run();
                } catch (RuntimeException ex) {
                    LOG.warn("Villager News task failed", ex);
                }
            }
        }
        speech.tick();
        tickHolds();
    }

    // ---- rule cooldowns and effects ----

    private static String cooldownKey(Rule r, Entity speaker) {
        return r.cooldownGlobal ? r.id : r.id + "|" + (speaker == null ? "" : speaker.getUUID());
    }

    public boolean ruleOnCooldown(Rule r, Entity speaker) {
        if (r.cooldownTicks <= 0) return false;
        Long at = ruleCooldowns.get(cooldownKey(r, speaker));
        return at != null && now() - at < r.cooldownTicks;
    }

    public void markRule(Rule r, Entity speaker) {
        if (r.cooldownTicks > 0) ruleCooldowns.put(cooldownKey(r, speaker), now());
    }

    /** Stores "this happened now" stamps the rules read back with tick-since conditions. */
    public void applyEffects(Rule r, Ctx ctx, boolean beforeSpeech) {
        for (Rule.Effect e : r.effects) {
            if (e.beforeSpeech() != beforeSpeech) continue;
            Entity target = ctx.entity(e.target());
            if (target != null) EntityState.set(target, e.key(), now());
        }
    }

    // ---- look at / stand still while talking ----

    public void hold(Entity speaker, Object look, boolean freeze) {
        holds.put(speaker.getUUID(), new Hold(speaker, look, freeze, speaker.position()));
    }

    private void tickHolds() {
        if (holds.isEmpty()) return;
        Iterator<Hold> it = holds.values().iterator();
        while (it.hasNext()) {
            Hold h = it.next();
            if (h.entity.isRemoved() || !speech.isSpeaking(h.entity)) {
                it.remove();
                continue;
            }
            if (!(h.entity instanceof Mob mob)) continue;
            if (h.freeze) mob.getNavigation().stop();
            Vec3 at = h.look instanceof Entity le ? (le.isRemoved() ? null : le.getEyePosition())
                    : h.look instanceof Vec3 v ? v : null;
            if (at != null) mob.getLookControl().setLookAt(at.x, at.y, at.z);
        }
    }

    /** Clears per-entity data when an entity leaves for good. */
    public void forget(Entity e) {
        speech.forget(e);
        holds.remove(e.getUUID());
        EntityState.forget(e);
    }
}

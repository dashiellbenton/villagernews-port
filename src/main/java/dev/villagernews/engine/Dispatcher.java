package dev.villagernews.engine;

import dev.villagernews.speech.DialogSet;
import dev.villagernews.speech.SpeechManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Runs the rules of one trigger firing, the way the add-on does: rules are grouped, each
 * group is ordered by pool, priority and weight, and the first rule whose speaker and
 * conditions pass gets to speak.
 */
public final class Dispatcher {
    private Dispatcher() {}

    /** How a trigger picks speakers when a rule does not say. */
    public record Defaults(String mode, String name) {
        /** The event's source speaks. */
        public static final Defaults SOURCE = new Defaults("tnpikf", "source");
        /** Search near the event. */
        public static final Defaults SEARCH = new Defaults("enpgah", null);
        /** The event's target speaks. */
        public static final Defaults TARGET = new Defaults("tnpikf", "target");
    }

    private enum Outcome { NONE, FAILED, STARTED }

    private static final Predicate<Entity> ANY = e -> true;

    /** Fires {@code rules} for {@code event}. Returns true if any rule started a line. */
    public static boolean fire(List<Rule> rules, Ctx.Event event, Defaults defaults) {
        if (rules.isEmpty()) return false;
        boolean any = false;
        for (List<Rule> group : groups(rules)) any |= runGroup(group, event, defaults);
        return any;
    }

    private static List<List<Rule>> groups(List<Rule> rules) {
        List<List<Rule>> out = new ArrayList<>();
        Map<String, List<Rule>> byName = new LinkedHashMap<>();
        for (Rule r : rules) {
            if (r.group == null) {
                out.add(List.of(r));
                continue;
            }
            List<Rule> g = byName.get(r.group);
            if (g == null) {
                g = new ArrayList<>();
                byName.put(r.group, g);
                out.add(g);
            }
            g.add(r);
        }
        return out;
    }

    /** Special characters try rules written for them first; others never take those rules. */
    private static boolean runGroup(List<Rule> group, Ctx.Event event, Defaults defaults) {
        List<Rule> ordered = order(group);
        Set<String> special = new HashSet<>();
        for (Rule r : ordered) special.addAll(r.specialKinds());
        if (special.isEmpty()) return runOrdered(ordered, event, defaults, r -> ANY) == Outcome.STARTED;
        Predicate<Entity> isSpecial = e -> special.contains(String.valueOf(Characters.kind(e)));
        Outcome first = runOrdered(ordered, event, defaults, r -> r.specialKinds().isEmpty() ? isSpecial.negate() : ANY);
        if (first != Outcome.NONE) return first == Outcome.STARTED;
        List<Rule> generic = ordered.stream().filter(r -> r.specialKinds().isEmpty()).toList();
        return runOrdered(generic, event, defaults, r -> isSpecial) == Outcome.STARTED;
    }

    private interface FilterFor {
        Predicate<Entity> of(Rule r);
    }

    private static Outcome runOrdered(List<Rule> rules, Ctx.Event event, Defaults defaults, FilterFor filter) {
        for (Rule r : rules) {
            Result res = runRule(r, event, defaults, filter.of(r));
            if (res == Result.STARTED) return Outcome.STARTED;
            if (res == Result.FAILED && r.stopOnFail) return Outcome.FAILED;
        }
        return Outcome.NONE;
    }

    /** Pool pick, then priority (high first), then weighted shuffle. */
    static List<Rule> order(List<Rule> group) {
        if (group.size() == 1) return group;
        Map<String, List<Rule>> pools = new LinkedHashMap<>();
        for (Rule r : group) pools.computeIfAbsent(r.pool, k -> new ArrayList<>()).add(r);
        List<Rule> chosen = group;
        if (pools.size() > 1) {
            double total = 0;
            for (List<Rule> p : pools.values()) total += p.get(0).poolWeight;
            double x = ThreadLocalRandom.current().nextDouble() * total;
            for (List<Rule> p : pools.values()) {
                chosen = p;
                x -= p.get(0).poolWeight;
                if (x < 0) break;
            }
        }
        Map<Double, List<Rule>> byPriority = new java.util.TreeMap<>(Comparator.reverseOrder());
        for (Rule r : chosen) byPriority.computeIfAbsent(r.priority, k -> new ArrayList<>()).add(r);
        List<Rule> out = new ArrayList<>();
        for (List<Rule> tier : byPriority.values()) {
            Map<Rule, Double> key = new java.util.IdentityHashMap<>();
            for (Rule r : tier) key.put(r, Math.pow(ThreadLocalRandom.current().nextDouble(), 1 / r.weight));
            List<Rule> t = new ArrayList<>(tier);
            t.sort((a, b) -> Double.compare(key.get(b), key.get(a)));
            out.addAll(t);
        }
        return out;
    }

    private enum Result { NONE, FAILED, STARTED }

    private static Result runRule(Rule r, Ctx.Event event, Defaults defaults, Predicate<Entity> filter) {
        if (r.delay != null) {
            int ticks = between(r.delay);
            Engine.get().schedule(ticks, () -> {
                if (valid(event)) speakers(r, event, defaults, filter);
            });
            return Result.STARTED;
        }
        return speakers(r, event, defaults, filter);
    }

    private static boolean valid(Ctx.Event e) {
        return (e.source == null || !e.source.isRemoved()) && (e.target == null || !e.target.isRemoved())
                && (e.player == null || !e.player.isRemoved());
    }

    private static Result speakers(Rule r, Ctx.Event event, Defaults defaults, Predicate<Entity> filter) {
        String mode = r.speakerMode != null ? r.speakerMode : defaults.mode();
        if ("tnpikf".equals(mode)) {
            String name = r.speakerName != null ? r.speakerName : defaults.name() != null ? defaults.name() : "source";
            if (!Ctx.isRole(name)) {
                // Speaker is an entity a condition finds and stores under this name.
                Ctx ctx = new Ctx(event, null, name);
                if (!r.conditions.test(ctx)) return Result.NONE;
                ctx.speaker = ctx.entity(name);
                if (ctx.speaker == null || !eligible(r, ctx, filter)) return Result.NONE;
                return speak(r, ctx);
            }
            Entity e = new Ctx(event).entity(name);
            return e == null ? Result.NONE : tryWith(r, new Ctx(event, e, null), filter);
        }
        boolean everyone = "stqkef".equals(mode);
        Result result = Result.NONE;
        for (Entity e : search(r, event)) {
            Result one = tryWith(r, new Ctx(event, e, null), filter);
            if (one == Result.STARTED || result == Result.STARTED) result = Result.STARTED;
            else if (one == Result.FAILED) result = Result.FAILED;
            if (result == Result.STARTED && !everyone) break;
        }
        return result;
    }

    private static Result tryWith(Rule r, Ctx ctx, Predicate<Entity> filter) {
        if (!eligible(r, ctx, filter)) return Result.NONE;
        if (!r.conditions.test(ctx)) return Result.NONE;
        return speak(r, ctx);
    }

    private static boolean eligible(Rule r, Ctx ctx, Predicate<Entity> filter) {
        return filter.test(ctx.speaker) && choose(r, ctx.speaker) != null && !Engine.get().ruleOnCooldown(r, ctx.speaker);
    }

    // ---- speaker search ----

    private static List<Entity> search(Rule r, Ctx.Event event) {
        Ctx base = new Ctx(event);
        Object origin = originOf(base, r.origin);
        if (origin == null) return List.of();
        Vec3 pos = origin instanceof Entity oe ? oe.position() : (Vec3) origin;
        ServerLevel level = origin instanceof Entity oe ? (ServerLevel) oe.level() : event.level;
        List<Entity> found = r.speakerFilter != null
                ? r.speakerFilter.query(level, pos, r.maxDistance)
                : EntityFilter.nearby(level, pos, r.maxDistance, e -> Characters.hasFamily(e, "brlgoc")
                        && !"wandering_trader".equals(Characters.kind(e)));
        found = new ArrayList<>(found);
        List<Entity> ordered = orderSpeakers(r, found, pos);
        Set<Entity> excluded = new HashSet<>();
        for (String x : r.exclude) {
            Entity xe = base.entity(x);
            if (xe != null) excluded.add(xe);
        }
        List<Entity> out = new ArrayList<>();
        for (Entity e : ordered) if (!excluded.contains(e) && !out.contains(e)) out.add(e);
        return r.limit == null || out.size() <= r.limit ? out : out.subList(0, r.limit);
    }

    private static Object originOf(Ctx ctx, String name) {
        if (name == null || "none".equals(name)) return null;
        if ("location".equals(name)) return ctx.event.pos;
        Entity e = ctx.entity(name);
        return e != null ? e : ctx.position(name);
    }

    private static List<Entity> orderSpeakers(Rule r, List<Entity> found, Vec3 pos) {
        if ("random".equals(r.order)) {
            Collections.shuffle(found);
            return found;
        }
        String firstSet = r.anyLines != null && !r.anyLines.isEmpty() ? r.anyLines.get(0)
                : r.adultLines != null && !r.adultLines.isEmpty() ? r.adultLines.get(0)
                : r.specialLines != null && !r.specialLines.isEmpty() ? r.specialLines.get(0) : null;
        if ("wbsplq".equals(r.order) && firstSet != null) {
            SpeechManager speech = Engine.get().speech();
            DialogSet set = Engine.get().data().dialogs().get(firstSet);
            List<Entity> ok = new ArrayList<>();
            for (Entity e : found) {
                if (set != null && speech.canSpeak(e, set, null, r.override)) ok.add(e);
            }
            ok.sort(Comparator.comparingLong(e -> -speech.sinceSpoke(e, firstSet)));
            if (!r.override.any()) return ok;
            for (Entity e : found) if (!ok.contains(e)) ok.add(e);
            return ok;
        }
        found.sort(Comparator.comparingDouble(e -> e.position().distanceToSqr(pos)));
        return found;
    }

    // ---- line choice and speaker checks ----

    record Choice(String setId, Set<String> states) {}

    /** Picks a line list for this speaker, or null when the rule has nothing for them. */
    static Choice choose(Rule r, Entity speaker) {
        if (!r.hasLines()) return null;
        String kind = Characters.kind(speaker);
        boolean special = kind != null && Characters.isSpecial(kind);
        String state = special || (Characters.isVillager(speaker) && Characters.isBaby(speaker)) ? "jiixbx" : "jgrldl";
        boolean ownRule = special && r.allowedKinds != null && r.allowedKinds.contains(kind);
        List<String> allowed = r.allowedStates != null ? r.allowedStates
                : r.anyLines != null ? List.of("jgrldl") : List.of("jgrldl", "jiixbx");
        if (!ownRule && !allowed.contains(state)) return null;
        List<String> list = r.anyLines != null ? r.anyLines : "jiixbx".equals(state) ? r.specialLines : r.adultLines;
        if (list == null || list.isEmpty()) return null;
        String id = list.get(ThreadLocalRandom.current().nextInt(list.size()));
        Set<String> states = new HashSet<>();
        states.add(state);
        if ("mywqes".equals(kind) && r.allowedKinds != null && r.allowedKinds.contains("mywqes")) states.add("jiixbx");
        states.addAll(r.extraStates);
        return new Choice(id, states);
    }

    /** The add-on's "may this entity talk now" check. */
    static boolean mayTalk(Entity e, Set<String> kinds, Set<String> states) {
        String kind = Characters.kind(e);
        if (kind == null || !(kinds != null ? kinds : Characters.DEFAULT_SPEAKERS).contains(kind)) return false;
        if (e instanceof LivingEntity le && le.isSleeping() && !states.contains("mbzvnx")) return false;
        if ("mywqes".equals(kind) || Characters.isSpecial(kind)) {
            if (!states.contains("jiixbx")) return false;
        } else if ("villager".equals(kind)) {
            if (!states.contains(Characters.isBaby(e) ? "jiixbx" : "jgrldl")) return false;
        }
        if (!states.contains("rzllva")) {
            Long hurt = EntityState.getLong(e, "jfzicn");
            if (hurt != null && Engine.get().now() <= hurt + 40) return false;
            boolean danger = !EntityFilter.nearby((ServerLevel) e.level(), e.position(), 8, x ->
                    Characters.hasFamily(x, "zombie") || Characters.hasFamily(x, "illager")
                            || Characters.hasFamily(x, "vex") || Characters.hasFamily(x, "zoglin")).isEmpty();
            if (danger) return false;
        }
        return true;
    }

    // ---- speaking ----

    private static Result speak(Rule r, Ctx ctx) {
        Engine engine = Engine.get();
        engine.applyEffects(r, ctx, true);
        Choice choice = choose(r, ctx.speaker);
        DialogSet set = choice == null ? null : engine.data().dialogs().get(choice.setId());
        if (set == null) return Result.FAILED;
        Entity speaker = ctx.speaker;
        SpeechManager speech = engine.speech();
        Object look = r.lookAt == null ? null : lookTarget(ctx, r.lookAt);

        boolean started;
        if ("raw".equals(r.mode)) {
            ServerPlayer only = null;
            if (r.to != null) {
                if (!(ctx.entity(r.to) instanceof ServerPlayer p)) return Result.FAILED;
                only = p;
            }
            started = speech.play(speaker, set, only, r.override).success() || set.equals(speech.current(speaker));
            if (started) afterStart(r, ctx, look);
        } else if ("phsedh".equals(r.mode)) {
            started = playNow(r, speaker, set, choice.states(), look);
            if (started) afterStart(r, ctx, null);
        } else {
            if (!mayTalk(speaker, r.allowedKinds, choice.states()) || !speech.offCooldown(speaker, set, r.override)) {
                return Result.FAILED;
            }
            long readyAt = r.waitDelay == null ? 0 : engine.now() + between(r.waitDelay);
            SpeechManager.Handle h = speech.request(speaker,
                    () -> new SpeechManager.Result(playNow(r, speaker, set, choice.states(), look)),
                    r.waitTicks, r.bypassLimit,
                    () -> engine.now() >= readyAt && (r.waitConditions == null || r.waitConditions.test(ctx)));
            h.onStarted(() -> engine.applyEffects(r, ctx, false));
            engine.markRule(r, speaker);
            return Result.STARTED;
        }
        return started ? Result.STARTED : Result.FAILED;
    }

    private static void afterStart(Rule r, Ctx ctx, Object look) {
        Engine engine = Engine.get();
        engine.markRule(r, ctx.speaker);
        engine.applyEffects(r, ctx, false);
        if (look != null || r.freeze) engine.hold(ctx.speaker, look, r.freeze);
    }

    private static boolean playNow(Rule r, Entity speaker, DialogSet set, Set<String> states, Object look) {
        if (speaker.isRemoved() || !mayTalk(speaker, r.allowedKinds, states)) return false;
        boolean ok = Engine.get().speech().play(speaker, set, null, r.override).success();
        if (ok && (look != null || r.freeze)) Engine.get().hold(speaker, look, r.freeze);
        return ok;
    }

    private static Object lookTarget(Ctx ctx, String name) {
        if ("location".equals(name)) return ctx.event.pos;
        Entity e = ctx.entity(name);
        return e != null ? e : ctx.position(name);
    }

    static int between(int[] range) {
        return range[0] + ThreadLocalRandom.current().nextInt(Math.max(1, range[1] - range[0] + 1));
    }
}

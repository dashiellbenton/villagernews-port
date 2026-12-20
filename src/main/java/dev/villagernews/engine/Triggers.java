package dev.villagernews.engine;

import com.google.gson.JsonElement;
import dev.villagernews.speech.SpeechManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.effect.ServerMobEffectEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Hooks game events to the add-on's trigger types. Each handler builds the event context the
 * add-on would, picks the rules of that trigger whose own filters match, and dispatches.
 */
public final class Triggers {
    private Triggers() {}

    /** Triggers whose speaker defaults to the event source; others search nearby. */
    private static final Set<String> SOURCE_SPEAKS = Set.of("qcdvsy", "ccrmnh", "ynhchf", "zonzhl", "pedldu",
            "gngwwj", "hxupwy", "ucbutl", "xafjya", "gzhihp", "drbwzy", "gisiuv", "zpjhvk", "zrkhry", "ksburz");

    private static Dispatcher.Defaults defaults(String trigger) {
        if ("mmeaza".equals(trigger)) return Dispatcher.Defaults.TARGET;
        return SOURCE_SPEAKS.contains(trigger) ? Dispatcher.Defaults.SOURCE : Dispatcher.Defaults.SEARCH;
    }

    private static boolean fire(String trigger, Ctx.Event ev, List<Rule> rules) {
        if (rules.isEmpty()) return false;
        try {
            return Dispatcher.fire(rules, ev, defaults(trigger));
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger("VillagerNews/Triggers").warn("Trigger {} failed", trigger, ex);
            return false;
        }
    }

    private static Engine engine() {
        return Engine.get();
    }

    // ---- cached per-rule filters ----

    private static final Map<Rule, Map<String, Object>> CACHE = new IdentityHashMap<>();

    @SuppressWarnings("unchecked")
    private static <T> T cached(Rule r, String key, java.util.function.Supplier<T> make) {
        Map<String, Object> m = CACHE.computeIfAbsent(r, k -> new HashMap<>());
        Object v = m.get(key);
        if (v == null && !m.containsKey(key)) {
            v = make.get();
            m.put(key, v);
        }
        return (T) v;
    }

    private static EntityFilter entityFilter(Rule r, String key) {
        return cached(r, "ef:" + key, () -> EntityFilter.of(r.trigger.get(key), engine().data()));
    }

    private static IdFilter idFilter(Rule r, String key, String kind) {
        return cached(r, "id:" + key, () -> IdFilter.of(r.trigger.get(key), kind, engine().data()));
    }

    private static Conditions.Condition triggerConditions(Rule r) {
        return cached(r, "gomtbu", () -> r.trigger.has("gomtbu") ? Conditions.all(r.trigger.get("gomtbu"), engine().data()) : null);
    }

    /** True when the rule's entity filter is absent (any) or matches. */
    private static boolean entityOk(Rule r, String key, Entity e) {
        EntityFilter f = entityFilter(r, key);
        return f == null || f.matches(e);
    }

    private static boolean entityOk(Rule r, String key, Entity e, String fallback) {
        if (!r.trigger.has(key)) {
            return cached(r, "fb:" + key, () -> EntityFilter.of(new com.google.gson.JsonPrimitive(fallback), engine().data())).matches(e);
        }
        return entityOk(r, key, e);
    }

    private static boolean itemOk(Rule r, String key, ItemStack s) {
        IdFilter f = idFilter(r, key, "item");
        if (f == null) return true;
        return s != null && !s.isEmpty() && f.matches(Conditions.itemSubject(s));
    }

    private static boolean blockOk(Rule r, BlockState s) {
        IdFilter f = idFilter(r, "blocks", "block");
        return f == null || (s != null && f.matches(Conditions.blockSubject(s)));
    }

    private static String str(Rule r, String key) {
        JsonElement e = r.trigger.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static int num(Rule r, String key, int def) {
        JsonElement e = r.trigger.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsInt();
    }

    private static boolean running() {
        return Engine.running();
    }

    // ---- streak counters (place/break/interact repeats within 40 ticks) ----

    private static final class Streak {
        final int window;
        final int cooldown;
        final Map<UUID, long[]> last = new HashMap<>(); // lastTick, startTick, count
        final Map<UUID, Object> target = new HashMap<>();

        Streak(int window, int cooldown) {
            this.window = window;
            this.cooldown = cooldown;
        }

        int bump(Entity e, Object t) {
            long now = engine().now();
            long[] s = last.get(e.getUUID());
            Object prev = target.get(e.getUUID());
            long[] n;
            if (s != null && java.util.Objects.equals(prev, t) && now < s[0] + window) {
                n = now < s[1] + cooldown ? new long[] {now, s[1], s[2]} : new long[] {now, now, s[2] + 1};
            } else {
                n = new long[] {now, now, 1};
            }
            last.put(e.getUUID(), n);
            target.put(e.getUUID(), t);
            return (int) n[2];
        }
    }

    private static final Streak PLACE = new Streak(40, 0);
    private static final Streak BREAK = new Streak(40, 0);
    private static final Streak INTERACT = new Streak(40, 10);

    // ---- registration ----

    public static void register() {
        UseBlockCallback.EVENT.register(Triggers::onUseBlock);
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (hand == InteractionHand.MAIN_HAND && player instanceof ServerPlayer sp && running()) onInteractEntity(sp, entity);
            return InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (player instanceof ServerPlayer sp && running()) onStartUse(sp, player.getItemInHand(hand));
            return InteractionResult.PASS;
        });
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, be) -> {
            if (player instanceof ServerPlayer sp && running()) onBreak(sp, pos, state);
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (running()) onBeforeHurt(entity, source, amount);
            return true;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (running() && !blocked) onHurt(entity, source, taken);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (running()) onDeath(entity, source);
        });
        EntitySleepEvents.START_SLEEPING.register((entity, pos) -> {
            if (running() && Characters.kind(entity) != null) scripted("oreville_vn_trigger:jbfqfq", entity);
        });
        EntitySleepEvents.STOP_SLEEPING.register((entity, pos) -> {
            if (running() && Characters.kind(entity) != null) scripted("oreville_vn_trigger:maijmx", entity);
        });
        ServerMobEffectEvents.AFTER_ADD.register((effect, entity, context) -> {
            if (running()) onEffect(entity, effect);
        });
        ServerEntityEvents.ALLOW_LOAD.register((entity, level, reason, fromDisk) -> {
            if (running() && !fromDisk) {
                engine().schedule(1, () -> {
                    if (!entity.isRemoved()) onSpawn(entity, reason);
                });
            }
            return true;
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (!running()) return;
            if (entity.getRemovalReason() != null && entity.getRemovalReason().shouldDestroy()) {
                onRemoved(entity, level);
                engine().forget(entity);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (running()) tick(server);
        });
    }

    /** Resets per-server state; call right after the engine starts. */
    public static void engineStarted() {
        CACHE.clear();
        IDLE.clear();
        SNORE.clear();
        HELD.clear();
        HOLD_TIMERS.clear();
        NOTICED.clear();
        LOOKS.clear();
        RIDING.clear();
        LAST_TIME.clear();
        EDGE.clear();
        STILL.clear();
        engine().speech().onStop(Triggers::onLineStopped);
    }

    // ---- scripted triggers (gzhihp): timers the add-on runs from entity files ----

    public static boolean scripted(String id, Entity source) {
        if (!running()) return false;
        List<Rule> rules = engine().rules("gzhihp", r -> id.equals(str(r, "id")) && entityOk(r, "entity", source));
        return fire("gzhihp", Ctx.Event.at(source), rules);
    }

    private static final Map<UUID, Long> IDLE = new HashMap<>();
    private static final Map<UUID, Long> SNORE = new HashMap<>();

    private static void tickIdle(MinecraftServer server) {
        long now = engine().now();
        if (now % 10 != 0) return;
        Set<UUID> seen = new HashSet<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer p : level.players()) {
                for (Entity e : EntityFilter.nearby(level, p.position(), 48, x -> Characters.kind(x) != null)) {
                    if (!seen.add(e.getUUID())) continue;
                    long due = IDLE.computeIfAbsent(e.getUUID(), k -> now + 20L * (19 + ThreadLocalRandom.current().nextInt(19)));
                    if (now >= due) {
                        IDLE.put(e.getUUID(), now + 20L * (19 + ThreadLocalRandom.current().nextInt(19)));
                        String kind = Characters.kind(e);
                        scripted("wandering_trader".equals(kind) ? "oreville_vn_trigger:rfqiru" : "oreville_vn_trigger:vszwnq", e);
                    }
                    if (e instanceof LivingEntity le && le.isSleeping()) {
                        long s = SNORE.computeIfAbsent(e.getUUID(), k -> now + 20L * (10 + ThreadLocalRandom.current().nextInt(3)));
                        if (now >= s) {
                            SNORE.put(e.getUUID(), now + 20L * (10 + ThreadLocalRandom.current().nextInt(3)));
                            scripted("oreville_vn_trigger:ledozp", e);
                        }
                    } else {
                        SNORE.remove(e.getUUID());
                    }
                }
            }
        }
        IDLE.keySet().retainAll(seen);
    }

    // ---- block place (gflotp), including blocks made by tools ----

    /** Called by the block item mixin after a player placed a block. */
    public static void onPlace(ServerPlayer player, BlockPos pos) {
        if (!running()) return;
        ServerLevel level = (ServerLevel) player.level();
        BlockState state = level.getBlockState(pos);
        Ctx.Event ev = blockEvent(level, pos, player);
        ev.put("anbvbc", PLACE.bump(player, null));
        fire("gflotp", ev, engine().rules("gflotp", r -> blockOk(r, state)));
    }

    private static Ctx.Event blockEvent(ServerLevel level, BlockPos pos, ServerPlayer player) {
        Ctx.Event ev = new Ctx.Event(level, Vec3.atCenterOf(pos));
        ev.source = player;
        ev.player = player;
        ev.block = pos.immutable();
        return ev;
    }

    private static List<String> toolBlocks(ItemStack s) {
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        if (id.endsWith("_hoe")) return List.of("minecraft:farmland");
        if (id.endsWith("_shovel")) return List.of("minecraft:dirt_path");
        return switch (id) {
            case "powder_snow_bucket" -> List.of("minecraft:powder_snow");
            case "lava_bucket" -> List.of("minecraft:lava");
            case "water_bucket", "axolotl_bucket", "cod_bucket", "pufferfish_bucket", "salmon_bucket",
                    "tadpole_bucket", "tropical_fish_bucket" -> List.of("minecraft:water");
            case "flint_and_steel", "fire_charge" -> List.of("minecraft:fire", "minecraft:soul_fire", "minecraft:nether_portal");
            default -> null;
        };
    }

    // ---- block interaction (qcqrht, juqvbk) ----

    private static InteractionResult onUseBlock(Player player, net.minecraft.world.level.Level level, InteractionHand hand,
            net.minecraft.world.phys.BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp) || !running()) return InteractionResult.PASS;
        ServerLevel sl = (ServerLevel) level;
        BlockPos pos = hit.getBlockPos();
        BlockState before = sl.getBlockState(pos);
        ItemStack itemBefore = sp.getMainHandItem().copy();
        boolean sneaking = sp.isShiftKeyDown();
        List<String> made = itemBefore.isEmpty() ? null : toolBlocks(itemBefore);
        BlockPos facePos = pos.relative(hit.getDirection());
        BlockState faceBefore = sl.getBlockState(facePos);
        engine().schedule(1, () -> {
            if (sp.isRemoved()) return;
            afterUseBlock(sp, sl, pos, before, itemBefore, sneaking);
            if (made != null) {
                boolean tilled = itemBefore.is(net.minecraft.tags.ItemTags.HOES) || itemBefore.is(net.minecraft.tags.ItemTags.SHOVELS);
                if (!tilled && changedTo(sl, facePos, faceBefore, made)) onPlace(sp, facePos);
                else if (changedTo(sl, pos, before, made)) onPlace(sp, pos);
            }
        });
        return InteractionResult.PASS;
    }

    private static boolean changedTo(ServerLevel level, BlockPos pos, BlockState before, List<String> ids) {
        BlockState now = level.getBlockState(pos);
        if (now == before || now.getBlock() == before.getBlock()) return false;
        return ids.contains(BuiltInRegistries.BLOCK.getKey(now.getBlock()).toString());
    }

    private static void afterUseBlock(ServerPlayer sp, ServerLevel level, BlockPos pos, BlockState before, ItemStack itemBefore,
            boolean sneaking) {
        BlockState now = level.getBlockState(pos);
        ItemStack itemAfter = sp.getMainHandItem();
        int streak = INTERACT.bump(sp, level.dimension().identifier() + "|" + pos.asLong());
        Ctx.Event ev = blockEvent(level, pos, sp);
        ev.item = itemBefore;
        ev.oldState = before;
        ev.put("jjchwj", itemAfter.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(itemAfter.getItem()).toString());
        ev.put("interact_streak", streak);
        fire("qcqrht", ev, engine().rules("qcqrht", r -> {
            if (!blockOk(r, now)) return false;
            JsonElement sneak = r.trigger.get("oesbgd");
            if (sneak != null && sneak.getAsBoolean() != sneaking) return false;
            if (r.trigger.has("ozkift") && r.trigger.get("ozkift").getAsBoolean() && sneaking && !itemAfter.isEmpty()) return false;
            return itemOk(r, "snotuw", itemBefore) && itemOk(r, "tmxxos", itemAfter);
        }));
        if (now.getBlock() instanceof ButtonBlock || before.getBlock() instanceof ButtonBlock) {
            fire("juqvbk", blockEvent(level, pos, sp), engine().rules("juqvbk", r -> blockOk(r, now)));
        }
    }

    // ---- block break (hixdjq) ----

    private static void onBreak(ServerPlayer player, BlockPos pos, BlockState old) {
        Ctx.Event ev = blockEvent((ServerLevel) player.level(), pos, player);
        ev.oldState = old;
        ev.put("jcjmua", BREAK.bump(player, null));
        fire("hixdjq", ev, engine().rules("hixdjq", r -> blockOk(r, old)));
    }

    // ---- items: hold (zjumpi), drop (hxupwy), pick up (ucbutl), use (otcjhq), finish use (xngber) ----

    private static final Map<UUID, ItemStack> HELD = new HashMap<>();
    /** Per player: repeat-rule group key to the tick it next fires. */
    private static final Map<UUID, Map<String, Long>> HOLD_TIMERS = new HashMap<>();

    private static void tickHeld(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            ItemStack now = p.getMainHandItem();
            ItemStack before = HELD.get(p.getUUID());
            if (before == null || !ItemStack.isSameItem(before, now)) {
                HELD.put(p.getUUID(), now.copy());
                if (before != null) onHeldChanged(p, before, now);
            }
            tickHoldTimers(p, now);
        }
        HELD.keySet().removeIf(u -> server.getPlayerList().getPlayer(u) == null);
        HOLD_TIMERS.keySet().removeIf(u -> server.getPlayerList().getPlayer(u) == null);
    }

    private static void onHeldChanged(ServerPlayer p, ItemStack before, ItemStack now) {
        if (now.isEmpty()) return;
        // Rules for the new item that did not already match the old one.
        List<Rule> rules = engine().rules("zjumpi", r -> !r.trigger.has("uqjtfd") && itemOk(r, "items", now)
                && (before.isEmpty() || !itemOk(r, "items", before)));
        Ctx.Event ev = Ctx.Event.at(p);
        ev.item = now.copy();
        fire("zjumpi", ev, rules);
    }

    private static void tickHoldTimers(ServerPlayer p, ItemStack now) {
        long t = engine().now();
        Map<String, Long> timers = HOLD_TIMERS.computeIfAbsent(p.getUUID(), k -> new HashMap<>());
        Map<String, List<Rule>> groups = new HashMap<>();
        for (Rule r : engine().rules("zjumpi")) {
            if (!r.trigger.has("uqjtfd") && !r.trigger.has("ltzihk")) continue;
            groups.computeIfAbsent(num(r, "uqjtfd", num(r, "ltzihk", 0)) + "|" + num(r, "ltzihk", -1), k -> new ArrayList<>()).add(r);
        }
        for (Map.Entry<String, List<Rule>> g : groups.entrySet()) {
            List<Rule> holding = new ArrayList<>();
            for (Rule r : g.getValue()) if (!now.isEmpty() && itemOk(r, "items", now)) holding.add(r);
            Long due = timers.get(g.getKey());
            if (holding.isEmpty()) {
                timers.remove(g.getKey());
                continue;
            }
            Rule first = g.getValue().get(0);
            if (due == null) {
                timers.put(g.getKey(), t + num(first, "uqjtfd", num(first, "ltzihk", 0)));
            } else if (t >= due) {
                int repeat = num(first, "ltzihk", -1);
                timers.put(g.getKey(), repeat < 0 ? Long.MAX_VALUE : t + repeat);
                Ctx.Event ev = Ctx.Event.at(p);
                ev.item = now.copy();
                fire("zjumpi", ev, holding);
            }
        }
    }

    /** Called by the drop mixin. */
    public static void onDrop(ServerPlayer player, ItemEntity item) {
        if (!running() || item == null) return;
        ItemStack stack = item.getItem();
        List<Rule> rules = engine().rules("hxupwy", r -> entityOk(r, "entity", player) && itemOk(r, "items", stack));
        Ctx.Event ev = Ctx.Event.at(player);
        ev.dropper = player;
        ev.target = item;
        ev.item = stack.copy();
        fire("hxupwy", ev, rules);
    }

    /** Called by the pickup mixins with a copy of the stack taken. */
    public static void onPickup(LivingEntity taker, ItemStack stack, Entity thrower) {
        if (!running() || stack.isEmpty()) return;
        List<Rule> rules = engine().rules("ucbutl", r -> entityOk(r, "entity", taker) && itemOk(r, "items", stack));
        if (rules.isEmpty()) return;
        engine().schedule(1, () -> {
            if (taker.isRemoved()) return;
            Ctx.Event ev = Ctx.Event.at(taker);
            ev.dropper = thrower;
            ev.item = stack;
            fire("ucbutl", ev, rules);
        });
    }

    private static final Map<UUID, Object[]> LAST_USE = new HashMap<>();

    private static void onStartUse(ServerPlayer p, ItemStack stack) {
        if (stack.isEmpty()) return;
        long t = engine().now();
        Object[] last = LAST_USE.put(p.getUUID(), new Object[] {t, stack.getItem()});
        if (last != null && last[1] == stack.getItem() && t - (long) last[0] <= 2) return;
        Ctx.Event ev = Ctx.Event.at(p);
        ev.item = stack.copy();
        fire("otcjhq", ev, engine().rules("otcjhq", r -> itemOk(r, "items", stack)));
    }

    /** Called by the finish-using mixin. */
    public static void onFinishUse(LivingEntity e, ItemStack stack) {
        if (!running() || !(e instanceof ServerPlayer p)) return;
        Ctx.Event ev = Ctx.Event.at(p);
        ev.item = stack;
        fire("xngber", ev, engine().rules("xngber", r -> itemOk(r, "items", stack)));
    }

    // ---- entity interaction (mmeaza) ----

    private static void onInteractEntity(ServerPlayer player, Entity target) {
        ItemStack held = player.getMainHandItem().copy();
        List<Rule> rules = engine().rules("mmeaza", r -> entityOk(r, "target", target) && itemOk(r, "items", held));
        if (rules.isEmpty()) return;
        engine().schedule(1, () -> {
            if (player.isRemoved() || target.isRemoved()) return;
            Ctx.Event ev = Ctx.Event.at(target);
            ev.target = target;
            ev.player = player;
            ev.item = held;
            fire("mmeaza", ev, rules);
        });
    }

    // ---- damage (gngwwj, qcdvsy) and death (vqxjss) ----

    /** Bedrock damage cause names, as the rules spell them. */
    static String cause(DamageSource s) {
        if (s.is(DamageTypes.PLAYER_ATTACK) || s.is(DamageTypes.MOB_ATTACK) || s.is(DamageTypes.MOB_ATTACK_NO_AGGRO)) return "entity_attack";
        if (s.is(DamageTypes.ARROW) || s.is(DamageTypes.TRIDENT) || s.is(DamageTypes.MOB_PROJECTILE) || s.is(DamageTypes.THROWN)
                || s.is(DamageTypes.FIREBALL) || s.is(DamageTypes.WITHER_SKULL)) return "projectile";
        if (s.is(DamageTypes.FALL)) return "fall";
        if (s.is(DamageTypes.DROWN)) return "drowning";
        if (s.is(DamageTypes.IN_FIRE) || s.is(DamageTypes.CAMPFIRE)) return "fire";
        if (s.is(DamageTypes.ON_FIRE)) return "fire_tick";
        if (s.is(DamageTypes.LAVA)) return "lava";
        if (s.is(DamageTypes.HOT_FLOOR)) return "magma";
        if (s.is(DamageTypes.MAGIC) || s.is(DamageTypes.INDIRECT_MAGIC)) return "magic";
        if (s.is(DamageTypes.WITHER)) return "wither";
        if (s.is(DamageTypes.STARVE)) return "starve";
        if (s.is(DamageTypes.IN_WALL)) return "suffocation";
        if (s.is(DamageTypes.CACTUS) || s.is(DamageTypes.SWEET_BERRY_BUSH)) return "contact";
        if (s.is(DamageTypes.LIGHTNING_BOLT)) return "lightning";
        if (s.is(DamageTypes.EXPLOSION) || s.is(DamageTypes.PLAYER_EXPLOSION)) return "entity_explosion";
        if (s.is(DamageTypes.FREEZE)) return "freezing";
        if (s.is(DamageTypes.FALLING_BLOCK) || s.is(DamageTypes.FALLING_ANVIL)) return "falling_block";
        if (s.is(DamageTypes.FALLING_STALACTITE)) return "stalactite";
        if (s.is(DamageTypes.STALAGMITE)) return "stalagmite";
        if (s.is(DamageTypes.FLY_INTO_WALL)) return "fly_into_wall";
        if (s.is(DamageTypes.FELL_OUT_OF_WORLD)) return "void";
        if (s.is(DamageTypes.THORNS)) return "thorns";
        if (s.is(DamageTypes.SONIC_BOOM)) return "sonic_boom";
        if (s.is(DamageTypes.DRAGON_BREATH)) return "magic";
        return "none";
    }

    private static Ctx.Event hurtEvent(LivingEntity e, DamageSource s, float damage) {
        Ctx.Event ev = Ctx.Event.at(e);
        Entity attacker = s.getEntity();
        Entity direct = s.getDirectEntity();
        ev.attacker = attacker;
        if (direct instanceof Projectile) ev.projectile = direct;
        ev.put("cause", cause(s));
        ev.put("damage", (double) damage);
        if (attacker != null) ev.put("nkanud", Characters.typeId(attacker));
        if (direct instanceof Projectile) ev.put("fttaym", Characters.typeId(direct));
        return ev;
    }

    private static final Map<UUID, Entity> LEASH_BEFORE = new HashMap<>();

    private static void onBeforeHurt(LivingEntity e, DamageSource s, float amount) {
        if (e instanceof net.minecraft.world.entity.Leashable l && l.getLeashHolder() != null) LEASH_BEFORE.put(e.getUUID(), l.getLeashHolder());
        List<Rule> rules = engine().rules("gngwwj", r -> "whtnlf".equals(str(r, "fysqqk")) && entityOk(r, "entity", e));
        if (rules.isEmpty()) return;
        Ctx.Event ev = hurtEvent(e, s, amount);
        engine().schedule(1, () -> {
            if (!e.isRemoved()) fire("gngwwj", ev, rules);
        });
    }

    private static final Map<String, Integer> CALM_TIMERS = new HashMap<>();

    private static void onHurt(LivingEntity e, DamageSource s, float damage) {
        EntityState.set(e, "jfzicn", engine().now());
        SpeechManager speech = engine().speech();
        if (speech.isSpeaking(e)) {
            var cur = speech.current(e);
            if (cur == null || !cur.tags().containsKey("noDamageCancel")) speech.stop(e, SpeechManager.StopReason.INTERRUPTED);
        }
        Ctx.Event ev = hurtEvent(e, s, damage);
        fire("gngwwj", ev, engine().rules("gngwwj", r -> !"whtnlf".equals(str(r, "fysqqk")) && entityOk(r, "entity", e)));

        // Calm-down lines: restart a per-entity timer on every hit.
        String cause = cause(s);
        Map<String, List<Rule>> calm = new HashMap<>();
        for (Rule r : engine().rules("qcdvsy")) {
            if (!entityOk(r, "entity", e)) continue;
            List<String> causes = r.trigger.has("aajkjf") ? Conditions.strings(r.trigger.get("aajkjf")) : null;
            if (causes != null && !causes.contains(cause)) continue;
            calm.computeIfAbsent(num(r, "nhliie", 100) + "|" + causes, k -> new ArrayList<>()).add(r);
        }
        for (Map.Entry<String, List<Rule>> g : calm.entrySet()) {
            String key = g.getKey() + "|" + e.getUUID();
            int stamp = CALM_TIMERS.merge(key, 1, Integer::sum);
            int delay = num(g.getValue().get(0), "nhliie", 100);
            engine().schedule(delay, () -> {
                if (CALM_TIMERS.getOrDefault(key, -1) != stamp) return;
                CALM_TIMERS.remove(key);
                if (!e.isRemoved() && e.isAlive()) fire("qcdvsy", ev, g.getValue());
            });
        }
    }

    private static void onDeath(LivingEntity e, DamageSource s) {
        Ctx.Event ev = hurtEvent(e, s, 0);
        ev.leashHolder = LEASH_BEFORE.remove(e.getUUID());
        fire("vqxjss", ev, engine().rules("vqxjss", r -> entityOk(r, "entity", e)));
        engine().speech().stop(e, SpeechManager.StopReason.INTERRUPTED);
    }

    // ---- effects (zonzhl), spawn (twespm), removal (nnupsf) ----

    private static void onEffect(LivingEntity e, net.minecraft.world.effect.MobEffectInstance effect) {
        String id = effect.getEffect().unwrapKey().map(k -> k.identifier().getPath()).orElse("");
        List<Rule> rules = engine().rules("zonzhl", r -> entityOk(r, "entity", e)
                && (!r.trigger.has("effects") || Conditions.strings(r.trigger.get("effects")).stream().anyMatch(x -> Ids.effect(x).equals(id))));
        if (rules.isEmpty()) return;
        Ctx.Event ev = Ctx.Event.at(e);
        ev.put("effect", id);
        ev.put("amplifier", effect.getAmplifier());
        ev.put("duration", effect.getDuration());
        fire("zonzhl", ev, rules);
    }

    private static void onSpawn(Entity e, EntitySpawnReason reason) {
        String cause = reason == EntitySpawnReason.BREEDING ? "Born" : "Spawned";
        List<Rule> rules = engine().rules("twespm", r -> entityOk(r, "entity", e)
                && (!r.trigger.has("aajkjf") || Conditions.strings(r.trigger.get("aajkjf")).contains(cause)));
        if (rules.isEmpty()) return;
        Ctx.Event ev = Ctx.Event.at(e);
        if (e instanceof ItemEntity ie) ev.item = ie.getItem().copy();
        ev.put("cause", cause);
        fire("twespm", ev, rules);
    }

    private static void onRemoved(Entity e, ServerLevel level) {
        List<Rule> rules = engine().rules("nnupsf", r -> entityOk(r, "entity", e));
        if (rules.isEmpty()) return;
        Ctx.Event ev = new Ctx.Event(level, e.position());
        if (e instanceof Projectile p && p.getOwner() instanceof ServerPlayer sp) ev.player = sp;
        ev.put("typeId", Characters.typeId(e));
        engine().schedule(1, () -> fire("nnupsf", ev, rules));
    }

    // ---- trading (gisiuv) and level up (zpjhvk) ----

    private static final Set<UUID> TRADED = new HashSet<>();

    /** Called by the trading mixin when a player opens or closes trading. */
    public static void onTrading(AbstractVillager villager, Player opened, Player closed) {
        if (!running()) return;
        if (opened instanceof ServerPlayer sp) {
            TRADED.remove(villager.getUUID());
            trade(villager, sp, "wkaoep", false);
        } else if (closed instanceof ServerPlayer sp) {
            trade(villager, sp, "xgrdbg", TRADED.remove(villager.getUUID()));
        }
    }

    public static void onTraded(AbstractVillager villager) {
        TRADED.add(villager.getUUID());
    }

    private static void trade(AbstractVillager villager, ServerPlayer player, String phase, boolean traded) {
        List<Rule> rules = engine().rules("gisiuv", r -> phase.equals(str(r, "fysqqk")));
        if (rules.isEmpty()) return;
        var cur = engine().speech().current(villager);
        if (cur != null) for (Rule r : rules) if (lines(r).contains(cur.id())) return;
        Ctx.Event ev = Ctx.Event.at(villager);
        ev.player = player;
        ev.put("dahgpa", traded);
        fire("gisiuv", ev, rules);
    }

    private static Set<String> lines(Rule r) {
        Set<String> s = new HashSet<>();
        if (r.anyLines != null) s.addAll(r.anyLines);
        if (r.adultLines != null) s.addAll(r.adultLines);
        if (r.specialLines != null) s.addAll(r.specialLines);
        return s;
    }

    /** Called by the villager mixin after a profession level up. */
    public static void onLevelUp(Villager v, int from, int to) {
        if (!running()) return;
        ServerPlayer p = nearestPlayer(v);
        if (p == null) return;
        Ctx.Event ev = Ctx.Event.at(v);
        ev.player = p;
        ev.put("ruvqte", from);
        ev.put("ppxaqq", to);
        ev.put("irirso", to - from);
        fire("zpjhvk", ev, engine().rules("zpjhvk"));
    }

    private static ServerPlayer nearestPlayer(Entity e) {
        ServerPlayer best = null;
        double bestD = Double.MAX_VALUE;
        for (ServerPlayer p : ((ServerLevel) e.level()).players()) {
            double d = p.distanceToSqr(e);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    // ---- raid (woufbi), game mode (kijpqi), dialog stopped (ynhchf) ----

    public static void onRaid(ServerPlayer p) {
        if (!running() || p.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return;
        fire("woufbi", Ctx.Event.at(p), engine().rules("woufbi"));
    }

    static String gameMode(GameType t) {
        return switch (t) {
            case SURVIVAL -> "Survival";
            case CREATIVE -> "Creative";
            case ADVENTURE -> "Adventure";
            case SPECTATOR -> "Spectator";
        };
    }

    public static void onGameMode(ServerPlayer p, GameType from, GameType to) {
        if (!running() || from == to) return;
        String f = gameMode(from);
        String t = gameMode(to);
        Ctx.Event ev = Ctx.Event.at(p);
        ev.put("from", f);
        ev.put("to", t);
        fire("kijpqi", ev, engine().rules("kijpqi", r ->
                (!r.trigger.has("to") || Conditions.strings(r.trigger.get("to")).contains(t))
                        && (!r.trigger.has("from") || Conditions.strings(r.trigger.get("from")).contains(f))));
    }

    private static void onLineStopped(SpeechManager.StopEvent ev) {
        if (ev.entity().isRemoved()) return;
        List<Rule> rules = engine().rules("ynhchf", r -> {
            if (!Conditions.strings(r.trigger.get("qcfglm")).contains(ev.set().id())) return false;
            return !r.trigger.has("variant") || r.trigger.get("variant").getAsInt() == ev.variant();
        });
        if (rules.isEmpty()) return;
        Ctx.Event e = Ctx.Event.at(ev.entity());
        e.put("uzmpdx", ev.set().id());
        e.put("variant", ev.variant());
        e.put("reason", ev.reason().name().toLowerCase(java.util.Locale.ROOT));
        // Run after the stop finished so the speaker counts as free.
        engine().schedule(1, () -> fire("ynhchf", e, rules));
    }

    // ---- polled triggers ----

    private static void tick(MinecraftServer server) {
        long t = engine().now();
        tickIdle(server);
        tickHeld(server);
        if (t % 60 == 0) tickProximity(server);
        tickPeriodic(server, t);
        tickPlayerStates(server, t);
        if (t % 10 == 0) tickLooking(server);
        tickRiding(server, t);
        tickTimeSkip(server, t);
    }

    // drbwzy: speakers notice entities near them.

    private static final Map<String, Long> NOTICED = new HashMap<>();

    private static void tickProximity(MinecraftServer server) {
        List<Rule> rules = engine().rules("drbwzy");
        if (rules.isEmpty()) return;
        long now = engine().now();
        double maxDist = 0;
        for (Rule r : rules) maxDist = Math.max(maxDist, num(r, "distance", 8));
        Set<UUID> done = new HashSet<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer p : level.players()) {
                for (Entity speaker : EntityFilter.nearby(level, p.position(), 64,
                        x -> Characters.hasFamily(x, "brlgoc") && !"wandering_trader".equals(Characters.kind(x)))) {
                    if (!done.add(speaker.getUUID())) continue;
                    List<Rule> mine = new ArrayList<>();
                    for (Rule r : rules) if (entityOk(r, "lowsfy", speaker)) mine.add(r);
                    if (mine.isEmpty()) continue;
                    noticeAround(level, speaker, mine, maxDist, now);
                }
            }
        }
        NOTICED.values().removeIf(at -> now - at > 20 * 60 * 10);
    }

    private static void noticeAround(ServerLevel level, Entity speaker, List<Rule> rules, double maxDist, long now) {
        List<Entity> around = EntityFilter.nearby(level, speaker.position(), maxDist, x -> x != speaker);
        // Crowd rules: enough matching entities around at once.
        for (Rule r : rules) {
            int need = num(r, "gemqdb", 1);
            if (need <= 1) continue;
            String key = speaker.getUUID() + "|crowd:" + r.id;
            if (noticedRecently(key, num(r, "vkedwt", 6000), now)) continue;
            double dist = num(r, "distance", 8);
            List<Entity> match = new ArrayList<>();
            for (Entity e : around) if (speaker.distanceTo(e) <= dist && entityOk(r, "entity", e)) match.add(e);
            if (match.size() < need) continue;
            boolean los = !r.trigger.has("npbsmw") || r.trigger.get("npbsmw").getAsBoolean();
            if (los && !lineOfSight(speaker, match.get(0))) continue;
            if (fire("drbwzy", proximityEvent(speaker, match.get(0), speaker.distanceTo(match.get(0)), match.size()), List.of(r))) {
                NOTICED.put(key, now);
                return;
            }
        }
        int tried = 0;
        for (Entity other : around) {
            double d = speaker.distanceTo(other);
            List<Rule> ok = new ArrayList<>();
            Boolean sight = null;
            String key = speaker.getUUID() + "|" + other.getUUID();
            for (Rule r : rules) {
                if (num(r, "gemqdb", 1) > 1) continue;
                if (d > num(r, "distance", 8) || !entityOk(r, "entity", other)) continue;
                if (noticedRecently(key, num(r, "vkedwt", 6000), now)) continue;
                boolean los = !r.trigger.has("npbsmw") || r.trigger.get("npbsmw").getAsBoolean();
                if (los) {
                    if (sight == null) sight = lineOfSight(speaker, other);
                    if (!sight) continue;
                }
                ok.add(r);
            }
            if (ok.isEmpty()) continue;
            if (fire("drbwzy", proximityEvent(speaker, other, d, 1), ok)) {
                NOTICED.put(key, now);
                return;
            }
            if (++tried >= 8) return;
        }
    }

    private static boolean noticedRecently(String key, int cooldown, long now) {
        Long at = NOTICED.get(key);
        return at != null && now - at < cooldown;
    }

    private static Ctx.Event proximityEvent(Entity speaker, Entity other, double distance, int count) {
        Ctx.Event ev = Ctx.Event.at(speaker);
        ev.target = other;
        ev.player = other instanceof ServerPlayer sp ? sp : null;
        ev.put("distance", distance);
        ev.put("count", count);
        return ev;
    }

    private static boolean lineOfSight(Entity a, Entity b) {
        Vec3 from = a.getEyePosition();
        Vec3 to = b.getEyePosition();
        double d = from.distanceTo(to);
        if (d <= 0.5) return true;
        Vec3 end = from.add(to.subtract(from).normalize().scale(d - 0.5));
        return a.level().clip(new net.minecraft.world.level.ClipContext(from, end, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, a)).getType() != net.minecraft.world.phys.HitResult.Type.BLOCK;
    }

    // zrkhry: checks on entities near players every N ticks.

    private static void tickPeriodic(MinecraftServer server, long t) {
        List<Rule> rules = engine().rules("zrkhry");
        if (rules.isEmpty()) return;
        Map<String, List<Rule>> groups = new HashMap<>();
        for (Rule r : rules) groups.computeIfAbsent(num(r, "acuundticks", 20) + "|" + r.trigger.get("entity"), k -> new ArrayList<>()).add(r);
        for (List<Rule> g : groups.values()) {
            int every = num(g.get(0), "acuundticks", 20);
            int radius = 0;
            for (Rule r : g) radius = Math.max(radius, num(r, "pjchlx", 16));
            Set<UUID> seen = new HashSet<>();
            for (ServerLevel level : server.getAllLevels()) {
                for (ServerPlayer p : level.players()) {
                    for (Entity e : EntityFilter.nearby(level, p.position(), radius, x -> entityOk(g.get(0), "entity", x, "minecraft:villager"))) {
                        if (!seen.add(e.getUUID())) continue;
                        // Spread entities over the interval like the add-on does.
                        if (Math.floorMod(e.getUUID().hashCode(), every) != t % every) continue;
                        double d = e.distanceTo(p);
                        List<Rule> ok = new ArrayList<>();
                        Ctx.Event ev = Ctx.Event.at(e);
                        ev.player = p;
                        for (Rule r : g) {
                            if (d > num(r, "pjchlx", 16)) continue;
                            Conditions.Condition c = triggerConditions(r);
                            if (c != null && !c.test(new Ctx(ev, e, null))) continue;
                            ok.add(r);
                        }
                        fire("zrkhry", ev, ok);
                    }
                }
            }
        }
    }

    // yebbny: player state polling with rising edges and "standing still" timers.

    private static final Map<String, Boolean> EDGE = new HashMap<>();
    private static final Map<String, Object[]> STILL = new HashMap<>();

    private static void tickPlayerStates(MinecraftServer server, long t) {
        List<Rule> rules = engine().rules("yebbny");
        if (rules.isEmpty()) return;
        Map<Integer, List<Rule>> byInterval = new HashMap<>();
        for (Rule r : rules) byInterval.computeIfAbsent(num(r, "acuundticks", 20), k -> new ArrayList<>()).add(r);
        for (Map.Entry<Integer, List<Rule>> g : byInterval.entrySet()) {
            int every = Math.max(1, g.getKey());
            if (t % every != 0) continue;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                String stillKey = every + "|" + p.getUUID();
                Object[] still = STILL.get(stillKey);
                if (still == null || !((Vec3) still[0]).equals(p.position())) STILL.put(stillKey, new Object[] {p.position(), t});
                Ctx.Event ev = Ctx.Event.at(p);
                List<Rule> ok = new ArrayList<>();
                for (Rule r : g.getValue()) {
                    if (r.trigger.has("dhqove")) {
                        Object[] s = STILL.get(stillKey);
                        if (t - (long) s[1] < num(r, "dhqove", 0)) continue;
                    }
                    Conditions.Condition c = triggerConditions(r);
                    boolean pass = c == null || c.test(new Ctx(ev, p, null));
                    if ("wddfeq".equals(str(r, "edge"))) {
                        String key = r.id + "|" + p.getUUID();
                        Boolean prev = EDGE.put(key, pass);
                        pass = pass && Boolean.FALSE.equals(prev);
                    }
                    if (pass) ok.add(r);
                }
                fire("yebbny", ev, ok);
            }
        }
    }

    // xafjya: a player keeps looking at a villager.

    private record Look(UUID villager, long since) {}

    private static final Map<String, Look> LOOKS = new HashMap<>();
    private static int lookTick;

    private static void tickLooking(MinecraftServer server) {
        List<Rule> rules = engine().rules("xafjya");
        if (rules.isEmpty()) return;
        boolean scan = lookTick++ % 4 == 0;
        long now = engine().now();
        for (Rule r : rules) {
            double dist = r.trigger.has("ddapmb") ? r.trigger.get("ddapmb").getAsDouble() : 8;
            double dot = r.trigger.has("xuwjce") ? r.trigger.get("xuwjce").getAsDouble() : 0.97;
            int need = num(r, "kwklil", 100);
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                String key = r.id + "|" + p.getUUID();
                Look look = LOOKS.get(key);
                if (look != null) {
                    Entity v = ((ServerLevel) p.level()).getEntity(look.villager());
                    if (v == null || p.isSpectator() || !Conditions.looksAt(p, v, dot, dist)) {
                        LOOKS.remove(key);
                    } else if (now - look.since() >= need) {
                        LOOKS.remove(key);
                        Ctx.Event ev = Ctx.Event.at(v);
                        ev.player = p;
                        ev.put("ylwurq", true);
                        fire("xafjya", ev, List.of(r));
                    }
                } else if (scan && !p.isSpectator()) {
                    for (Entity v : EntityFilter.nearby((ServerLevel) p.level(), p.position(), dist, x -> Characters.hasFamily(x, "brlgoc"))) {
                        if (Conditions.looksAt(p, v, dot, dist)) {
                            LOOKS.put(key, new Look(v.getUUID(), now));
                            break;
                        }
                    }
                }
            }
        }
    }

    // ksburz: villagers riding boats and minecarts.

    private static final Map<String, String> RIDING = new HashMap<>();

    private static void tickRiding(MinecraftServer server, long t) {
        List<Rule> rules = engine().rules("ksburz");
        if (rules.isEmpty()) return;
        Map<Integer, List<Rule>> byInterval = new HashMap<>();
        for (Rule r : rules) byInterval.computeIfAbsent(num(r, "acuundticks", 80), k -> new ArrayList<>()).add(r);
        for (Map.Entry<Integer, List<Rule>> g : byInterval.entrySet()) {
            if (t % Math.max(1, g.getKey()) != 0) continue;
            Set<String> seen = new HashSet<>();
            for (ServerLevel level : server.getAllLevels()) {
                for (ServerPlayer p : level.players()) {
                    for (Entity e : EntityFilter.nearby(level, p.position(), 64, x -> x.getVehicle() != null && Characters.kind(x) != null)) {
                        String key = g.getKey() + "|" + e.getUUID();
                        if (!seen.add(key)) continue;
                        Entity vehicle = e.getVehicle();
                        String kind = vehicle instanceof AbstractBoat ? "boat" : vehicle instanceof AbstractMinecart ? "minecart" : null;
                        if (kind == null) continue;
                        String prev = RIDING.put(key, kind);
                        String phase = kind.equals(prev) ? "riding" : "wvsevm";
                        List<Rule> ok = new ArrayList<>();
                        for (Rule r : g.getValue()) {
                            String f = str(r, "fysqqk");
                            if (!kind.equals(str(r, "bsgbes")) || !(f == null || "any".equals(f) || phase.equals(f))) continue;
                            if (!entityOk(r, "rider", e, "minecraft:villager")) continue;
                            ok.add(r);
                        }
                        Ctx.Event ev = Ctx.Event.at(e);
                        ev.target = vehicle;
                        ev.put("fysqqk", phase);
                        fire("ksburz", ev, ok);
                    }
                }
            }
            RIDING.keySet().removeIf(k -> k.startsWith(g.getKey() + "|") && !seen.contains(k));
        }
    }

    // ebammx: time jumped forward (sleeping through the night, /time).

    private static final Map<Integer, Long> LAST_TIME = new HashMap<>();

    private static void tickTimeSkip(MinecraftServer server, long t) {
        List<Rule> rules = engine().rules("ebammx");
        if (rules.isEmpty()) return;
        Map<Integer, List<Rule>> byInterval = new HashMap<>();
        for (Rule r : rules) byInterval.computeIfAbsent(num(r, "acuundticks", 25), k -> new ArrayList<>()).add(r);
        long time = Math.floorMod(server.overworld().getOverworldClockTime(), 24000L);
        for (Map.Entry<Integer, List<Rule>> g : byInterval.entrySet()) {
            if (t % Math.max(1, g.getKey()) != 0) continue;
            Long prev = LAST_TIME.put(g.getKey(), time);
            long delta = prev == null ? 0 : Math.min(Math.abs(time - prev), 24000 - Math.abs(time - prev));
            List<Rule> ok = new ArrayList<>();
            for (Rule r : g.getValue()) if (delta > num(r, "yrcdck", 4000)) ok.add(r);
            if (ok.isEmpty()) continue;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                Ctx.Event ev = Ctx.Event.at(p);
                ev.put("delta", delta);
                fire("ebammx", ev, ok);
            }
        }
    }
}

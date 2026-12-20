package dev.villagernews.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.addon.AddonData;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The add-on's rule conditions, ported one by one. Each condition reads its options from the
 * rule JSON; {@code zdmejd: true} negates it and {@code tnpikf} picks which entity it tests
 * (the candidate speaker by default). Unknown condition types fail, so a rule we cannot
 * evaluate never fires.
 */
public final class Conditions {
    private Conditions() {}

    @FunctionalInterface
    public interface Condition {
        boolean test(Ctx ctx);
    }

    public static final Condition TRUE = c -> true;

    private static final Set<String> UNKNOWN_REPORTED = new HashSet<>();

    public static Condition all(JsonElement list, AddonData data) {
        if (list == null || list.isJsonNull() || list.getAsJsonArray().isEmpty()) return TRUE;
        List<Condition> cs = new ArrayList<>();
        for (JsonElement e : list.getAsJsonArray()) cs.add(create(e.getAsJsonObject(), data));
        return ctx -> {
            for (Condition c : cs) if (!c.test(ctx)) return false;
            return true;
        };
    }

    public static Condition create(JsonObject o, AddonData data) {
        String type = o.get("type").getAsString();
        boolean negate = bool(o, "zdmejd");
        Condition c = build(type, o, data);
        if (c == null) {
            synchronized (UNKNOWN_REPORTED) {
                if (UNKNOWN_REPORTED.add(type)) {
                    org.slf4j.LoggerFactory.getLogger("VillagerNews/Rules").debug("Unsupported condition type {}", type);
                }
            }
            return ctx -> false;
        }
        return negate ? ctx -> !c.test(ctx) : c;
    }

    /** Wraps a test on the condition's target entity; no entity means false. */
    private static Condition onEntity(JsonObject o, EntityTest t) {
        String name = str(o, "tnpikf", "cqiayc");
        return ctx -> {
            Entity e = ctx.entity(name);
            return e != null && t.test(e, ctx);
        };
    }

    @FunctionalInterface
    private interface EntityTest {
        boolean test(Entity e, Ctx ctx);
    }

    private static Condition build(String type, JsonObject o, AddonData data) {
        switch (type) {
            case "byrbib": {
                List<String> states = strings(o.get("states"));
                return onEntity(o, (e, c) -> {
                    for (String s : states) if (state(e, s)) return true;
                    return false;
                });
            }
            case "xkolet": {
                String key = str(o, "key", "");
                List<JsonElement> values = list(o.get("values"));
                return onEntity(o, (e, c) -> {
                    Object v = EntityState.get(e, key);
                    for (JsonElement want : values) if (eq(want, v)) return true;
                    return false;
                });
            }
            case "nsgqiv": {
                EquipmentSlot slot = slot(str(o, "slot", "Mainhand"));
                Double min = dbl(o, "dyydiu");
                Double max = dbl(o, "zvhrjp");
                return onEntity(o, (e, c) -> {
                    if (!(e instanceof LivingEntity le)) return false;
                    ItemStack s = le.getItemBySlot(slot);
                    if (s.isEmpty() || s.getMaxDamage() <= 0) return false;
                    return range((double) s.getDamageValue() / s.getMaxDamage(), min, max);
                });
            }
            case "eimxge": {
                EntityFilter rider = EntityFilter.of(o.get("rider"), data);
                Double min = dbl(o, "gemqdb");
                Double max = dbl(o, "cdfqin");
                String store = str(o, "erdgpr", null);
                return onEntity(o, (e, c) -> {
                    List<Entity> riders = new ArrayList<>();
                    for (Entity p : e.getPassengers()) if (rider == null || rider.matches(p)) riders.add(p);
                    if (store != null) {
                        for (Entity p : riders) if (p != c.speaker) {
                            c.names.put(store, p);
                            break;
                        }
                    }
                    return range(riders.size(), min == null ? 1.0 : min, max);
                });
            }
            case "gcfsvg":
                // Per-villager "may talk" flag, on unless turned off.
                return onEntity(o, (e, c) -> !(EntityState.get(e, "p:gcfsvg") instanceof Boolean b) || b);
            case "mlxeez": {
                List<String> allowed = o.has("alurcr") ? strings(o.get("alurcr")) : null;
                return onEntity(o, (e, c) -> {
                    Object cos = EntityState.get(e, "p:mlxeez");
                    if (!(cos instanceof String s) || s.isEmpty()) return false;
                    return allowed == null || allowed.contains(s);
                });
            }
            case "cgyafh": {
                IdFilter block = IdFilter.of(o.get("block"), "block", data);
                return onEntity(o, (e, c) -> block.matches(blockSubject(e.level().getBlockState(e.getOnPos()))));
            }
            case "zqxavn": {
                IdFilter block = IdFilter.of(o.get("block"), "block", data);
                double dist = num(o, "ddapmb", 5);
                String store = str(o, "erdgpr", null);
                return onEntity(o, (e, c) -> {
                    BlockPos hit = lookedAtBlock(e, dist);
                    if (hit == null || !block.matches(blockSubject(e.level().getBlockState(hit)))) return false;
                    if (store != null) c.names.put(store, Vec3.atCenterOf(hit));
                    return true;
                });
            }
            case "dxtgfh": {
                IdFilter block = IdFilter.of(o.get("block"), "block", data);
                List<int[]> boxes = new ArrayList<>();
                int maxH = 0;
                int maxV = 0;
                for (JsonElement b : o.getAsJsonArray("wyaban")) {
                    JsonArray a = b.getAsJsonArray();
                    int h = a.get(0).getAsInt();
                    int v = a.get(1).getAsInt();
                    boxes.add(new int[] {h, v});
                    maxH = Math.max(maxH, h);
                    maxV = Math.max(maxV, v);
                }
                String store = str(o, "erdgpr", null);
                String target = str(o, "tnpikf", null);
                int fh = maxH;
                int fv = maxV;
                return ctx -> {
                    Entity te = target == null ? null : ctx.entity(target);
                    Vec3 base = te != null ? te.position() : ctx.event.pos;
                    Level level = te != null ? te.level() : ctx.event.level;
                    if (base == null || level == null) return false;
                    BlockPos origin = BlockPos.containing(base);
                    BlockPos best = null;
                    double bestD = Double.MAX_VALUE;
                    for (BlockPos p : BlockPos.betweenClosed(origin.offset(-fh, -fv, -fh), origin.offset(fh, fv, fh))) {
                        int dx = Math.abs(p.getX() - origin.getX());
                        int dy = Math.abs(p.getY() - origin.getY());
                        int dz = Math.abs(p.getZ() - origin.getZ());
                        boolean inside = false;
                        for (int[] b : boxes) if (dx <= b[0] && dz <= b[0] && dy <= b[1]) inside = true;
                        if (!inside) continue;
                        double d = dx * dx + dy * dy + dz * dz;
                        if (d >= bestD) continue;
                        if (block.matches(blockSubject(level.getBlockState(p)))) {
                            best = p.immutable();
                            bestD = d;
                        }
                    }
                    if (best != null && store != null) ctx.names.put(store, Vec3.atCenterOf(best));
                    return best != null;
                };
            }
            case "rpryrm": {
                String to = str(o, "to", "location");
                double cos = Math.cos(Math.toRadians(num(o, "bhktof", 90) / 2));
                return onEntity(o, (e, c) -> {
                    Vec3 t = c.position(to);
                    if (t == null) return false;
                    Vec3 d = t.subtract(e.position());
                    double len = d.length();
                    return len > 0 && e.getViewVector(1).dot(d) / len >= cos;
                });
            }
            case "ymmiua": {
                int radius = (int) num(o, "radius", 1);
                double view = num(o, "wtngmw", 3);
                return onEntity(o, (e, c) -> {
                    if (!(e instanceof Villager v)) return false;
                    var block = workstation(v);
                    if (block == null) return false;
                    BlockPos looked = lookedAtBlock(e, view);
                    if (looked != null && e.level().getBlockState(looked).is(block)) return true;
                    BlockPos o2 = e.blockPosition();
                    for (BlockPos p : BlockPos.betweenClosed(o2.offset(-radius, -1, -radius), o2.offset(radius, 1, radius))) {
                        if (e.level().getBlockState(p).is(block)) return true;
                    }
                    return false;
                });
            }
            case "panmac": {
                IdFilter block = IdFilter.of(o.get("block"), "block", data);
                boolean old = "whtnlf".equals(str(o, "gomtbu", null));
                JsonObject states = o.has("states") ? o.getAsJsonObject("states") : new JsonObject();
                return ctx -> {
                    BlockState s = old ? ctx.event.oldState
                            : ctx.event.block != null ? ctx.event.level.getBlockState(ctx.event.block) : null;
                    if (s == null) return false;
                    if (block != null && !block.matches(blockSubject(s))) return false;
                    for (Map.Entry<String, JsonElement> st : states.entrySet()) {
                        if (!stateMatches(s, st.getKey(), st.getValue())) return false;
                    }
                    return true;
                };
            }
            case "eahvzb": {
                IdFilter block = IdFilter.of(o.get("block"), "block", data);
                return ctx -> {
                    if (ctx.event.block == null) return false;
                    Level l = ctx.event.level;
                    BlockPos p = ctx.event.block;
                    return wall(l, p, block, true) || wall(l, p, block, false);
                };
            }
            case "khaorq": {
                IdFilter item = IdFilter.of(o.get("item"), "item", data);
                return ctx -> {
                    if (ctx.event.block == null) return false;
                    if (!(ctx.event.level.getBlockEntity(ctx.event.block) instanceof JukeboxBlockEntity jb)) return false;
                    ItemStack rec = jb.getTheItem();
                    return !rec.isEmpty() && (item == null || item.matches(itemSubject(rec)));
                };
            }
            case "rvirvh": {
                EntityFilter f = EntityFilter.of(o.get("entity"), data);
                return onEntity(o, (e, c) -> f.matches(e));
            }
            case "is_baby":
                return onEntity(o, (e, c) -> Characters.isBaby(e));
            case "sjvcmt": {
                List<String> inc = o.has("lkntla") ? strings(o.get("lkntla")) : null;
                List<String> exc = strings(o.get("pjatnc"));
                return onEntity(o, (e, c) -> {
                    String p = profession(e);
                    if (p == null) return false;
                    return (inc == null || inc.contains(p)) && !exc.contains(p);
                });
            }
            case "glrwri":
                return onEntity(o, (e, c) -> e instanceof LivingEntity le && le.isSleeping());
            case "oujueh":
                return onEntity(o, (e, c) -> e.isShiftKeyDown());
            case "yxbzqb":
                return onEntity(o, (e, c) -> e.onGround());
            case "xfedef": {
                String comp = str(o, "zqkhkb", "");
                return onEntity(o, (e, c) -> switch (comp) {
                    case "minecraft:is_baby" -> Characters.isBaby(e);
                    case "minecraft:is_sheared" -> e instanceof net.minecraft.world.entity.animal.sheep.Sheep sh && sh.isSheared();
                    case "minecraft:is_tamed" -> e instanceof net.minecraft.world.entity.TamableAnimal ta && ta.isTame();
                    case "minecraft:is_angry" -> e instanceof net.minecraft.world.entity.NeutralMob nm && nm.isAngry();
                    case "minecraft:rideable" -> e instanceof net.minecraft.world.entity.animal.equine.AbstractHorse || e instanceof net.minecraft.world.entity.animal.pig.Pig || e instanceof net.minecraft.world.entity.monster.Strider
                            || e instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat
                            || e instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
                    default -> false;
                });
            }
            case "iysvpf": {
                String key = str(o, "klpluu", "");
                List<JsonElement> values = list(o.get("values"));
                return onEntity(o, (e, c) -> {
                    Object v = EntityState.get(e, key);
                    return v != null && values.stream().anyMatch(w -> eq(w, v));
                });
            }
            case "upylhn": {
                List<String> modes = strings(o.get("biczuy"));
                return onEntity(o, (e, c) -> e instanceof ServerPlayer p
                        && modes.stream().anyMatch(m -> m.equalsIgnoreCase(p.gameMode.getGameModeForPlayer().getName())));
            }
            case "zlzmny": {
                Double min = dbl(o, "min");
                Double max = dbl(o, "max");
                return onEntity(o, (e, c) -> range(e.getDeltaMovement().horizontalDistance(), min, max));
            }
            case "htmnvv": {
                Double min = dbl(o, "min");
                Double max = dbl(o, "max");
                return onEntity(o, (e, c) -> range(e.getDeltaMovement().y, min, max));
            }
            case "name_tag": {
                Set<String> names = null;
                if (o.has("vsrpnu")) {
                    names = new HashSet<>();
                    for (String s : strings(o.get("vsrpnu"))) names.add(s.toLowerCase(Locale.ROOT));
                }
                boolean fromItem = bool(o, "avcvtt");
                Set<String> fn = names;
                return onEntity(o, (e, c) -> {
                    String n = e.getCustomName() == null ? "" : e.getCustomName().getString().toLowerCase(Locale.ROOT);
                    if (fn != null && !fn.contains(n)) return false;
                    if (fromItem) {
                        ItemStack s = c.event.item;
                        return s != null && s.getCustomName() != null && s.getCustomName().getString().toLowerCase(Locale.ROOT).equals(n);
                    }
                    return !n.isEmpty();
                });
            }
            case "riding": {
                EntityFilter v = EntityFilter.of(rideFilter(o.get("bsgbes")), data);
                return onEntity(o, (e, c) -> e.getVehicle() != null && (v == null || v.matches(e.getVehicle())));
            }
            case "umrlts": {
                EntityFilter r = EntityFilter.of(o.get("rider"), data);
                return onEntity(o, (e, c) -> e.getPassengers().stream().anyMatch(p -> r == null || r.matches(p)));
            }
            case "wxlfzn": {
                String other = str(o, "other", "cqiayc");
                return onEntity(o, (e, c) -> c.entity(other) == e);
            }
            case "ewjcus": {
                List<String> effects = o.has("effects") ? strings(o.get("effects")) : null;
                double min = num(o, "gemqdb", 1);
                return onEntity(o, (e, c) -> {
                    if (!(e instanceof LivingEntity le)) return false;
                    int n = 0;
                    for (MobEffectInstance i : le.getActiveEffects()) {
                        String id = i.getEffect().unwrapKey().map(k -> k.identifier().getPath()).orElse("");
                        if (effects == null || effects.stream().anyMatch(x -> Ids.effect(x).equals(id))) n++;
                    }
                    return n >= min;
                });
            }
            case "equipment": {
                EquipmentSlot slot = slot(str(o, "slot", "Mainhand"));
                IdFilter item = IdFilter.of(o.get("item"), "item", data);
                return onEntity(o, (e, c) -> {
                    if (!(e instanceof LivingEntity le)) return false;
                    ItemStack s = le.getItemBySlot(slot);
                    return item == null ? s.isEmpty() : !s.isEmpty() && item.matches(itemSubject(s));
                });
            }
            case "hsfvzb": {
                List<String> causes = strings(o.get("aajkjf"));
                return ctx -> ctx.extra("cause") instanceof String s && causes.contains(s);
            }
            case "ujqkle": {
                String key = str(o, "key", "");
                List<JsonElement> values = o.has("values") ? list(o.get("values")) : null;
                Double min = dbl(o, "min");
                Double max = dbl(o, "max");
                return ctx -> {
                    Object v = ctx.extra(key);
                    if (values != null && values.stream().noneMatch(w -> eq(w, v))) return false;
                    if (min == null && max == null) return v != null;
                    return v instanceof Number n && range(n.doubleValue(), min, max);
                };
            }
            case "ijklab": {
                String holder = str(o, "hxghlw", null);
                return onEntity(o, (e, c) -> {
                    if (!(e instanceof Leashable l) || l.getLeashHolder() == null) return false;
                    return holder == null || l.getLeashHolder() == c.entity(holder);
                });
            }
            case "xqofol":
                return all(o.get("conditions"), data);
            case "mcjkqn": {
                List<Condition> any = new ArrayList<>();
                for (JsonElement e : o.getAsJsonArray("conditions")) any.add(create(e.getAsJsonObject(), data));
                return ctx -> {
                    for (Condition c : any) if (c.test(ctx)) return true;
                    return false;
                };
            }
            case "random": {
                double chance = num(o, "chance", 1);
                return ctx -> ThreadLocalRandom.current().nextDouble() < chance;
            }
            case "oyxwrv": {
                Set<String> tiers = new HashSet<>(strings(o.get("jccymw")));
                String playerName = str(o, "player", "player");
                return onEntity(o, (e, c) -> {
                    Entity p = c.entity(playerName);
                    if (!(p instanceof Player pl) || !(e instanceof Villager v)) return false;
                    return tiers.contains(reputationTier(v.getPlayerReputation(pl)));
                });
            }
            case "iqigbi": {
                String target = str(o, "target", "cqiayc");
                double dot = num(o, "xuwjce", 0.97);
                double dist = num(o, "ddapmb", 8);
                return onEntity(o, (e, c) -> e instanceof Player && looksAt(e, c.entity(target), dot, dist));
            }
            case "nhncnz":
                return onEntity(o, (e, c) -> e instanceof LivingEntity le && le.isAlive() && le.getHealth() > 0);
            case "pxxued": {
                EntityFilter f = EntityFilter.of(o.get("entity"), data);
                Condition sub = o.has("conditions") ? all(o.get("conditions"), data) : null;
                double radius = num(o, "ddapmb", 8);
                Double min = dbl(o, "gemqdb");
                Double max = dbl(o, "cdfqin");
                List<String> exclude = strings(o.get("exclude"));
                String store = str(o, "erdgpr", null);
                String target = str(o, "tnpikf", "cqiayc");
                return ctx -> {
                    Entity self = ctx.entity(target);
                    Vec3 pos = self != null ? self.position() : ctx.event.pos;
                    ServerLevel level = self != null ? (ServerLevel) self.level() : ctx.event.level;
                    Set<Entity> skip = new HashSet<>();
                    if (self != null) skip.add(self);
                    for (String x : exclude) {
                        Entity xe = ctx.entity(x);
                        if (xe != null) skip.add(xe);
                    }
                    List<Entity> found = new ArrayList<>();
                    for (Entity e : f.query(level, pos, radius)) {
                        if (skip.contains(e)) continue;
                        if (sub != null) {
                            ctx.names.put("tjnmxk", e);
                            boolean ok = sub.test(ctx);
                            ctx.names.remove("tjnmxk");
                            if (!ok) continue;
                        }
                        found.add(e);
                    }
                    if (store != null && !found.isEmpty()) ctx.names.put(store, found.get(0));
                    return range(found.size(), min == null ? 1.0 : min, max);
                };
            }
            case "distance": {
                String to = str(o, "to", "location");
                Double min = dbl(o, "min");
                Double max = dbl(o, "max");
                return onEntity(o, (e, c) -> {
                    Vec3 t = c.position(to);
                    return t != null && range(e.position().distanceTo(t), min, max);
                });
            }
            case "xigepj": {
                IdFilter block = IdFilter.of(o.get("block"), "block", data);
                int[] off = {0, 0, 0};
                if (o.has("offset")) {
                    JsonArray a = o.getAsJsonArray("offset");
                    for (int i = 0; i < 3; i++) off[i] = a.get(i).getAsInt();
                }
                Boolean air = o.has("efvzrb") ? o.get("efvzrb").getAsBoolean() : null;
                Boolean liquid = o.has("yjdyct") ? o.get("yjdyct").getAsBoolean() : null;
                String origin = str(o, "origin", null);
                String target = str(o, "tnpikf", null);
                return ctx -> {
                    Vec3 base;
                    Level level = ctx.event.level;
                    if (origin != null) {
                        base = ctx.position(origin);
                    } else {
                        Entity te = target == null ? null : ctx.entity(target);
                        if (te != null) {
                            base = te.position();
                            level = te.level();
                        } else {
                            base = ctx.event.block != null ? Vec3.atLowerCornerOf(ctx.event.block) : ctx.event.pos;
                        }
                    }
                    if (base == null) return false;
                    BlockState s = level.getBlockState(BlockPos.containing(base).offset(off[0], off[1], off[2]));
                    if (air != null && s.isAir() != air) return false;
                    if (liquid != null && !s.getFluidState().isEmpty() != liquid) return false;
                    return block == null || block.matches(blockSubject(s));
                };
            }
            case "iclxdv":
                return onEntity(o, (e, c) -> {
                    Vec3 eye = e.getEyePosition();
                    Vec3 top = new Vec3(eye.x, e.level().getMaxY() + 1, eye.z);
                    return e.level().clip(new ClipContext(eye, top, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, e))
                            .getType() != HitResult.Type.BLOCK;
                });
            case "item": {
                IdFilter item = IdFilter.of(o.get("item"), "item", data);
                List<String> ench = o.has("enchantments") ? strings(o.get("enchantments")) : null;
                return ctx -> {
                    ItemStack s = ctx.event.item;
                    if (s == null || s.isEmpty() || !item.matches(itemSubject(s))) return false;
                    if (ench == null) return true;
                    var enchants = s.getEnchantments();
                    for (var entry : enchants.entrySet()) {
                        String id = entry.getKey().unwrapKey().map(k -> k.identifier().getPath()).orElse("");
                        if (ench.stream().anyMatch(x -> x.replace("minecraft:", "").equals(id))) return true;
                    }
                    return false;
                };
            }
            case "ggzgad": {
                String key = str(o, "key", "");
                Double min = dbl(o, "min");
                Double max = dbl(o, "max");
                boolean missingFails = "gpdsaa".equals(str(o, "pjiold", null));
                String target = str(o, "tnpikf", "cqiayc");
                return ctx -> {
                    Entity e = ctx.entity(target);
                    Long t = e == null ? null : EntityState.getLong(e, key);
                    if (t == null) return !missingFails;
                    long d = Engine.get().now() - t;
                    return (min == null || d >= min) && (max == null || d < max);
                };
            }
            case "ajsjsl": {
                IdFilter roof = IdFilter.of(new com.google.gson.JsonPrimitive("#oreville_vn:tiqpey"), "block", data);
                String villager = str(o, "villager", null);
                return onEntity(o, (e, c) -> {
                    if (villager != null) {
                        Entity v = c.entity(villager);
                        if (!(v instanceof Villager vv) || !hasHome(vv)) return false;
                    }
                    return under(e.level(), e.blockPosition(), 8, roof);
                });
            }
            case "edvjth": {
                double reach = num(o, "awnnar", 1.5);
                int need = (int) num(o, "upydbv", 2);
                double radius = num(o, "zyrdro", 6);
                IdFilter nearBlocks = IdFilter.of(new com.google.gson.JsonPrimitive("#oreville_vn:qysnhe"), "block", data);
                return onEntity(o, (e, c) -> {
                    if (!enclosed(e, reach) || !nearAny(e.level(), e.blockPosition(), nearBlocks)) return false;
                    if (need == 0) return true;
                    int n = 0;
                    for (Entity other : EntityFilter.nearby((ServerLevel) e.level(), e.position(), radius, x -> x != e && x instanceof LivingEntity)) {
                        if (enclosed(other, reach) && ++n >= need) return true;
                    }
                    return false;
                });
            }
            case "fuusok": {
                IdFilter crops = IdFilter.of(new com.google.gson.JsonPrimitive("#oreville_vn:uvbkjl"), "block", data);
                return onEntity(o, (e, c) -> {
                    BlockPos p = e.blockPosition();
                    for (BlockPos q : BlockPos.betweenClosed(p.offset(-1, -1, -1), p.offset(1, 0, 1))) {
                        if (e.level().getBlockState(q).is(Blocks.FARMLAND) && crops.matches(blockSubject(e.level().getBlockState(q.above())))) {
                            return true;
                        }
                    }
                    return false;
                });
            }
            case "ytnahf": {
                Set<String> sets = o.has("qcfglm") ? new HashSet<>(strings(o.get("qcfglm"))) : null;
                return onEntity(o, (e, c) -> {
                    var cur = Engine.get().speech().current(e);
                    return cur != null && (sets == null || sets.contains(cur.id()));
                });
            }
            case "qhkzmb": {
                List<long[]> ranges = new ArrayList<>();
                for (JsonElement r : o.getAsJsonArray("tchteo")) {
                    JsonArray a = r.getAsJsonArray();
                    ranges.add(new long[] {a.get(0).getAsLong(), a.get(1).getAsLong()});
                }
                return ctx -> {
                    long t = Math.floorMod(ctx.event.level.getOverworldClockTime(), 24000L);
                    for (long[] r : ranges) {
                        if (r[0] <= r[1] ? t >= r[0] && t < r[1] : t >= r[0] || t < r[1]) return true;
                    }
                    return false;
                };
            }
            case "huctsx": {
                List<Integer> days = ints(o.get("rouclp"));
                List<Integer> months = ints(o.get("months"));
                List<String> dates = o.has("eunqiy") ? strings(o.get("eunqiy")) : null;
                Integer dom = o.has("yzwjiv") ? o.get("yzwjiv").getAsInt() : null;
                Integer hour = o.has("hour") ? o.get("hour").getAsInt() : null;
                Integer minute = o.has("minute") ? o.get("minute").getAsInt() : null;
                return ctx -> {
                    ZonedDateTime n = ZonedDateTime.now(ZoneOffset.UTC);
                    int dow = n.getDayOfWeek().getValue() % 7; // JS: Sunday = 0
                    int m = n.getMonthValue();
                    int d = n.getDayOfMonth();
                    return (days == null || days.contains(dow)) && (months == null || months.contains(m))
                            && (dates == null || dates.contains(m + "-" + d)) && (dom == null || dom == d)
                            && (hour == null || hour == n.getHour()) && (minute == null || minute == n.getMinute());
                };
            }
            case "dimension": {
                Set<String> dims = new HashSet<>();
                for (String s : strings(o.get("pponmd"))) dims.add(dimension(s));
                return ctx -> {
                    Entity e = ctx.entity(str(o, "tnpikf", "cqiayc"));
                    Level l = e != null ? e.level() : ctx.event.level;
                    return dims.contains(l.dimension().identifier().toString());
                };
            }
            case "apzgds": {
                IdFilter f = IdFilter.of(o.get("ynqvgw"), "pckdda/apzgds", data);
                return ctx -> {
                    Entity e = ctx.entity(str(o, "tnpikf", "cqiayc"));
                    Level l = e != null ? e.level() : ctx.event.level;
                    Vec3 p = e != null ? e.position() : ctx.event.pos;
                    var biome = l.getBiome(BlockPos.containing(p));
                    String id = biome.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                    return f.matches(new IdFilter.Subject() {
                        public String id() {
                            return Biomes.bedrockName(id);
                        }

                        public boolean hasTag(String tag) {
                            return Biomes.hasTag(biome, id, tag);
                        }
                    });
                };
            }
            case "mrjepr": {
                Double min = dbl(o, "min");
                Double max = dbl(o, "max");
                return ctx -> {
                    Entity e = ctx.entity(str(o, "tnpikf", "cqiayc"));
                    double y = e != null ? e.getY() : ctx.event.pos.y;
                    return range(y, min, max);
                };
            }
            case "kednct":
                return ctx -> ctx.event.level.getServer().isHardcore();
            case "hhvxxg":
                return ctx -> true;
            case "weather": {
                List<String> w = strings(o.get("weather"));
                return ctx -> {
                    Level l = ctx.event.level;
                    if (l.dimension() != Level.OVERWORLD) return w.contains("clear");
                    String now = l.isThundering() ? "nipsae" : l.isRaining() ? "yvakqq" : "clear";
                    return w.contains(now);
                };
            }
            default:
                return null;
        }
    }

    // ---- helpers ----

    static boolean state(Entity e, String s) {
        return switch (s) {
            case "ejcfhb" -> e instanceof LivingEntity le && le.isFallFlying();
            case "cadngu" -> e instanceof Player p && p.getAbilities().flying;
            case "lgvtlr" -> e.isSwimming();
            case "lkgljj" -> e.isSprinting();
            case "obcuhc" -> e instanceof LivingEntity le && le.onClimbable();
            case "kgtyso" -> !e.onGround() && e.getDeltaMovement().y < -0.1 && !e.isInWater();
            case "vdvloy" -> e.isInWater();
            case "hlrudm" -> e instanceof Player && !e.onGround() && e.getDeltaMovement().y > 0.1;
            case "kafmuq" -> false;
            case "szcjjj" -> e.isEyeInFluid(FluidTags.WATER);
            case "igdobb" -> e.isInLava();
            case "zazqdk" -> e.isOnFire();
            case "jimmch" -> e instanceof Player p && p.getFoodData().getFoodLevel() <= 6;
            case "mqbguw" -> e instanceof LivingEntity le && le.getHealth() > 0 && le.getHealth() <= le.getMaxHealth() * 0.25f;
            default -> false;
        };
    }

    public static IdFilter.Subject blockSubject(BlockState s) {
        return new IdFilter.Subject() {
            public String id() {
                return BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString();
            }

            public boolean hasTag(String tag) {
                String t = switch (tag) {
                    case "minecraft:crop" -> "minecraft:crops";
                    case "minecraft:log" -> "minecraft:logs";
                    case "minecraft:wood" -> "minecraft:logs";
                    case "minecraft:stone" -> "minecraft:base_stone_overworld";
                    default -> tag;
                };
                Identifier id = Identifier.tryParse(t);
                return id != null && s.is(TagKey.create(Registries.BLOCK, id));
            }
        };
    }

    public static IdFilter.Subject itemSubject(ItemStack s) {
        return new IdFilter.Subject() {
            public String id() {
                return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            }

            public boolean hasTag(String tag) {
                switch (tag) {
                    case "minecraft:is_food":
                        return s.has(net.minecraft.core.component.DataComponents.FOOD);
                    case "minecraft:is_sword":
                        tag = "minecraft:swords";
                        break;
                    case "minecraft:is_pickaxe":
                        tag = "minecraft:pickaxes";
                        break;
                    case "minecraft:is_axe":
                        tag = "minecraft:axes";
                        break;
                    case "minecraft:is_shovel":
                        tag = "minecraft:shovels";
                        break;
                    case "minecraft:is_hoe":
                        tag = "minecraft:hoes";
                        break;
                    case "minecraft:is_armor":
                        return s.has(net.minecraft.core.component.DataComponents.EQUIPPABLE);
                    case "minecraft:is_fish":
                        tag = "minecraft:fishes";
                        break;
                    case "minecraft:is_meat":
                        tag = "minecraft:meat";
                        break;
                    default:
                        break;
                }
                Identifier id = Identifier.tryParse(tag);
                return id != null && s.is(TagKey.create(Registries.ITEM, id));
            }
        };
    }

    static String profession(Entity e) {
        if (!(e instanceof Villager v)) return null;
        var key = v.getVillagerData().profession().unwrapKey();
        if (key.isEmpty()) return null;
        String p = key.get().identifier().getPath();
        return switch (p) {
            case "none" -> v.isBaby() ? null : "unskilled";
            case "mason" -> "stone_mason";
            default -> p;
        };
    }

    static net.minecraft.world.level.block.Block workstation(Villager v) {
        String p = profession(v);
        if (p == null) return null;
        return switch (p) {
            case "armorer" -> Blocks.BLAST_FURNACE;
            case "butcher" -> Blocks.SMOKER;
            case "cartographer" -> Blocks.CARTOGRAPHY_TABLE;
            case "cleric" -> Blocks.BREWING_STAND;
            case "farmer" -> Blocks.COMPOSTER;
            case "fisherman" -> Blocks.BARREL;
            case "fletcher" -> Blocks.FLETCHING_TABLE;
            case "librarian" -> Blocks.LECTERN;
            case "leatherworker" -> Blocks.CAULDRON;
            case "stone_mason" -> Blocks.STONECUTTER;
            case "shepherd" -> Blocks.LOOM;
            case "toolsmith" -> Blocks.SMITHING_TABLE;
            case "weaponsmith" -> Blocks.GRINDSTONE;
            default -> null;
        };
    }

    static String reputationTier(int rep) {
        String best = "bfpqah";
        int bestD = Integer.MAX_VALUE;
        String[] names = {"hnkgrl", "HIGH", "bfpqah", "LOW", "tnuybo"};
        int[] values = {100, 50, 0, -150, -300};
        for (int i = 0; i < names.length; i++) {
            int d = Math.abs(rep - values[i]);
            if (d < bestD) {
                bestD = d;
                best = names[i];
            }
        }
        return best;
    }

    public static boolean looksAt(Entity viewer, Entity target, double minDot, double maxDist) {
        if (viewer == null || target == null || viewer.level() != target.level()) return false;
        Vec3 eye = viewer.getEyePosition();
        Vec3 d = target.position().add(0, 1, 0).subtract(eye);
        double len = d.length();
        if (len == 0 || len > maxDist) return false;
        return viewer.getViewVector(1).dot(d) / len >= minDot;
    }

    static BlockPos lookedAtBlock(Entity e, double dist) {
        Vec3 eye = e.getEyePosition();
        Vec3 end = eye.add(e.getViewVector(1).scale(dist));
        BlockHitResult hit = e.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, e));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    private static boolean wall(Level l, BlockPos center, IdFilter block, boolean alongX) {
        for (int i = -1; i <= 1; i++) {
            BlockPos p = alongX ? center.offset(i, 0, 0) : center.offset(0, 0, i);
            if (wallSegment(l, p, block, alongX)) return true;
        }
        return wallSegment(l, center.above(), block, alongX);
    }

    private static boolean wallSegment(Level l, BlockPos p, IdFilter block, boolean alongX) {
        BlockPos a = alongX ? p.offset(-1, 0, 0) : p.offset(0, 0, -1);
        BlockPos b = alongX ? p.offset(1, 0, 0) : p.offset(0, 0, 1);
        return block.matches(blockSubject(l.getBlockState(p))) && block.matches(blockSubject(l.getBlockState(a)))
                && block.matches(blockSubject(l.getBlockState(b))) && block.matches(blockSubject(l.getBlockState(p.below())));
    }

    private static boolean under(Level l, BlockPos pos, int height, IdFilter roof) {
        for (int i = 1; i <= height; i++) {
            if (roof.matches(blockSubject(l.getBlockState(pos.above(i))))) return true;
        }
        return false;
    }

    private static boolean nearAny(Level l, BlockPos pos, IdFilter blocks) {
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            if (blocks.matches(blockSubject(l.getBlockState(p)))) return true;
        }
        return false;
    }

    private static boolean hasHome(Villager v) {
        return v.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.HOME).isPresent();
    }

    private static boolean enclosed(Entity e, double reach) {
        Vec3 c = e.position().add(0, 0.5, 0);
        Vec3[] dirs = {new Vec3(1, 0, 0), new Vec3(-1, 0, 0), new Vec3(0, 0, 1), new Vec3(0, 0, -1)};
        for (Vec3 d : dirs) {
            BlockHitResult hit = e.level().clip(new ClipContext(c, c.add(d.scale(reach)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, e));
            if (hit.getType() != HitResult.Type.BLOCK) return false;
        }
        return true;
    }

    private static boolean stateMatches(BlockState s, String key, JsonElement want) {
        for (var prop : s.getProperties()) {
            if (prop.getName().equals(key)) return String.valueOf(s.getValue(prop)).equalsIgnoreCase(want.getAsString());
        }
        return false;
    }

    static String dimension(String bedrock) {
        return switch (bedrock) {
            case "minecraft:nether", "nether" -> "minecraft:the_nether";
            case "minecraft:the_end", "the_end" -> "minecraft:the_end";
            case "minecraft:overworld", "overworld" -> "minecraft:overworld";
            default -> bedrock.replace("oreville_vn:", "villagernews:");
        };
    }

    static JsonElement rideFilter(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonPrimitive()) {
            String s = e.getAsString();
            if ("boat".equals(s)) {
                JsonObject o = new JsonObject();
                JsonArray a = new JsonArray();
                a.add("#minecraft:boat");
                o.add("whnnqe", a);
                return o;
            }
            if ("minecart".equals(s)) return new com.google.gson.JsonPrimitive("minecraft:minecart");
        }
        return e;
    }

    static EquipmentSlot slot(String s) {
        return switch (s.toLowerCase(Locale.ROOT).replace("slot.armor.", "").replace("slot.weapon.", "")) {
            case "head" -> EquipmentSlot.HEAD;
            case "chest" -> EquipmentSlot.CHEST;
            case "legs" -> EquipmentSlot.LEGS;
            case "feet" -> EquipmentSlot.FEET;
            case "offhand" -> EquipmentSlot.OFFHAND;
            default -> EquipmentSlot.MAINHAND;
        };
    }

    private static boolean eq(JsonElement want, Object v) {
        if (v == null) return want == null || want.isJsonNull();
        if (want == null || !want.isJsonPrimitive()) return false;
        var p = want.getAsJsonPrimitive();
        if (p.isBoolean()) return v instanceof Boolean b && b == p.getAsBoolean();
        if (p.isNumber()) return v instanceof Number n && n.doubleValue() == p.getAsDouble();
        return p.getAsString().equals(String.valueOf(v));
    }

    static boolean range(double v, Double min, Double max) {
        return (min == null || v >= min) && (max == null || v <= max);
    }

    static List<String> strings(JsonElement e) {
        return IdFilter.strings(e);
    }

    static List<Integer> ints(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        List<Integer> out = new ArrayList<>();
        for (JsonElement x : e.getAsJsonArray()) out.add(x.getAsInt());
        return out;
    }

    static List<JsonElement> list(JsonElement e) {
        List<JsonElement> out = new ArrayList<>();
        if (e == null || e.isJsonNull()) return out;
        if (e.isJsonArray()) e.getAsJsonArray().forEach(out::add);
        else out.add(e);
        return out;
    }

    static String str(JsonObject o, String k, String def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def;
    }

    static double num(JsonObject o, String k, double def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsDouble() : def;
    }

    static Double dbl(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsDouble() : null;
    }

    static boolean bool(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
    }
}

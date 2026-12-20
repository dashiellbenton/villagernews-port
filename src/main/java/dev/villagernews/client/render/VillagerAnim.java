package dev.villagernews.client.render;

import dev.villagernews.molang.Molang;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.VillagerNews;
import dev.villagernews.client.ClientChoir;
import dev.villagernews.client.ClientSpeech;
import dev.villagernews.client.anim.AnimLibrary;
import dev.villagernews.client.anim.Animator;
import dev.villagernews.molang.Molang;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.phys.Vec3;

/**
 * Per-villager animation state: an {@link Animator} running the add-on's villager scripts,
 * with Bedrock queries answered from the Java entity.
 */
final class VillagerAnim {
    private static final Map<Villager, VillagerAnim> ALL = new WeakHashMap<>();
    private static final String[] TYPES = {"plains", "desert", "jungle", "savanna", "snow", "swamp", "taiga"};
    private static final String[] PROFESSIONS = {
        "none", "farmer", "fisherman", "shepherd", "fletcher", "librarian", "cartographer", "cleric",
        "armorer", "weaponsmith", "toolsmith", "butcher", "leatherworker", "mason", "nitwit"};
    private static Map<String, Object> defaults;

    final Animator animator;
    private final Villager villager;
    private float partialTick;
    private long lastNanos;
    private double dt;
    private int waterTicks;
    private int lastTick = -1;
    private Vec3 lastPos;
    private Vec3 posDelta = Vec3.ZERO;
    private long lineStart = Long.MIN_VALUE;
    private long choirStart = Long.MIN_VALUE;
    private static final String STOP_SINGING = "animation.oreville_vn.xepxjq";
    Map<String, Animator.BoneTransform> bones = Map.of();

    private VillagerAnim(Villager villager, AnimLibrary lib) {
        this.villager = villager;
        this.animator = new Animator(lib, this::query);
    }

    static VillagerAnim of(Villager v, AnimLibrary lib) {
        return ALL.computeIfAbsent(v, k -> new VillagerAnim(k, lib));
    }

    /** Advances the animations to this frame. */
    void frame(float partialTick) {
        this.partialTick = partialTick;
        long now = System.nanoTime();
        dt = lastNanos == 0 ? 0 : Math.min(0.25, (now - lastNanos) / 1e9);
        lastNanos = now;
        if (villager.tickCount != lastTick) {
            lastTick = villager.tickCount;
            waterTicks = villager.isInWater() ? waterTicks + 1 : 0;
        }
        Vec3 pos = villager.getPosition(partialTick);
        posDelta = lastPos == null ? Vec3.ZERO : pos.subtract(lastPos);
        lastPos = pos;

        // A singer runs its part's lip-sync animation for the whole song, timed by the script's
        // own song clock; when the song ends the add-on plays its "stop singing" animation.
        ClientChoir.Singer singer = ClientChoir.singer(villager);
        long start = singer == null ? Long.MIN_VALUE : singer.startTick();
        if (start != choirStart) {
            if (singer != null && singer.take() != null) animator.playOneShot(singer.take(), 0);
            else if (singer == null) animator.playOneShot(STOP_SINGING, 0);
            choirStart = start;
        }

        ClientSpeech.Line line = ClientSpeech.line(villager);
        if (line != null && line.startTick() != lineStart) {
            lineStart = line.startTick();
            double ago = (villager.level().getGameTime() - line.startTick() + partialTick) / 20.0;
            if (!line.payload().animation().isEmpty()) animator.playOneShot(line.payload().animation(), ago);
        }
        bones = animator.frame(dt);
    }

    Object var(String name) {
        Object v = animator.variables().get(name);
        return v == null ? 0.0 : v;
    }

    double num(String name) {
        return Molang.toNum(var(name));
    }

    String str(String name) {
        Object v = animator.variables().get(name);
        return v instanceof String s ? s : "";
    }

    static int typeIndex(VillagerData d) {
        return index(TYPES, d.type());
    }

    static int professionIndex(VillagerData d) {
        return index(PROFESSIONS, d.profession());
    }

    private static <T> int index(String[] names, Holder<T> holder) {
        String path = holder.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
        for (int i = 0; i < names.length; i++) if (names[i].equals(path)) return i;
        return 0;
    }

    // ---- queries ------------------------------------------------------------------

    private Object query(String name, List<Object> args) {
        Villager v = villager;
        float pt = partialTick;
        return switch (name) {
            case "life_time" -> (v.tickCount + pt) / 20.0;
            case "delta_time" -> dt;
            case "is_baby" -> b(v.isBaby());
            case "variant" -> (double) professionIndex(v.getVillagerData());
            case "mark_variant" -> (double) typeIndex(v.getVillagerData());
            case "skin_id" -> (double) Math.floorMod(v.getUUID().getLeastSignificantBits(), 6L);
            case "trade_tier" -> (double) Math.max(0, v.getVillagerData().level() - 1);
            case "is_alive" -> b(v.isAlive());
            case "is_on_ground" -> b(v.onGround());
            case "is_on_fire" -> b(v.displayFireAnimation());
            case "is_riding" -> b(v.isPassenger());
            case "is_sleeping" -> b(v.isSleeping());
            case "is_in_water" -> b(v.isInWater());
            case "is_gliding", "is_avoiding_mobs", "is_in_ui", "armor_damage_slot", "is_owner_identifier_any",
                 "relative_block_has_any_tag" -> 0.0;
            case "graphics_mode_is_any" -> 1.0;
            case "body_y_rotation" -> (double) Mth.rotLerp(pt, v.yBodyRotO, v.yBodyRot);
            case "head_y_rotation" -> (double) Mth.rotLerp(pt, v.yHeadRotO, v.yHeadRot);
            case "target_y_rotation" -> (double) Mth.wrapDegrees(
                    Mth.rotLerp(pt, v.yHeadRotO, v.yHeadRot) - Mth.rotLerp(pt, v.yBodyRotO, v.yBodyRot));
            case "target_x_rotation" -> (double) v.getXRot(pt);
            case "modified_move_speed" -> (double) v.walkAnimation.speed(pt);
            case "modified_distance_moved" -> (double) v.walkAnimation.position(pt);
            case "ground_speed" -> {
                Vec3 d = v.getDeltaMovement();
                double fromPos = Math.sqrt(posDelta.x * posDelta.x + posDelta.z * posDelta.z) / Math.max(dt, 1e-4);
                yield dt > 0 ? fromPos : Math.sqrt(d.x * d.x + d.z * d.z) * 20;
            }
            case "vertical_speed" -> dt > 0 ? posDelta.y / dt : v.getDeltaMovement().y * 20;
            case "position" -> {
                Vec3 p = v.getPosition(pt);
                int axis = args.isEmpty() ? 0 : (int) Molang.toNum(args.getFirst());
                yield axis == 0 ? p.x : axis == 1 ? p.y : p.z;
            }
            case "position_delta" -> {
                int axis = args.isEmpty() ? 0 : (int) Molang.toNum(args.getFirst());
                yield axis == 0 ? posDelta.x : axis == 1 ? posDelta.y : posDelta.z;
            }
            case "distance_from_camera" -> {
                Vec3 cam = Minecraft.getInstance().gameRenderer.mainCamera().position();
                yield cam.distanceTo(v.getPosition(pt));
            }
            case "is_name_any" -> {
                String n = v.getCustomName() == null ? "" : v.getCustomName().getString();
                boolean any = false;
                for (Object a : args) any |= n.equals(String.valueOf(a));
                yield b(any);
            }
            case "any" -> {
                if (args.isEmpty()) yield 0.0;
                Object x = args.getFirst();
                boolean any = false;
                for (int i = 1; i < args.size(); i++) {
                    Object a = args.get(i);
                    any |= (x instanceof String || a instanceof String) ? String.valueOf(x).equals(String.valueOf(a))
                            : Molang.toNum(x) == Molang.toNum(a);
                }
                yield b(any);
            }
            case "is_pack_setting_selected" -> {
                // the add-on's default look ("Vanilla" style)
                yield b(args.size() > 1 && "invung".equals(String.valueOf(args.get(1))));
            }
            case "has_property" -> b(!args.isEmpty() && (defaults().containsKey(String.valueOf(args.getFirst()))
                    || (ClientChoir.singer(villager) != null && CHOIR_KEYS.contains(String.valueOf(args.getFirst())))));
            case "property" -> args.isEmpty() ? 0.0 : property(String.valueOf(args.getFirst()));
            case "bone_orientation_trs" -> trs();
            default -> 0.0;
        };
    }

    /** The properties the add-on's choir sets on singing and dancing villagers. */
    private static final java.util.Set<String> CHOIR_KEYS = java.util.Set.of(
            "p:btczeo", "p:lijmkm", "p:jlypza", "p:xjgprg", "p:gcnjlh", "p:vskvff", "p:umfwal", "p:qjmbjv",
            "p:qxjyns");

    private Object choirProperty(ClientChoir.Singer s, String key) {
        double time = s.time(partialTick);
        return switch (key) {
            case "p:btczeo" -> s.role();
            // the song clock the animations resync to; whole ticks so it only jumps on drift
            case "p:lijmkm" -> Math.floor(time * 20) / 20.0;
            case "p:jlypza" -> s.bpm();
            case "p:xjgprg" -> s.offset();
            case "p:gcnjlh" -> s.animation(time);
            case "p:vskvff" -> s.animationTime(time);
            case "p:umfwal" -> s.dance(villager, time);
            case "p:qjmbjv" -> s.danceTime(villager, time);
            case "p:qxjyns" -> s.face(villager, time);
            default -> null;
        };
    }

    private Object property(String key) {
        Villager v = villager;
        ClientChoir.Singer singer = ClientChoir.singer(v);
        if (singer != null && CHOIR_KEYS.contains(key)) return choirProperty(singer, key);
        return switch (key) {
            case "p:fsjsbp" -> {
                // sleeping, invisible, on ground, water (1 in, 2 after a second) and stance digits
                int water = v.isInWater() ? (waterTicks >= 20 ? 2 : 1) : 0;
                yield (double) ((v.isSleeping() ? 10000 : 0) + (v.hasEffect(MobEffects.INVISIBILITY) ? 1000 : 0)
                        + (v.onGround() ? 100 : 0) + water * 10);
            }
            case "p:mreyue" -> (double) Math.max(0, v.getVillagerData().level() - 1);
            default -> {
                Object d = defaults().get(key);
                yield d == null ? 0.0 : d;
            }
        };
    }

    private static Molang.Struct trs() {
        Map<String, Object> t = Map.of("x", 0.0, "y", 0.0, "z", 0.0);
        Map<String, Object> s = Map.of("x", 1.0, "y", 1.0, "z", 1.0);
        return new Molang.Struct(Map.of("t", new Molang.Struct(t), "r", new Molang.Struct(t), "s", new Molang.Struct(s)));
    }

    private static Double b(boolean v) {
        return v ? 1.0 : 0.0;
    }

    /** The add-on villager's entity property defaults, from its behavior pack. */
    private static synchronized Map<String, Object> defaults() {
        if (defaults != null) return defaults;
        defaults = new HashMap<>();
        try {
            JsonObject e = VillagerNews.data().entities().getAsJsonObject("oreville_vn:villager");
            JsonObject props = e.getAsJsonObject("description").getAsJsonObject("properties");
            for (Map.Entry<String, JsonElement> p : props.entrySet()) {
                JsonObject def = p.getValue().getAsJsonObject();
                JsonElement d = def.get("default");
                String type = def.has("type") ? def.get("type").getAsString() : "";
                Object val;
                if (d == null) val = 0.0;
                else if (type.equals("enum")) val = d.getAsString();
                else if (type.equals("bool")) val = d.getAsBoolean() ? 1.0 : 0.0;
                else val = Double.parseDouble(d.getAsString());
                defaults.put(p.getKey(), val);
            }
        } catch (RuntimeException ex) {
            VillagerNews.LOG.warn("Could not read villager property defaults", ex);
        }
        return defaults;
    }
}

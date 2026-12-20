package dev.villagernews.block;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Fairy lights, following the add-on's script: lights placed on a wall, floor or ceiling
 * join up with lights next to them into strings that alternate colors, short strings
 * between two supports sag, using a light on a light extends it, and Sneak-Use changes
 * how a light (or a whole string) twinkles.
 *
 * <p>State names are the add-on's: {@code asbhkv} is the piece ({@code floor}, ceiling
 * {@code oatcde}, wall {@code xktqpy}, or string {@code left/middle/right}),
 * {@code tbcgyj} the color, {@code zofqyt} the twinkle mode, {@code jsixbr} and
 * {@code fxkvyd} whether the string continues behind and ahead.
 */
final class FairyLights implements AddonBlock.Behavior {
    private static final String PIECE = "oreville_vn:asbhkv";
    private static final String COLOR = "oreville_vn:tbcgyj";
    private static final String MODE = "oreville_vn:zofqyt";
    private static final String BEHIND = "oreville_vn:jsixbr";
    private static final String AHEAD = "oreville_vn:fxkvyd";
    private static final String FACING = "minecraft:cardinal_direction";

    private static final String[] DIRS = {"north", "east", "south", "west"};
    private static final int[][] STEP = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
    private static final String[] COLORS = {"red", "green", "yellow", "blue"};
    private static final List<String> STRING_MODES = List.of("jqqath", "fmwosm", "off", "blink", "fade", "ewltiy");
    private static final List<String> SINGLE_MODES = List.of("fmwosm", "off", "blink", "fade");
    private static final int MAX = 64;

    /** Runs a placement decided which way to extend, picked up once the block is in the world. */
    private final Map<String, Integer> pendingRuns = new HashMap<>();

    private static int opposite(int d) {
        return (d + 2) % 4;
    }

    private static int counterClockwise(int d) {
        return (d + 3) % 4;
    }

    private static BlockPos step(BlockPos pos, int d) {
        return pos.offset(STEP[d][0], 0, STEP[d][1]);
    }

    private static boolean isString(String piece) {
        return "left".equals(piece) || "middle".equals(piece) || "right".equals(piece);
    }

    private static int parity(String color) {
        return "yellow".equals(color) || "blue".equals(color) ? 1 : 0;
    }

    private static String randomColor() {
        return COLORS[ThreadLocalRandom.current().nextInt(COLORS.length)];
    }

    // Reading the world

    private record Light(BlockState state, AddonBlock block) {
        String piece() {
            return block.get(state, PIECE);
        }

        String color() {
            return block.get(state, COLOR);
        }

        String mode() {
            String m = block.get(state, MODE);
            return m.isEmpty() ? "fmwosm" : m;
        }

        int facing() {
            int i = List.of(DIRS).indexOf(block.get(state, FACING));
            return Math.max(0, i);
        }

        boolean flag(String name) {
            return "true".equals(block.get(state, name));
        }

        /** The axis a light runs along, if it can join a string. */
        @Nullable Integer axis() {
            String p = piece();
            if ("xktqpy".equals(p)) return counterClockwise(facing());
            return isString(p) ? facing() : null;
        }

        boolean joinable() {
            String p = piece();
            return "xktqpy".equals(p) || "oatcde".equals(p) || isString(p);
        }
    }

    private static @Nullable Light light(Level level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof AddonBlock b && b.behavior instanceof FairyLights ? new Light(s, b) : null;
    }

    private static boolean sameAxis(@Nullable Integer a, int d) {
        return a != null && a % 2 == d % 2;
    }

    /** Air, water or a light block: somewhere a light can go. */
    private static boolean open(Level level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return s.isAir() || s.is(Blocks.WATER) || s.is(Blocks.LIGHT);
    }

    /** Something solid a light can hang on. */
    private static boolean support(Level level, BlockPos pos) {
        return !open(level, pos) && level.getFluidState(pos).isEmpty() && light(level, pos) == null;
    }

    /** Whether a string light connects onward in direction d. */
    private static boolean connected(Light l, int d) {
        if (!isString(l.piece())) return false;
        int f = l.facing();
        return f == d ? l.flag(AHEAD) : f == opposite(d) && l.flag(BEHIND);
    }

    private static List<BlockPos> follow(Level level, BlockPos start, int d) {
        List<BlockPos> out = new ArrayList<>();
        BlockPos cur = start;
        Light curLight = light(level, cur);
        while (out.size() < MAX && curLight != null && connected(curLight, d)) {
            BlockPos next = step(cur, d);
            Light n = light(level, next);
            if (n == null || !isString(n.piece()) || !sameAxis(n.axis(), d)) break;
            out.add(next);
            cur = next;
            curLight = n;
        }
        return out;
    }

    /** The whole string a light belongs to, in facing order. */
    private static List<BlockPos> string(Level level, BlockPos pos) {
        Light l = light(level, pos);
        int f = l.facing();
        List<BlockPos> back = follow(level, pos, opposite(f));
        Collections.reverse(back);
        List<BlockPos> out = new ArrayList<>(back);
        out.add(pos);
        out.addAll(follow(level, pos, f));
        return out;
    }

    private static boolean canJoin(@Nullable Light l, int d) {
        return l != null && l.joinable() && (!isString(l.piece()) || sameAxis(l.facing(), d));
    }

    /** Lights that could join a string from pos going in direction d. */
    private static List<BlockPos> run(Level level, BlockPos start, int d) {
        List<BlockPos> out = new ArrayList<>();
        BlockPos cur = start;
        while (out.size() < MAX) {
            BlockPos next = step(cur, d);
            if (!canJoin(light(level, next), d)) break;
            out.add(next);
            cur = next;
        }
        return out;
    }

    /** Whether one end of a string rests against something solid (sideways or above). */
    private static boolean anchored(Level level, BlockPos end, int d) {
        int[] dirs = {d, (d + 1) % 4, (d + 3) % 4};
        for (int x : dirs) if (support(level, step(end, x))) return true;
        return support(level, end.above());
    }

    // Laying out a string

    private record Layout(List<BlockPos> blocks, int facing, int parity, String mode) {}

    /** States for each block of a string; {@code override} stands in for a block not placed yet. */
    private static List<Map<String, Object>> states(Level level, Layout l, @Nullable BlockPos overridePos,
                                                     @Nullable Light override) {
        int n = l.blocks.size();
        List<String> colors = new ArrayList<>();
        for (BlockPos p : l.blocks) {
            Light x = p.equals(overridePos) ? override : light(level, p);
            colors.add(x == null ? null : x.color());
        }
        boolean sag = anchored(level, l.blocks.getFirst(), opposite(l.facing)) && anchored(level, l.blocks.getLast(), l.facing);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String piece = "middle";
            if (sag && n >= 2 && n <= 4) piece = i == 0 ? "left" : i == n - 1 ? "right" : "middle";
            int want = (l.parity + i) % 2;
            String c = colors.get(i);
            String color = c != null && parity(c) == want ? c : want == 0 ? "red" : "yellow";
            Map<String, Object> s = new HashMap<>();
            s.put(PIECE, piece);
            s.put(COLOR, color);
            s.put(MODE, l.mode);
            s.put(BEHIND, i > 0);
            s.put(AHEAD, i < n - 1);
            s.put(FACING, DIRS[l.facing]);
            out.add(s);
        }
        return out;
    }

    private static BlockState apply(AddonBlock block, BlockState base, Map<String, Object> values) {
        BlockState s = base;
        for (Map.Entry<String, Object> e : values.entrySet()) s = block.with(s, e.getKey(), e.getValue());
        return s;
    }

    /** Sets a light, keeping water if the spot had any. */
    private static void set(Level level, BlockPos pos, BlockState state) {
        BlockState old = level.getBlockState(pos);
        boolean water = old.is(Blocks.WATER) && old.getFluidState().isSource()
                || old.hasProperty(BlockStateProperties.WATERLOGGED) && old.getValue(BlockStateProperties.WATERLOGGED);
        if (state.hasProperty(BlockStateProperties.WATERLOGGED)) state = state.setValue(BlockStateProperties.WATERLOGGED, water);
        if (!old.equals(state)) level.setBlock(pos, state, Block.UPDATE_ALL);
    }

    private static void layOut(Level level, AddonBlock block, Layout l) {
        List<Map<String, Object>> st = states(level, l, null, null);
        for (int i = 0; i < l.blocks.size(); i++) {
            BlockPos p = l.blocks.get(i);
            BlockState cur = level.getBlockState(p);
            if (cur.getBlock() == block) set(level, p, apply(block, cur, st.get(i)));
        }
    }

    private static @Nullable Layout gather(Level level, BlockPos pos, int d) {
        List<BlockPos> back = run(level, pos, opposite(d));
        List<BlockPos> ahead = run(level, pos, d);
        List<BlockPos> ends = new ArrayList<>();
        if (!back.isEmpty()) ends.add(back.getFirst());
        if (!ahead.isEmpty()) ends.add(ahead.getFirst());
        if (ends.isEmpty()) return null;
        BlockPos ref = ends.stream().filter(p -> isString(light(level, p).piece())).findFirst().orElse(ends.getFirst());
        Light r = light(level, ref);
        boolean refString = isString(r.piece());
        int facing = refString ? r.facing() : d;
        Collections.reverse(back);
        List<BlockPos> all = new ArrayList<>(back);
        all.add(pos);
        all.addAll(ahead);
        if (facing != d) Collections.reverse(all);
        int idx = all.indexOf(ref);
        return new Layout(all, facing, (parity(r.color()) + idx) % 2, refString ? r.mode() : "jqqath");
    }

    private static void join(Level level, AddonBlock block, BlockPos pos, int d) {
        Layout l = gather(level, pos, d);
        if (l != null) layOut(level, block, l);
    }

    private static @Nullable Integer ceilingAxis(Level level, BlockPos pos) {
        for (int d : new int[] {1, 2}) {
            if (run(level, pos, d).size() + run(level, pos, opposite(d)).size() > 0) return d;
        }
        return null;
    }

    /** Re-lays a string after a change, or turns a lone string light back into a single light. */
    private static void refresh(Level level, AddonBlock block, BlockPos pos) {
        List<BlockPos> s = string(level, pos);
        if (s.size() == 1) {
            Map<String, Object> a = attach(level, pos);
            if (a == null) return;
            BlockState st = level.getBlockState(pos);
            st = block.with(st, PIECE, a.get(PIECE));
            st = block.with(st, BEHIND, false);
            st = block.with(st, AHEAD, false);
            if (a.containsKey(FACING)) st = block.with(st, FACING, a.get(FACING));
            set(level, pos, st);
            return;
        }
        Light first = light(level, s.getFirst());
        layOut(level, block, new Layout(s, light(level, pos).facing(), parity(first.color()), first.mode()));
    }

    /** How a light at pos would hang, from what is around it. */
    private static @Nullable Map<String, Object> attach(Level level, BlockPos pos) {
        List<Integer> walls = new ArrayList<>();
        for (int d = 0; d < 4; d++) if (support(level, step(pos, d))) walls.add(d);
        Integer wall = walls.stream().filter(d -> alongWall(level, pos, opposite(d))).findFirst()
                .orElse(walls.isEmpty() ? null : walls.getFirst());
        Map<String, Object> out = new HashMap<>();
        if (wall != null) {
            out.put(PIECE, "xktqpy");
            out.put(FACING, DIRS[opposite(wall)]);
        } else if (support(level, pos.below())) {
            out.put(PIECE, "floor");
        } else if (support(level, pos.above())) {
            out.put(PIECE, "oatcde");
        } else {
            return null;
        }
        return out;
    }

    private static boolean alongWall(Level level, BlockPos pos, int facing) {
        int a = counterClockwise(facing);
        for (int d : new int[] {a, opposite(a)}) {
            Light l = light(level, step(pos, d));
            if (l != null && sameAxis(l.axis(), a)) return true;
        }
        return false;
    }

    /** How a light placed against a face of a solid block hangs. */
    private static @Nullable Map<String, Object> onFace(Level level, BlockPos against, Direction face) {
        if (!support(level, against)) return null;
        Map<String, Object> out = new HashMap<>();
        if (face == Direction.UP) {
            out.put(PIECE, "floor");
        } else if (face == Direction.DOWN) {
            out.put(PIECE, "oatcde");
        } else {
            out.put(PIECE, "xktqpy");
            out.put(FACING, face.getSerializedName());
        }
        return out;
    }

    // Placing

    @Override
    public @Nullable BlockState placementState(AddonBlock block, BlockPlaceContext ctx, BlockState state) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Direction face = ctx.getClickedFace();
        Map<String, Object> hang = onFace(level, pos.relative(face.getOpposite()), face);
        if (hang == null) hang = attach(level, pos);
        if (hang == null) return null;
        BlockState placed = block.with(state, COLOR, randomColor());
        for (Map.Entry<String, Object> e : hang.entrySet()) placed = block.with(placed, e.getKey(), e.getValue());
        boolean sneaking = ctx.getPlayer() != null && ctx.getPlayer().isShiftKeyDown();
        Integer run = null;
        if (!sneaking) {
            String piece = (String) hang.get(PIECE);
            if ("xktqpy".equals(piece)) run = counterClockwise(new Light(placed, block).facing());
            else if ("oatcde".equals(piece)) run = ceilingAxis(level, pos);
        }
        if (run != null) {
            Layout l = gatherWith(level, pos, run, new Light(placed, block));
            if (l != null) {
                int i = l.blocks.indexOf(pos);
                placed = apply(block, placed, states(level, l, pos, new Light(placed, block)).get(i));
            }
            if (!level.isClientSide()) pendingRuns.put(key(level, pos), run);
        }
        return placed;
    }

    /** Like {@link #gather}, with a light that is about to be placed at pos. */
    private static @Nullable Layout gatherWith(Level level, BlockPos pos, int d, Light placed) {
        List<BlockPos> back = run(level, pos, opposite(d));
        List<BlockPos> ahead = run(level, pos, d);
        if (back.isEmpty() && ahead.isEmpty()) return null;
        return gather(level, pos, d);
    }

    private static String key(Level level, BlockPos pos) {
        return level.dimension().identifier() + " " + pos.asLong();
    }

    @Override
    public void placed(AddonBlock block, Level level, BlockPos pos, BlockState state, @Nullable Player player) {
        Integer run = pendingRuns.remove(key(level, pos));
        if (run != null) join(level, block, pos, run);
    }

    @Override
    public void removed(AddonBlock block, ServerLevel level, BlockPos pos, BlockState old) {
        if (level.getBlockState(pos).getBlock() == block) return;
        Light l = new Light(old, block);
        if (!isString(l.piece())) return;
        int f = l.facing();
        for (int d : new int[] {f, opposite(f)}) {
            if (!connected(l, d)) continue;
            BlockPos n = step(pos, d);
            Light nl = light(level, n);
            if (nl != null && isString(nl.piece())) refresh(level, block, n);
        }
    }

    // Using

    @Override
    public InteractionResult use(AddonBlock block, BlockState state, Level level, BlockPos pos, Player player,
                                 BlockHitResult hit) {
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        Light l = new Light(state, block);
        boolean str = isString(l.piece());
        List<String> modes = str ? STRING_MODES : SINGLE_MODES;
        String next = modes.get((modes.indexOf(l.mode()) + 1) % modes.size());
        for (BlockPos p : str ? string(level, pos) : List.of(pos)) {
            set(level, p, block.with(level.getBlockState(p), MODE, next));
        }
        player.sendOverlayMessage(Component.translatable("oreville_vn.gufyjv.zofqyt." + next));
        level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.6f);
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult useItemOn(AddonBlock block, ItemStack stack, BlockState state, Level level, BlockPos pos,
                                       Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isShiftKeyDown() || stack.getItem() != block.asItem()) return InteractionResult.TRY_WITH_EMPTY_HAND;
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        Target t = extendTarget(level, block, pos, state, hit, player);
        if (t == null || !open(level, t.pos)) return InteractionResult.FAIL;
        if (t.run != null) {
            BlockState s = block.defaultBlockState();
            s = block.with(s, PIECE, "middle");
            s = block.with(s, COLOR, randomColor());
            s = block.with(s, FACING, DIRS[t.run]);
            set(level, t.pos, s);
            join(level, block, t.pos, t.run);
        } else {
            BlockState s = block.with(block.defaultBlockState(), COLOR, randomColor());
            for (Map.Entry<String, Object> e : t.hang.entrySet()) s = block.with(s, e.getKey(), e.getValue());
            set(level, t.pos, s);
        }
        if (!player.getAbilities().instabuild) stack.shrink(1);
        level.playSound(null, t.pos, net.minecraft.sounds.SoundEvent.createVariableRangeEvent(
                net.minecraft.resources.Identifier.withDefaultNamespace("block.lantern.place")), SoundSource.BLOCKS, 1, 1);
        return InteractionResult.SUCCESS;
    }

    private record Target(BlockPos pos, @Nullable Integer run, @Nullable Map<String, Object> hang) {}

    /** Where using a light on a light puts the new one: further along its string, or beside a floor light. */
    private static @Nullable Target extendTarget(Level level, AddonBlock block, BlockPos pos, BlockState state,
                                                 BlockHitResult hit, Player player) {
        Light l = new Light(state, block);
        Vec3 local = hit.getLocation().subtract(Vec3.atLowerCornerOf(pos));
        int face = hit.getDirection().getAxis().isHorizontal() ? List.of(DIRS).indexOf(hit.getDirection().getSerializedName()) : -1;
        if (!l.joinable()) return floorTarget(level, pos, l, face, local, player);
        List<Integer> dirs = new ArrayList<>(List.of(0, 1, 2, 3));
        if (isString(l.piece())) dirs = new ArrayList<>(List.of(l.facing(), opposite(l.facing())));
        else if ("xktqpy".equals(l.piece())) dirs.remove(Integer.valueOf(opposite(l.facing())));
        dirs.removeIf(d -> run(level, pos, d).size() >= 2);
        List<Integer> order = sort(dirs, d -> run(level, pos, d).size(), local, player);
        if (dirs.contains(face)) {
            order.remove(Integer.valueOf(face));
            order.addFirst(face);
        }
        for (int d : order) {
            List<BlockPos> r = run(level, pos, d);
            BlockPos at = step(r.isEmpty() ? pos : r.getLast(), d);
            if (open(level, at)) return new Target(at, d, null);
        }
        return null;
    }

    private static @Nullable Target floorTarget(Level level, BlockPos pos, Light l, int face, Vec3 local, Player player) {
        if (face >= 0) {
            Target t = floorSpot(level, step(pos, face), l);
            if (t != null) return t;
        }
        List<Integer> axes = new ArrayList<>();
        for (int d = 0; d < 4; d++) if (floorRun(level, pos, d).size() + floorRun(level, pos, opposite(d)).size() > 0) axes.add(d);
        List<Integer> dirs = axes.isEmpty() ? new ArrayList<>(List.of(0, 1, 2, 3)) : axes;
        dirs.removeIf(d -> floorRun(level, pos, d).size() >= 2);
        for (int d : sort(dirs, d -> floorRun(level, pos, d).size(), local, player)) {
            List<BlockPos> r = floorRun(level, pos, d);
            Target t = floorSpot(level, step(r.isEmpty() ? pos : r.getLast(), d), l);
            if (t != null) return t;
        }
        return null;
    }

    private static @Nullable Target floorSpot(Level level, BlockPos at, Light from) {
        if (!open(level, at) || !support(level, at.below())) return null;
        Map<String, Object> hang = new HashMap<>();
        hang.put(PIECE, "floor");
        hang.put(FACING, DIRS[from.facing()]);
        return new Target(at, null, hang);
    }

    private static List<BlockPos> floorRun(Level level, BlockPos start, int d) {
        List<BlockPos> out = new ArrayList<>();
        BlockPos cur = start;
        while (out.size() < MAX) {
            BlockPos next = step(cur, d);
            Light l = light(level, next);
            if (l == null || !"floor".equals(l.piece())) break;
            out.add(next);
            cur = next;
        }
        return out;
    }

    /** Shortest runs first; ties go to the side of the block the player aimed at and looks toward. */
    private static List<Integer> sort(List<Integer> dirs, ToIntFunction<Integer> length, Vec3 local, Player player) {
        Vec3 view = player.getViewVector(1);
        Comparator<Integer> byLength = Comparator.comparingInt(length);
        Comparator<Integer> byAim = Comparator.comparingDouble(d -> -((local.x - 0.5) * STEP[d][0] + (local.z - 0.5) * STEP[d][1]
                + (view.x * STEP[d][0] + view.z * STEP[d][1]) / 100));
        List<Integer> out = new ArrayList<>(dirs);
        out.sort(byLength.thenComparing(byAim));
        return out;
    }

    static boolean isWater(Level level, BlockPos pos) {
        return level.getFluidState(pos).getType() == Fluids.WATER;
    }
}

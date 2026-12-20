package dev.villagernews.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * A block from the add-on: its Bedrock states become Java properties, and its shapes and
 * light come from the components each state resolves to. Special behavior (fairy lights,
 * presents) is plugged in through {@link Behavior}.
 */
public class AddonBlock extends Block implements SimpleWaterloggedBlock {
    /** Hands the property list to {@link #createBlockStateDefinition}, which runs inside the super constructor. */
    private static final ThreadLocal<Spec> PENDING = new ThreadLocal<>();

    /** What a block is made from, worked out before the block itself exists. */
    public record Spec(BedrockBlockDef def, Map<String, StringProperty> properties, boolean waterloggable) {
        public static Spec of(BedrockBlockDef def) {
            Map<String, StringProperty> props = new LinkedHashMap<>();
            for (BedrockBlockDef.State s : def.states) props.put(s.javaName(), new StringProperty(s.javaName(), s.names()));
            JsonObject liquid = def.components(Map.of()).getAsJsonObject("minecraft:liquid_detection");
            boolean water = liquid != null && liquid.toString().contains("\"can_contain_liquid\":true");
            return new Spec(def, props, water);
        }

        public Map<String, String> names(BlockState state) {
            Map<String, String> out = new LinkedHashMap<>();
            for (Map.Entry<String, StringProperty> e : properties.entrySet()) out.put(e.getKey(), state.getValue(e.getValue()));
            return out;
        }

        public JsonObject components(BlockState state) {
            return def.components(names(state));
        }
    }

    /** Optional add-on logic for one block. */
    public interface Behavior {
        default @Nullable BlockState placementState(AddonBlock block, BlockPlaceContext ctx, BlockState state) {
            return state;
        }

        default void placed(AddonBlock block, Level level, BlockPos pos, BlockState state, @Nullable Player player) {}

        default void removed(AddonBlock block, ServerLevel level, BlockPos pos, BlockState old) {}

        default InteractionResult use(AddonBlock block, BlockState state, Level level, BlockPos pos, Player player,
                                      BlockHitResult hit) {
            return InteractionResult.PASS;
        }

        default InteractionResult useItemOn(AddonBlock block, ItemStack stack, BlockState state, Level level, BlockPos pos,
                                            Player player, InteractionHand hand, BlockHitResult hit) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
    }

    public final Spec spec;
    private final Map<BlockState, VoxelShape> outline = new HashMap<>();
    private final Map<BlockState, VoxelShape> collision = new HashMap<>();
    public Behavior behavior = new Behavior() {};

    public static AddonBlock create(Spec spec, Properties properties) {
        PENDING.set(spec);
        try {
            return new AddonBlock(spec, properties);
        } finally {
            PENDING.remove();
        }
    }

    private AddonBlock(Spec spec, Properties properties) {
        super(properties);
        this.spec = spec;
        BlockState def = stateDefinition.any();
        for (BedrockBlockDef.State s : spec.def.states) {
            def = def.setValue(spec.properties.get(s.javaName()), s.names().getFirst());
        }
        if (spec.waterloggable) def = def.setValue(BlockStateProperties.WATERLOGGED, false);
        registerDefaultState(def);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        Spec s = PENDING.get();
        for (StringProperty p : s.properties.values()) builder.add(p);
        if (s.waterloggable) builder.add(BlockStateProperties.WATERLOGGED);
    }

    public StringProperty property(String javaName) {
        return spec.properties.get(javaName);
    }

    /** The state with one Bedrock state changed (value as Bedrock has it: String, Boolean or number). */
    public BlockState with(BlockState state, String bedrockName, Object value) {
        BedrockBlockDef.State s = spec.def.state(bedrockName);
        if (s == null) return state;
        String name = BedrockBlockDef.name(value);
        return s.names().contains(name) ? state.setValue(spec.properties.get(s.javaName()), name) : state;
    }

    public String get(BlockState state, String bedrockName) {
        BedrockBlockDef.State s = spec.def.state(bedrockName);
        return s == null ? "" : state.getValue(spec.properties.get(s.javaName()));
    }

    // Placement

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState state = defaultBlockState();
        if (spec.def.cardinalOffset >= 0) {
            Direction facing = ctx.getHorizontalDirection();
            for (int i = 0; i < spec.def.cardinalOffset / 90; i++) facing = facing.getClockWise();
            state = with(state, "minecraft:cardinal_direction", facing.getSerializedName());
        }
        if (spec.def.blockFace) state = with(state, "minecraft:block_face", ctx.getClickedFace().getSerializedName());
        if (spec.waterloggable) {
            state = state.setValue(BlockStateProperties.WATERLOGGED,
                    ctx.getLevel().getFluidState(ctx.getClickedPos()).getType() == Fluids.WATER);
        }
        return behavior.placementState(this, ctx, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer,
                            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide()) behavior.placed(this, level, pos, state, placer instanceof Player p ? p : null);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
        behavior.removed(this, level, pos, state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return behavior.use(this, state, level, pos, player, hit);
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                          InteractionHand hand, BlockHitResult hit) {
        return behavior.useItemOn(this, stack, state, level, pos, player, hand, hit);
    }

    // Water

    @Override
    protected FluidState getFluidState(BlockState state) {
        return spec.waterloggable && state.getValue(BlockStateProperties.WATERLOGGED)
                ? Fluids.WATER.defaultFluidState() : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (spec.waterloggable && state.getValue(BlockStateProperties.WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
    }

    // Drops: Bedrock blocks drop their own item unless they set a loot table.

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        JsonObject c = spec.components(state);
        if (c.has("minecraft:loot")) return super.getDrops(state, params);
        return asItem() == net.minecraft.world.item.Items.AIR ? List.of() : List.of(new ItemStack(asItem()));
    }

    // Shapes

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return outline.computeIfAbsent(state, s -> shape(s, "minecraft:selection_box"));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return collision.computeIfAbsent(state, s -> shape(s, "minecraft:collision_box"));
    }

    private VoxelShape shape(BlockState state, String key) {
        JsonObject c = spec.components(state);
        JsonElement box = c.get(key);
        if (box == null) return Shapes.block();
        if (box.isJsonPrimitive()) return box.getAsBoolean() ? Shapes.block() : Shapes.empty();
        Matrix4f transform = BedrockBlockDef.transformation(c);
        VoxelShape out = Shapes.empty();
        JsonArray boxes = box.isJsonArray() ? box.getAsJsonArray() : new JsonArray();
        if (box.isJsonObject()) boxes.add(box);
        for (JsonElement b : boxes) {
            JsonObject o = b.getAsJsonObject();
            JsonArray origin = o.getAsJsonArray("origin");
            JsonArray size = o.getAsJsonArray("size");
            float x = origin.get(0).getAsFloat() + 8;
            float y = origin.get(1).getAsFloat();
            float z = origin.get(2).getAsFloat() + 8;
            float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
            float[] max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
            for (int i = 0; i < 8; i++) {
                Vector3f p = new Vector3f(
                        x + ((i & 1) != 0 ? size.get(0).getAsFloat() : 0),
                        y + ((i & 2) != 0 ? size.get(1).getAsFloat() : 0),
                        z + ((i & 4) != 0 ? size.get(2).getAsFloat() : 0));
                transform.transformPosition(p);
                min[0] = Math.min(min[0], p.x); max[0] = Math.max(max[0], p.x);
                min[1] = Math.min(min[1], p.y); max[1] = Math.max(max[1], p.y);
                min[2] = Math.min(min[2], p.z); max[2] = Math.max(max[2], p.z);
            }
            for (int a = 0; a < 3; a++) {
                min[a] = Math.clamp(min[a], 0, 16);
                max[a] = Math.clamp(max[a], 0, 16);
            }
            if (max[0] - min[0] < 0.01f || max[1] - min[1] < 0.01f || max[2] - min[2] < 0.01f) continue;
            out = Shapes.or(out, Block.box(min[0], min[1], min[2], max[0], max[1], max[2]));
        }
        return out.optimize();
    }

    /** Light level for a state, used by the block properties before the block exists. */
    static int light(Spec spec, BlockState state) {
        JsonObject c = spec.components(state);
        return c.has("minecraft:light_emission") ? Math.clamp(c.get("minecraft:light_emission").getAsInt(), 0, 15) : 0;
    }
}

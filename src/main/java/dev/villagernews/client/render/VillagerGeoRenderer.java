package dev.villagernews.client.render;

import com.geckolib.animation.state.BoneSnapshot;
import com.geckolib.cache.model.BakedGeoModel;
import com.geckolib.cache.model.GeoBone;
import com.geckolib.renderer.base.BoneSnapshots;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.builtin.TextureLayerGeoLayer;
//? if >=26.4 {
import com.geckolib.renderer.replacing.GeoReplacedEntityRenderer;
//?} else {
/*import com.geckolib.renderer.GeoReplacedEntityRenderer;
*///?}
import dev.villagernews.client.anim.Animator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.npc.villager.Villager;
import org.jspecify.annotations.Nullable;

/**
 * Draws vanilla villagers with the add-on's model: skin, biome outfit, profession outfit
 * and level badge as layers. Motion comes from the add-on's own animation files, run by
 * {@link dev.villagernews.client.anim.Animator}.
 */
public final class VillagerGeoRenderer
        extends GeoReplacedEntityRenderer<VillagerAnimatable, Villager, LivingEntityRenderState> {

    /** Whether the imported pack has what this renderer needs; checked when renderers are built. */
    public static boolean available() {
        return VillagerLook.available();
    }

    public VillagerGeoRenderer(EntityRendererProvider.Context context) {
        super(context, new VillagerGeoModel(), new VillagerAnimatable());
        withRenderLayer(new StateLayer(this, VillagerState::type, VillagerState::outfitHidden));
        withRenderLayer(new StateLayer(this, VillagerState::profession, VillagerState::outfitHidden));
        withRenderLayer(new StateLayer(this, VillagerState::level, VillagerState::levelHidden));
    }

    @Override
    public void addRenderData(VillagerAnimatable animatable, @Nullable Villager villager,
                              LivingEntityRenderState renderState, float partialTick) {
        if (villager == null || VillagerLook.animations == null) return;
        VillagerAnim anim = VillagerAnim.of(villager, VillagerLook.animations);
        anim.frame(partialTick);


        boolean baby = anim.num("arekac") != 0;
        int type = (int) anim.num("twcpev");
        int prof = (int) anim.num("profession_index");
        int skinId = (int) anim.num("rpkxqh");
        int levelIndex = (int) anim.num("level_index");
        Identifier level = !baby && prof != 0 && prof != 14
                ? VillagerLook.pick(VillagerLook.level, Math.clamp(levelIndex, 0, 4)) : null;

        // Part visibility from the add-on's render controllers. Each pass hides its own
        // parts: the skin pass keeps the eyelids and eye whites, the outfit passes drop them.
        boolean closedEyes = anim.num("xuvdhk") == 2;
        boolean sleeves = anim.num("smkcel") != 0;
        Set<String> skinHidden = new HashSet<>();
        skinHidden.add("6q6_h2l49");
        if (!sleeves) skinHidden.add("fgk6");
        if (!closedEyes) skinHidden.add("4966ck");
        Set<String> outfitHidden = new HashSet<>();
        outfitHidden.add("7246_7add");
        if (!sleeves) outfitHidden.add("fgk6");
        if (!closedEyes) outfitHidden.add("4966ck");
        if ("ufernq".equals(anim.str("epwebi"))) outfitHidden.add("hat");
        if (prof == 9) {
            outfitHidden.add("egfg3jgo");
            outfitHidden.add("6q6da5k*");
        } else {
            outfitHidden.add("6q6_h2l49");
        }
        Set<String> levelHidden = Set.of("6q6_h2l49", "4966ck");

        float scale = (float) anim.animator.scale();
        renderState.addGeckolibData(VillagerState.TICKET, new VillagerState(
                baby,
                scale,
                VillagerLook.pick(baby ? VillagerLook.babySkin : VillagerLook.skin, skinId),
                VillagerLook.pick(baby ? VillagerLook.babyType : VillagerLook.type, type),
                VillagerLook.pick(VillagerLook.profession, prof),
                level,
                prof,
                anim.bones,
                skinHidden,
                outfitHidden,
                levelHidden));
    }

    @Override
    public @Nullable RenderType getRenderType(LivingEntityRenderState renderState, Identifier texture) {
        if (renderState.isInvisible) return super.getRenderType(renderState, texture);
        return RenderTypes.entityCutoutCull(texture);
    }

    @Override
    public void scaleModelForRender(RenderPassInfo<LivingEntityRenderState> pass, float widthScale, float heightScale) {
        VillagerState s = pass.getGeckolibData(VillagerState.TICKET);
        float scale = s == null ? 0.9375f : s.scale();
        super.scaleModelForRender(pass, widthScale * scale, heightScale * scale);
    }

    @Override
    public void adjustModelBonesForRender(RenderPassInfo<LivingEntityRenderState> pass, BoneSnapshots bones) {
        VillagerState s = pass.renderState().getGeckolibData(VillagerState.TICKET);
        if (s == null) return;
        for (Map.Entry<String, Animator.BoneTransform> e : s.bones().entrySet()) {
            Animator.BoneTransform t = e.getValue();
            bones.get(e.getKey()).ifPresent(b -> {
                double rx = t.rotation[0];
                double ry = t.rotation[1];
                double rz = t.rotation[2];
                if (t.rotationRelativeToEntity) {
                    // Cancel what the parents' animations turned, so the bone keeps facing
                    // the way the entity faces.
                    for (GeoBone p = b.getBone().parent(); p != null; p = p.parent()) {
                        Animator.BoneTransform pt = s.bones().get(p.name());
                        if (pt == null) continue;
                        rx -= pt.rotation[0];
                        ry -= pt.rotation[1];
                        rz -= pt.rotation[2];
                    }
                }
                // GeckoLib flips X and Y rotation from Bedrock, like it does for its own files.
                b.setRotation((float) Math.toRadians(-rx), (float) Math.toRadians(-ry), (float) Math.toRadians(rz));
                b.setTranslation((float) t.position[0], (float) t.position[1], (float) t.position[2]);
                b.setScale((float) t.scale[0], (float) t.scale[1], (float) t.scale[2]);
            });
        }
        // Make sure every bone a pass may hide has a snapshot; the passes flip it while drawing.
        for (String name : s.skinHidden()) touch(pass, bones, name);
        for (String name : s.outfitHidden()) touch(pass, bones, name);
        for (String name : s.levelHidden()) touch(pass, bones, name);
    }

    private static void touch(RenderPassInfo<LivingEntityRenderState> pass, BoneSnapshots bones, String name) {
        for (GeoBone bone : matching(pass.model(), name)) bones.get(bone).skipRender(false);
    }

    private static List<GeoBone> matching(BakedGeoModel model, String name) {
        if (!name.endsWith("*")) return model.getBone(name).map(List::of).orElse(List.of());
        String prefix = name.substring(0, name.length() - 1);
        List<GeoBone> out = new ArrayList<>();
        for (Map.Entry<String, GeoBone> e : model.boneLookup().get().entrySet()) {
            if (e.getKey().startsWith(prefix)) out.add(e.getValue());
        }
        return out;
    }

    /** The skin pass: the model with the villager's skin texture. */
    @Override
    public void submitRenderTasks(RenderPassInfo<LivingEntityRenderState> pass, OrderedSubmitNodeCollector collector,
                                  RenderType renderType) {
        VillagerState s = pass.getGeckolibData(VillagerState.TICKET);
        submitPass(pass, collector, renderType, s == null ? Set.of() : s.skinHidden());
    }

    /**
     * Draws the model once with the given parts hidden. GeckoLib shares one set of bone
     * snapshots between the base model and its layers, so the hiding is switched on only
     * while this pass draws.
     */
    void submitPass(RenderPassInfo<LivingEntityRenderState> pass, OrderedSubmitNodeCollector collector,
                    RenderType renderType, Set<String> hidden) {
        if (pass.model().isMissingno()) {
            super.submitRenderTasks(pass, collector, renderType);
            return;
        }
        int light = pass.packedLight();
        int overlay = pass.packedOverlay();
        int color = pass.renderColor();
        collector.submitCustomGeometry(pass.poseStack(), renderType, (pose, buffer) -> {
            pass.poseStack().pushPose();
            pass.poseStack().last().set(pose);
            pass.renderPosed(() -> {
                List<BoneSnapshot> flipped = new ArrayList<>();
                for (String name : hidden) {
                    for (GeoBone bone : matching(pass.model(), name)) {
                        BoneSnapshot snap = bone.frameSnapshot;
                        if (snap != null && !snap.isHidden()) {
                            snap.skipRender(true);
                            flipped.add(snap);
                        }
                    }
                }
                try {
                    pass.model().render(pass, buffer, light, overlay, color);
                } finally {
                    for (BoneSnapshot snap : flipped) snap.skipRender(false);
                }
            });
            pass.poseStack().popPose();
        });
    }

    /** Draws the model again with one more texture from the villager's state, if it has one. */
    private static final class StateLayer
            extends TextureLayerGeoLayer<VillagerAnimatable, Villager, LivingEntityRenderState> {
        private final VillagerGeoRenderer owner;
        private final Function<VillagerState, Identifier> texture;
        private final Function<VillagerState, Set<String>> hidden;

        StateLayer(VillagerGeoRenderer renderer, Function<VillagerState, Identifier> texture,
                   Function<VillagerState, Set<String>> hidden) {
            super(renderer, texture(null, texture));
            this.owner = renderer;
            this.texture = texture;
            this.hidden = hidden;
        }

        @Override
        public void submitRenderTask(RenderPassInfo<LivingEntityRenderState> pass, SubmitNodeCollector collector) {
            if (!pass.willRender()) return;
            RenderType type = getRenderType(pass.renderState());
            VillagerState s = pass.getGeckolibData(VillagerState.TICKET);
            if (type == null || s == null) return;
            owner.submitPass(pass, collector.order(1), type, hidden.apply(s));
        }

        private static Identifier texture(@Nullable VillagerState s, Function<VillagerState, Identifier> f) {
            Identifier id = s == null ? null : f.apply(s);
            return id == null ? VillagerLook.skin.getFirst() : id;
        }

        @Override
        protected Identifier getTextureResource(LivingEntityRenderState renderState) {
            return texture(renderState.getGeckolibData(VillagerState.TICKET), texture);
        }

        @Override
        protected @Nullable RenderType getRenderType(LivingEntityRenderState renderState) {
            VillagerState s = renderState.getGeckolibData(VillagerState.TICKET);
            if (s == null || texture.apply(s) == null || renderState.isInvisible) return null;
            return RenderTypes.entityCutoutCull(texture.apply(s));
        }
    }
}

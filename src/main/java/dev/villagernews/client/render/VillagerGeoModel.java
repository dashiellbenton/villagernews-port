package dev.villagernews.client.render;

import com.geckolib.model.GeoModel;
import com.geckolib.renderer.base.GeoRenderState;
import dev.villagernews.VillagerNews;
import net.minecraft.resources.Identifier;

/** The add-on's villager models, adult or baby, with the skin texture as the base layer. */
final class VillagerGeoModel extends GeoModel<VillagerAnimatable> {
    private static final Identifier ADULT = VillagerNews.id("entity/villager");
    private static final Identifier BABY = VillagerNews.id("entity/villager_baby");
    private static final Identifier ANIMATIONS = VillagerNews.id("entity/villager");

    @Override
    public Identifier getModelResource(GeoRenderState renderState) {
        VillagerState s = renderState.getGeckolibData(VillagerState.TICKET);
        return s != null && s.baby() ? BABY : ADULT;
    }

    @Override
    public Identifier getTextureResource(GeoRenderState renderState) {
        VillagerState s = renderState.getGeckolibData(VillagerState.TICKET);
        return s == null ? VillagerLook.skin.getFirst() : s.skin();
    }

    @Override
    public Identifier getAnimationResource(VillagerAnimatable animatable) {
        return ANIMATIONS;
    }
}

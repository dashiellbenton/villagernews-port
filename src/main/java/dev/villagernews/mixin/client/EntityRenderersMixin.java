package dev.villagernews.mixin.client;

import dev.villagernews.VillagerNews;
import dev.villagernews.client.render.VillagerGeoRenderer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps the vanilla villager renderer for the add-on look, when the imported pack has it. */
@Mixin(EntityRenderers.class)
abstract class EntityRenderersMixin {
    @Inject(method = "createEntityRenderers", at = @At("RETURN"), cancellable = true)
    private static void villagernews$replaceVillager(EntityRendererProvider.Context context,
            CallbackInfoReturnable<Map<EntityType<?>, EntityRenderer<?, ?>>> cir) {
        if (!VillagerGeoRenderer.available()) return;
        try {
            Map<EntityType<?>, EntityRenderer<?, ?>> map = new HashMap<>(cir.getReturnValue());
            map.put(EntityTypes.VILLAGER, new VillagerGeoRenderer(context));
            cir.setReturnValue(map);
        } catch (RuntimeException e) {
            VillagerNews.LOG.error("Could not build the villager renderer, keeping vanilla", e);
        }
    }
}

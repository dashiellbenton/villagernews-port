package dev.villagernews.mixin;

import dev.villagernews.engine.Triggers;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Finished eating/drinking. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @Shadow
    protected ItemStack useItem;

    @Inject(method = "completeUsingItem", at = @At("HEAD"))
    private void villagernews$finishUse(CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.level().isClientSide() && !useItem.isEmpty() && self.isUsingItem()
                && useItem.equals(self.getItemInHand(self.getUsedItemHand()))) {
            Triggers.onFinishUse(self, useItem.copy());
        }
    }
}

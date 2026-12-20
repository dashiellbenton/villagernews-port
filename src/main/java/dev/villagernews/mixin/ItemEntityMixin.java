package dev.villagernews.mixin;

import dev.villagernews.engine.Triggers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A player picks up an item. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin {
    private ItemStack villagernews$before;

    @Inject(method = "playerTouch", at = @At("HEAD"))
    private void villagernews$touchStart(Player player, CallbackInfo ci) {
        villagernews$before = player instanceof ServerPlayer ? ((ItemEntity) (Object) this).getItem().copy() : null;
    }

    @Inject(method = "playerTouch", at = @At("TAIL"))
    private void villagernews$touchEnd(Player player, CallbackInfo ci) {
        ItemStack before = villagernews$before;
        villagernews$before = null;
        if (before == null || before.isEmpty()) return;
        ItemEntity self = (ItemEntity) (Object) this;
        int taken = self.isRemoved() ? before.getCount() : before.getCount() - self.getItem().getCount();
        if (taken > 0) Triggers.onPickup(player, before.copyWithCount(taken), self.getOwner());
    }
}

package dev.villagernews.mixin;

import dev.villagernews.engine.Triggers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Villager level ups and item pickups. */
@Mixin(Villager.class)
abstract class VillagerMixin {
    private int villagernews$level;
    private ItemStack villagernews$picking;

    @Inject(method = "increaseMerchantCareer", at = @At("HEAD"))
    private void villagernews$levelBefore(ServerLevel level, CallbackInfo ci) {
        villagernews$level = ((Villager) (Object) this).getVillagerData().level();
    }

    @Inject(method = "increaseMerchantCareer", at = @At("TAIL"))
    private void villagernews$levelAfter(ServerLevel level, CallbackInfo ci) {
        Villager self = (Villager) (Object) this;
        Triggers.onLevelUp(self, villagernews$level, self.getVillagerData().level());
    }

    @Inject(method = "pickUpItem", at = @At("HEAD"))
    private void villagernews$pickStart(ServerLevel level, ItemEntity item, CallbackInfo ci) {
        villagernews$picking = item.getItem().copy();
    }

    @Inject(method = "pickUpItem", at = @At("TAIL"))
    private void villagernews$pickEnd(ServerLevel level, ItemEntity item, CallbackInfo ci) {
        ItemStack before = villagernews$picking;
        villagernews$picking = null;
        if (before == null || before.isEmpty()) return;
        int taken = item.isRemoved() ? before.getCount() : before.getCount() - item.getItem().getCount();
        if (taken > 0) Triggers.onPickup((Villager) (Object) this, before.copyWithCount(taken), item.getOwner());
    }
}

package dev.villagernews.mixin;

import dev.villagernews.engine.Triggers;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Trading window opened/closed, and completed trades. */
@Mixin(AbstractVillager.class)
abstract class AbstractVillagerMixin {
    @Inject(method = "setTradingPlayer", at = @At("HEAD"))
    private void villagernews$trading(Player player, CallbackInfo ci) {
        AbstractVillager self = (AbstractVillager) (Object) this;
        if (self.level().isClientSide()) return;
        Player old = self.getTradingPlayer();
        if (old == player) return;
        Triggers.onTrading(self, player, player == null ? old : null);
    }

    @Inject(method = "notifyTrade", at = @At("HEAD"))
    private void villagernews$traded(MerchantOffer offer, CallbackInfo ci) {
        AbstractVillager self = (AbstractVillager) (Object) this;
        if (!self.level().isClientSide()) Triggers.onTraded(self);
    }
}

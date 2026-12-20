package dev.villagernews.mixin;

import dev.villagernews.engine.Triggers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Item drops and game mode changes. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    private GameType villagernews$oldMode;

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;", at = @At("RETURN"))
    private void villagernews$dropped(ItemStack stack, boolean thrownFromHand, Prediction prediction, CallbackInfoReturnable<ItemEntity> cir) {
        if (cir.getReturnValue() != null) Triggers.onDrop((ServerPlayer) (Object) this, cir.getReturnValue());
    }

    @Inject(method = "setGameMode", at = @At("HEAD"))
    private void villagernews$modeBefore(GameType mode, CallbackInfoReturnable<Boolean> cir) {
        villagernews$oldMode = ((ServerPlayer) (Object) this).gameMode.getGameModeForPlayer();
    }

    @Inject(method = "setGameMode", at = @At("RETURN"))
    private void villagernews$modeAfter(GameType mode, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && villagernews$oldMode != null) {
            Triggers.onGameMode((ServerPlayer) (Object) this, villagernews$oldMode, mode);
        }
    }
}

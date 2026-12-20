package dev.villagernews.mixin;

import dev.villagernews.engine.Triggers;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A player's bad omen started (or extended) a raid. */
@Mixin(Raids.class)
abstract class RaidsMixin {
    @Inject(method = "createOrExtendRaid", at = @At("RETURN"))
    private void villagernews$raid(ServerPlayer player, BlockPos pos, CallbackInfoReturnable<Raid> cir) {
        if (cir.getReturnValue() != null) Triggers.onRaid(player);
    }
}

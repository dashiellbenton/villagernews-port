package dev.villagernews.mixin;

import dev.villagernews.item.Records;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.item.JukeboxSongPlayer;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Starts and stops the other parts of an add-on song alongside the jukebox's own track. */
@Mixin(JukeboxSongPlayer.class)
abstract class JukeboxSongPlayerMixin {
    @Shadow @Final private BlockPos blockPos;
    @Shadow private Holder<JukeboxSong> song;

    @Inject(method = "play", at = @At("TAIL"))
    private void villagernews$play(LevelAccessor level, Holder<JukeboxSong> played, CallbackInfo ci) {
        Records.started(level, blockPos, played);
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void villagernews$stop(LevelAccessor level, BlockState state, CallbackInfo ci) {
        if (song != null) Records.stopped(level, blockPos, song);
    }
}

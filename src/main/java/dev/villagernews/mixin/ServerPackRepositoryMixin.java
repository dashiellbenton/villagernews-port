package dev.villagernews.mixin;

import dev.villagernews.GeneratedDataPack;
import java.util.Arrays;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Adds the data pack converted from the player's add-on to every server's data packs, as a required pack. */
@Mixin(PackRepository.class)
abstract class ServerPackRepositoryMixin {
    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
    private static RepositorySource[] villagernews$addDataPack(RepositorySource[] sources) {
        boolean server = false;
        for (RepositorySource s : sources) if (s instanceof ServerPacksSource) server = true;
        if (!server) return sources;
        RepositorySource[] out = Arrays.copyOf(sources, sources.length + 1);
        out[sources.length] = new GeneratedDataPack();
        return out;
    }
}

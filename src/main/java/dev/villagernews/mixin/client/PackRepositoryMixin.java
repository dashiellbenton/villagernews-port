package dev.villagernews.mixin.client;

import dev.villagernews.client.GeneratedPack;
import java.util.Arrays;
import net.minecraft.client.resources.ClientPackSource;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.RepositorySource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Adds the resource pack converted from the player's add-on to the client's resource packs,
 * as a required pack on top.
 */
@Mixin(PackRepository.class)
abstract class PackRepositoryMixin {
    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
    private static RepositorySource[] villagernews$addPack(RepositorySource[] sources) {
        boolean client = false;
        for (RepositorySource s : sources) if (s instanceof ClientPackSource) client = true;
        if (!client) return sources;
        RepositorySource[] out = Arrays.copyOf(sources, sources.length + 1);
        out[sources.length] = new GeneratedPack();
        return out;
    }
}

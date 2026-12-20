package dev.villagernews.client;

import dev.villagernews.VillagerNews;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.world.flag.FeatureFlagSet;

/** Offers {@code <game dir>/villagernews/generated/pack} as a built-in, always-on pack. */
public final class GeneratedPack implements RepositorySource {
    @Override
    public void loadPacks(Consumer<Pack> result) {
        if (VillagerNews.importer() == null) return;
        Path dir = VillagerNews.importer().packDir();
        if (!Files.isDirectory(dir)) return;
        PackLocationInfo info = new PackLocationInfo("villagernews_addon", Component.literal("Villager News (your add-on)"),
                PackSource.BUILT_IN, Optional.empty());
        Pack.Metadata meta = new Pack.Metadata(Component.literal("Voices, subtitles and textures from your VillagerNews.mcaddon"),
                PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of());
        result.accept(new Pack(info, new PathPackResources.PathResourcesSupplier(dir), meta,
                new PackSelectionConfig(true, Pack.Position.TOP, false)));
    }
}

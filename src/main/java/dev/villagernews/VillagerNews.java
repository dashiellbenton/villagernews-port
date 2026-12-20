package dev.villagernews;

import dev.villagernews.addon.AddonData;
import dev.villagernews.addon.AddonImporter;
import dev.villagernews.engine.Engine;
import dev.villagernews.engine.Triggers;
import dev.villagernews.net.SpeechPayload;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class VillagerNews implements ModInitializer {
    public static final String MOD_ID = "villagernews";
    public static final Logger LOG = LoggerFactory.getLogger("VillagerNews");

    private static AddonImporter importer;
    private static AddonData data;

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    /** The folder players drop the .mcaddon into: {@code <game dir>/villagernews}. */
    public static Path root() {
        return FabricLoader.getInstance().getGameDir().resolve(MOD_ID);
    }

    public static AddonImporter importer() {
        return importer;
    }

    public static AddonData data() {
        return data;
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(SpeechPayload.TYPE, SpeechPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(dev.villagernews.net.ChoirPayload.TYPE, dev.villagernews.net.ChoirPayload.CODEC);

        boolean client = FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
        importer = new AddonImporter(root(), client);
        try {
            if (importer.importIfNeeded() && Files.exists(importer.dataFile())) {
                data = AddonData.load(importer.dataFile());
                LOG.info("Villager News add-on data loaded: {} dialog sets", data.dialogs().size());
                dev.villagernews.block.AddonBlocks.register(data);
                dev.villagernews.item.AddonItems.register(data);
            }
        } catch (Exception e) {
            LOG.error("Could not import the Villager News add-on from {}", root(), e);
        }

        Triggers.register();
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess, environment) -> VillagerNewsCommand.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (data != null) {
                Engine.start(server, data);
                Triggers.engineStarted();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            Engine.stop();
            dev.villagernews.item.Choir.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (Engine.running()) Engine.get().tick();
            dev.villagernews.item.Choir.tick(server);
        });
    }
}

package dev.villagernews.client;

import dev.villagernews.VillagerNews;
import dev.villagernews.net.SpeechPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;

public final class VillagerNewsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SpeechPayload.TYPE, (payload, context) -> ClientSpeech.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(dev.villagernews.net.ChoirPayload.TYPE, (payload, context) -> ClientChoir.receive(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ClientSpeech.clear();
            ClientChoir.clear();
        });
        HudElementRegistry.addLast(VillagerNews.id("subtitles"), new SubtitleHud());
    }
}

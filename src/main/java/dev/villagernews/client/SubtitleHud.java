package dev.villagernews.client;

import dev.villagernews.net.SpeechPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

/**
 * Shows the current subtitle of the two closest talking villagers above the hotbar, the way
 * the add-on shows its subtitles.
 */
public final class SubtitleHud implements HudElement {
    private static final double RANGE = 16;

    //? if >=26.4 {
    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
    //?} else {
    /*@Override
    public void extractRenderState(GuiGraphicsExtractor g, net.minecraft.client.DeltaTracker delta) {
    *///?}
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        long now = ClientSpeech.now();
        List<Component> shown = new ArrayList<>(ClientChoir.lyrics(mc.player, RANGE));
        List<Map.Entry<Integer, ClientSpeech.Line>> lines = new ArrayList<>(ClientSpeech.all().entrySet());
        List<Object[]> near = new ArrayList<>();
        for (Map.Entry<Integer, ClientSpeech.Line> e : lines) {
            Entity speaker = mc.level.getEntity(e.getKey());
            if (speaker == null) continue;
            double d = speaker.distanceTo(mc.player);
            if (d <= RANGE) near.add(new Object[] {d, e.getValue()});
        }
        near.sort(Comparator.comparingDouble(o -> (double) o[0]));
        for (Object[] o : near) {
            if (shown.size() >= 2) break;
            ClientSpeech.Line line = (ClientSpeech.Line) o[1];
            String key = currentKey(line, now);
            if (key != null) shown.add(Component.translatable(key));
        }
        if (shown.isEmpty()) return;
        Font font = mc.font;
        int padX = 8;
        int padY = 4;
        int lineGap = 2;
        int boxGap = 4;
        int width = g.guiWidth() * 3 / 4;
        int bottom = g.guiHeight() - 72;
        for (int i = shown.size() - 1; i >= 0; i--) {
            var rows = font.split(shown.get(i), width);
            int textHeight = rows.size() * font.lineHeight + (rows.size() - 1) * lineGap;
            int maxW = 0;
            for (var row : rows) maxW = Math.max(maxW, font.width(row));
            int top = bottom - textHeight - padY * 2;
            int left = (g.guiWidth() - maxW) / 2 - padX;
            g.fill(left, top, left + maxW + padX * 2, bottom, 0xA0000000);
            int y = top + padY;
            for (var row : rows) {
                int x = (g.guiWidth() - font.width(row)) / 2;
                g.text(font, row, x, y, 0xFFFFFFFF, false);
                y += font.lineHeight + lineGap;
            }
            bottom = top - boxGap;
        }
    }

    /** The latest cue that has started, while the line is still playing. */
    private static String currentKey(ClientSpeech.Line line, long now) {
        long elapsed = now - line.startTick();
        if (elapsed > line.payload().durationTicks() + 10) return null;
        String key = null;
        for (SpeechPayload.Cue c : line.payload().cues()) {
            if (c.tick() <= elapsed) key = c.key();
        }
        // an empty cue is a gap between lines
        return key == null || key.isEmpty() ? null : key;
    }
}

package dev.villagernews.net;

import dev.villagernews.VillagerNews;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Tells clients that an entity started (or stopped) a voice line, so they can show its
 * subtitles and move its mouth.
 *
 * @param stop true when the line was cut off or finished early
 * @param cues subtitle translation keys with the tick (from the start) each appears at
 */
public record SpeechPayload(
        int entityId, boolean stop, String dialogId, int variant, String animation, int durationTicks, List<Cue> cues)
        implements CustomPacketPayload {

    public record Cue(int tick, String key) {}

    public static final Type<SpeechPayload> TYPE = new Type<>(VillagerNews.id("speech"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SpeechPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                buf.writeBoolean(p.stop);
                buf.writeUtf(p.dialogId);
                buf.writeVarInt(p.variant);
                buf.writeUtf(p.animation);
                buf.writeVarInt(p.durationTicks);
                buf.writeVarInt(p.cues.size());
                for (Cue c : p.cues) {
                    buf.writeVarInt(c.tick);
                    buf.writeUtf(c.key);
                }
            },
            buf -> {
                int id = buf.readVarInt();
                boolean stop = buf.readBoolean();
                String dialog = buf.readUtf();
                int variant = buf.readVarInt();
                String anim = buf.readUtf();
                int duration = buf.readVarInt();
                int n = buf.readVarInt();
                List<Cue> cues = new ArrayList<>(n);
                for (int i = 0; i < n; i++) cues.add(new Cue(buf.readVarInt(), buf.readUtf()));
                return new SpeechPayload(id, stop, dialog, variant, anim, duration, cues);
            });

    public static SpeechPayload stop(int entityId) {
        return new SpeechPayload(entityId, true, "", 0, "", 0, List.of());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}

package dev.villagernews.net;

import dev.villagernews.VillagerNews;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Tells clients that a villager joined (or left) a jukebox choir, so its animations can follow
 * the song.
 *
 * @param song the disc id, as in the add-on data's records
 * @param part the song part the villager sings, or "" for a dancer
 * @param role the add-on's role value ("joypuy" sings, "scpdks" dances), or "" when it stops
 * @param startTick the level game time the song started at
 * @param centre the jukebox
 * @param vocals whether a lead or harmony part has a singer (shared song cues need one)
 */
public record ChoirPayload(int entityId, String song, String part, String role, long startTick, BlockPos centre, boolean vocals)
        implements CustomPacketPayload {

    public static final Type<ChoirPayload> TYPE = new Type<>(VillagerNews.id("choir"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChoirPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                buf.writeUtf(p.song);
                buf.writeUtf(p.part);
                buf.writeUtf(p.role);
                buf.writeVarLong(p.startTick);
                buf.writeBlockPos(p.centre);
                buf.writeBoolean(p.vocals);
            },
            buf -> new ChoirPayload(buf.readVarInt(), buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readVarLong(),
                    buf.readBlockPos(), buf.readBoolean()));

    public static ChoirPayload stop(int entityId) {
        return new ChoirPayload(entityId, "", "", "", 0, BlockPos.ZERO, false);
    }

    public boolean stopped() {
        return role.isEmpty();
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}

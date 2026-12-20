package dev.villagernews.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.VillagerNews;
import dev.villagernews.engine.Engine;
import dev.villagernews.net.ChoirPayload;
import dev.villagernews.speech.SpeechManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The add-on's jukebox choir: while one of its discs plays, nearby villagers each take a part of
 * the song and sing it (on the Voice category), standing still and facing the jukebox. A few
 * villagers left over when every part is taken dance instead. The jukebox itself plays the backing track.
 */
public final class Choir {
    private Choir() {}

    /** How far from the jukebox villagers join in. */
    private static final double RANGE = 12;
    private static final String SING = "joypuy";
    private static final String DANCE = "scpdks";

    private record Part(String id, Identifier sound, boolean vocal) {}

    private record Member(Villager villager, Part part) {}

    private static final class Performance {
        final ServerLevel level;
        final BlockPos pos;
        final String song;
        final long start;
        final long end;
        final List<Member> members = new ArrayList<>();
        final List<Identifier> sounds = new ArrayList<>();

        Performance(ServerLevel level, BlockPos pos, String song, long start, long end) {
            this.level = level;
            this.pos = pos;
            this.song = song;
            this.start = start;
            this.end = end;
        }
    }

    private static final Map<String, JsonObject> SONGS = new HashMap<>();
    private static final List<Performance> PLAYING = new ArrayList<>();

    static void load(String id, JsonObject song) {
        SONGS.put(id, song);
    }

    static void clearSongs() {
        SONGS.clear();
    }

    /** The parts of a song, the lead vocal first and then the add-on's order. */
    private static List<Part> parts(JsonObject song) {
        List<Part> out = new ArrayList<>();
        if (!song.has("hhbech")) return out;
        for (JsonElement el : song.getAsJsonArray("hhbech")) {
            JsonObject p = el.getAsJsonObject();
            if (!p.has("id") || !p.has("aswuwr") || p.getAsJsonArray("aswuwr").isEmpty()) continue;
            String sound = p.getAsJsonArray("aswuwr").get(0).getAsJsonObject().get("sound").getAsString();
            sound = sound.substring(sound.indexOf(':') + 1);
            Part part = new Part(p.get("id").getAsString(), VillagerNews.id(sound), p.has("sxoeol"));
            if (p.has("sxoeol") && p.get("sxoeol").getAsString().equals("lead")) out.addFirst(part);
            else out.add(part);
        }
        return out;
    }

    public static boolean isSinging(Entity e) {
        for (Performance p : PLAYING) {
            for (Member m : p.members) if (m.villager == e) return true;
        }
        return false;
    }

    static void start(ServerLevel level, BlockPos pos, String songId) {
        stop(level, pos);
        JsonObject song = SONGS.get(songId);
        if (song == null) return;
        double duration = song.has("duration") ? song.get("duration").getAsDouble() : 60;
        long now = level.getGameTime();
        Performance perf = new Performance(level, pos, songId, now, now + (long) Math.ceil(20 * duration) + 10);

        Vec3 centre = Vec3.atCenterOf(pos);
        List<Villager> nearby = level.getEntitiesOfClass(Villager.class, new AABB(pos).inflate(RANGE),
                v -> v.isAlive() && !v.isBaby() && !v.isSleeping() && !v.isPassenger() && !isSinging(v));
        nearby.sort(Comparator.comparingDouble(v -> v.distanceToSqr(centre)));

        List<Part> parts = parts(song);
        int maxDancers = song.has("xmnwey") ? song.get("xmnwey").getAsInt() : 4;
        int singers = Math.min(parts.size(), nearby.size());
        boolean vocals = false;
        for (int i = 0; i < singers; i++) vocals |= parts.get(i).vocal;
        SpeechManager speech = Engine.running() ? Engine.get().speech() : null;
        for (int i = 0; i < nearby.size() && i < singers + maxDancers; i++) {
            Villager v = nearby.get(i);
            Part part = i < singers ? parts.get(i) : null;
            if (speech != null) speech.stop(v, SpeechManager.StopReason.INTERRUPTED);
            perf.members.add(new Member(v, part));
            if (part != null) {
                perf.sounds.add(part.sound);
                ClientboundSoundEntityPacket packet = new ClientboundSoundEntityPacket(
                        Holder.direct(SoundEvent.createVariableRangeEvent(part.sound)), SoundSource.VOICE, v, 1.0f, 1.0f,
                        ThreadLocalRandom.current().nextLong());
                for (ServerPlayer p : PlayerLookup.tracking(v)) p.connection.send(packet);
            }
            ChoirPayload payload = new ChoirPayload(v.getId(), songId, part == null ? "" : part.id,
                    part == null ? DANCE : SING, now, pos, vocals);
            for (ServerPlayer p : PlayerLookup.tracking(v)) {
                if (ServerPlayNetworking.canSend(p, ChoirPayload.TYPE)) ServerPlayNetworking.send(p, payload);
            }
        }
        if (!perf.members.isEmpty()) PLAYING.add(perf);
    }

    static void stop(ServerLevel level, BlockPos pos) {
        for (Iterator<Performance> it = PLAYING.iterator(); it.hasNext(); ) {
            Performance p = it.next();
            if (p.level == level && p.pos.equals(pos)) {
                it.remove();
                end(p);
            }
        }
    }

    private static void end(Performance perf) {
        for (Member m : perf.members) {
            ChoirPayload payload = ChoirPayload.stop(m.villager.getId());
            for (ServerPlayer p : PlayerLookup.tracking(m.villager)) {
                if (ServerPlayNetworking.canSend(p, ChoirPayload.TYPE)) ServerPlayNetworking.send(p, payload);
            }
        }
        if (perf.sounds.isEmpty()) return;
        for (ServerPlayer p : perf.level.players()) {
            if (p.blockPosition().distSqr(perf.pos) > 96 * 96) continue;
            for (Identifier id : perf.sounds) p.connection.send(new ClientboundStopSoundPacket(id, SoundSource.VOICE));
        }
    }

    /** Keeps singers in place and facing the jukebox, and ends finished songs. */
    public static void tick(MinecraftServer server) {
        if (PLAYING.isEmpty()) return;
        for (Iterator<Performance> it = PLAYING.iterator(); it.hasNext(); ) {
            Performance perf = it.next();
            if (perf.level.getGameTime() >= perf.end) {
                it.remove();
                end(perf);
                continue;
            }
            Vec3 centre = Vec3.atCenterOf(perf.pos);
            perf.members.removeIf(m -> !m.villager.isAlive() || m.villager.isRemoved());
            for (Member m : perf.members) {
                Villager v = m.villager;
                v.getNavigation().stop();
                v.getLookControl().setLookAt(centre.x, centre.y, centre.z);
            }
        }
    }

    public static void clear() {
        PLAYING.clear();
    }
}

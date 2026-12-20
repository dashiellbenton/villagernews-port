package dev.villagernews.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.VillagerNews;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.level.LevelAccessor;

/**
 * The add-on's music discs. The jukebox plays the backing track (its Java jukebox song) and
 * nearby villagers sing the parts on top, see {@link Choir}.
 */
public final class Records {
    private Records() {}

    /** Song id (the jukebox song key) to the disc id in the add-on data. */
    private static final Map<Identifier, String> DISCS = new HashMap<>();

    public static void load(JsonObject records) {
        DISCS.clear();
        Choir.clearSongs();
        for (Map.Entry<String, JsonElement> e : records.entrySet()) {
            JsonObject r = e.getValue().getAsJsonObject();
            DISCS.put(VillagerNews.id(e.getKey()), e.getKey());
            if (r.has("song")) Choir.load(e.getKey(), r.getAsJsonObject("song"));
        }
    }

    private static String disc(Holder<JukeboxSong> song) {
        return song.unwrapKey().map(ResourceKey::identifier).map(DISCS::get).orElse(null);
    }

    public static void started(LevelAccessor level, BlockPos pos, Holder<JukeboxSong> song) {
        if (!(level instanceof ServerLevel server)) return;
        String disc = disc(song);
        if (disc != null) Choir.start(server, pos.immutable(), disc);
    }

    public static void stopped(LevelAccessor level, BlockPos pos, Holder<JukeboxSong> song) {
        if (!(level instanceof ServerLevel server)) return;
        if (disc(song) != null) Choir.stop(server, pos);
    }
}

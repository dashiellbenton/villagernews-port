package dev.villagernews.speech;

import java.util.List;
import java.util.Map;

/**
 * One reaction's voice lines ("dialog set"): the variants that can play, plus the cooldowns
 * that keep villagers from repeating it.
 *
 * @param globalAll seconds before any villager may say anything after this plays
 * @param globalSpecific seconds before any villager may play this set again
 * @param entityAll seconds before the same villager may say anything again
 * @param entitySpecific seconds before the same villager may play this set again
 * @param tags extra cooldown groups shared between sets
 */
public record DialogSet(
        String id,
        List<Variant> variants,
        double globalAll,
        double globalSpecific,
        double entityAll,
        double entitySpecific,
        Map<String, TagCooldown> tags) {

    /**
     * @param duration seconds
     * @param cues subtitle lines, keyed by the second they appear at
     */
    public record Variant(String soundId, String animation, double duration, double weight, List<Cue> cues) {}

    public record Cue(double time, String key) {}

    public record TagCooldown(double allEntities, double specificEntity) {}

    public boolean hasTag(String tag) {
        return tags.containsKey(tag);
    }
}

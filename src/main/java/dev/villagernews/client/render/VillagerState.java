package dev.villagernews.client.render;

import com.geckolib.constant.dataticket.DataTicket;
import dev.villagernews.client.anim.Animator;
import java.util.Map;
import net.minecraft.resources.Identifier;

/**
 * What the villager renderer works out for one villager each frame.
 *
 * @param professionIndex the add-on's profession order (0 none, 9 weaponsmith, 14 nitwit)
 * @param bones this frame's animated bone transforms, in Bedrock units
 * @param skinHidden bones the add-on's skin pass hides right now ("name*" matches a prefix)
 * @param outfitHidden bones the biome and profession outfit passes hide
 * @param levelHidden bones the level badge pass hides
 */
record VillagerState(
        boolean baby,
        float scale,
        Identifier skin,
        Identifier type,
        Identifier profession,
        Identifier level,
        int professionIndex,
        Map<String, Animator.BoneTransform> bones,
        java.util.Set<String> skinHidden,
        java.util.Set<String> outfitHidden,
        java.util.Set<String> levelHidden) {

    static final DataTicket<VillagerState> TICKET = DataTicket.create("villagernews_villager", VillagerState.class);
}

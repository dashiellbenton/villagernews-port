package dev.villagernews;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.villagernews.engine.Characters;
import dev.villagernews.engine.Engine;
import dev.villagernews.engine.EntityFilter;
import dev.villagernews.speech.DialogSet;
import dev.villagernews.speech.SpeechManager;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/** {@code /villagernews status} and {@code /villagernews say <subtitle text or line id>} for checking the setup. */
final class VillagerNewsCommand {
    private VillagerNewsCommand() {}

    private static com.mojang.brigadier.arguments.ArgumentType<String> lineArgument() {
        //? if >=26.4 {
        return net.minecraft.commands.arguments.StringArgument.greedyString();
        //?} else {
        /*return StringArgumentType.greedyString();
        *///?}
    }

    /** Suggests subtitle text (quoted) containing what was typed so far. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggest(
            com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
        if (!Engine.running()) return b.buildFuture();
        String typed = Captions.key(Captions.unquote(b.getRemaining()));
        int n = 0;
        for (Captions.Entry e : Captions.all(Engine.get().data().dialogs())) {
            if (!typed.isEmpty() && !Captions.key(e.text()).contains(typed)) continue;
            b.suggest("\"" + e.text().replace("\"", "\\\"") + "\"");
            if (++n >= 200) break;
        }
        return b.buildFuture();
    }

    static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("villagernews")
                //? if >=26.4 {
                .requires(Commands.hasPermission(net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS))
                //?} else {
                /*.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                *///?}
                .then(Commands.literal("status").executes(c -> {
                    CommandSourceStack s = c.getSource();
                    if (!Engine.running()) {
                        s.sendFailure(Component.literal("Villager News is inactive: put VillagerNews.mcaddon in "
                                + VillagerNews.root() + " and restart."));
                        return 0;
                    }
                    Engine e = Engine.get();
                    s.sendSuccess(() -> Component.literal("Villager News: " + e.data().dialogs().size() + " voice line sets, "
                            + e.data().rules().size() + " reaction rules, " + e.speech().speakerCount() + " talking now."), false);
                    return 1;
                }))
                .then(Commands.literal("say").then(Commands.argument("line", lineArgument())
                        //? if >=26.4 {
                        .suggests(net.minecraft.commands.suggestions.SuggestionProviders.serverOnly((server, c, b) -> suggest(b)))
                        //?} else {
                        /*.suggests((c, b) -> suggest(b))
                        *///?}
                        .executes(c -> say(c.getSource(), StringArgumentType.getString(c, "line"))))));
    }

    /** Plays a line by subtitle text ("Ooh, shiny!") or by voice line set id (aaczpe). */
    private static int say(CommandSourceStack s, String input) {
        if (!Engine.running()) return 0;
        String id = Captions.unquote(input);
        DialogSet set;
        int variant = -1;
        List<Captions.Entry> matches = Captions.find(Engine.get().data().dialogs(), input);
        if (!matches.isEmpty()) {
            Captions.Entry m = matches.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(matches.size()));
            set = Engine.get().data().dialogs().get(m.setId());
            variant = m.variant();
            id = m.setId();
        } else {
            set = Engine.get().data().dialogs().get(id);
        }
        if (set == null) {
            s.sendFailure(Component.literal("No voice line says " + input));
            return 0;
        }
        List<Entity> near = EntityFilter.nearby((ServerLevel) s.getLevel(), s.getPosition(), 16,
                x -> Characters.kind(x) != null);
        if (near.isEmpty()) {
            s.sendFailure(Component.literal("No villager within 16 blocks"));
            return 0;
        }
        String shown = id;
        boolean ok = Engine.get().speech().play(near.get(0), set, null, SpeechManager.Override.ALL, variant).success();
        s.sendSuccess(() -> Component.literal(ok ? "Playing " + shown : "Could not play " + shown), false);
        return ok ? 1 : 0;
    }
}

package dev.villagernews.client.anim;

import dev.villagernews.molang.Molang;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The Molang scope for one entity's animations, with the current animation's context. */
public final class AnimScope implements Molang.Scope {
    final Map<String, Object> variables = new HashMap<>();
    final Map<String, Object> temps = new HashMap<>();
    final Queries queries;
    double self;
    double animTime;
    double stateTime;
    boolean anyFinished;
    boolean allFinished;

    /** Entity queries; animation-context queries are answered here. */
    public interface Queries {
        Object query(String name, List<Object> args);
    }

    AnimScope(Queries queries) {
        this.queries = queries;
    }

    @Override
    public Map<String, Object> variables() {
        return variables;
    }

    @Override
    public Map<String, Object> temps() {
        return temps;
    }

    @Override
    public double self() {
        return self;
    }

    @Override
    public Object query(String name, List<Object> args) {
        return switch (name) {
            case "anim_time" -> animTime;
            case "state_time" -> stateTime;
            case "any_animation_finished" -> anyFinished ? 1.0 : 0.0;
            case "all_animations_finished" -> allFinished ? 1.0 : 0.0;
            default -> queries.query(name, args);
        };
    }

    /** Runs one expression with fresh temps, as Bedrock does per expression. */
    Object run(Molang.Expr e) {
        temps.clear();
        return e.eval(this);
    }

    double num(Molang.Expr e) {
        return Molang.toNum(run(e));
    }
}

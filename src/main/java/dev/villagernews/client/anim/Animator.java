package dev.villagernews.client.anim;

import dev.villagernews.molang.Molang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs one entity's Bedrock animations each frame: entity scripts, the animate list,
 * controllers with blended transitions, timelines and one-shot animations. The result is a
 * transform per bone in Bedrock units (degrees, pixels, scale factors).
 */
public final class Animator {
    /** One bone's summed transform for this frame. */
    public static final class BoneTransform {
        public final double[] rotation = new double[3];
        public final double[] position = new double[3];
        public final double[] scale = {1, 1, 1};
        public boolean rotationRelativeToEntity;

        void reset() {
            for (int i = 0; i < 3; i++) {
                rotation[i] = 0;
                position[i] = 0;
                scale[i] = 1;
            }
        }
    }

    private static final class AnimInstance {
        double time;
        boolean fresh = true;
        boolean finished;
    }

    private static final class ControllerInstance {
        String state;
        double stateTime;
        boolean fresh = true;
        boolean anyFinished;
        boolean allFinished;
        AnimLibrary.State leaving;
        double leavingTime;
    }

    private final AnimLibrary lib;
    private final AnimScope scope;
    private final Map<String, AnimInstance> anims = new HashMap<>();
    private final Map<String, ControllerInstance> controllers = new HashMap<>();
    private final Map<String, BoneTransform> bones = new HashMap<>();
    private boolean initialized;
    private BedrockAnimation oneShot;
    private AnimInstance oneShotState;
    private final double[] tmp = new double[3];

    public Animator(AnimLibrary lib, AnimScope.Queries queries) {
        this.lib = lib;
        this.scope = new AnimScope(queries);
    }

    public Map<String, Object> variables() {
        return scope.variables;
    }

    /** The entity's {@code scripts.scale}, or 1. */
    public double scale() {
        return lib.scale == null ? 1 : scope.num(lib.scale);
    }

    /** Starts a one-shot animation by full name (a dialog mouth timeline), replacing any other. */
    public void playOneShot(String name, double startedSecondsAgo) {
        BedrockAnimation a = lib.oneShots.get(name);
        if (a == null) a = lib.animations.get(name);
        oneShot = a;
        oneShotState = new AnimInstance();
        oneShotState.time = Math.max(0, startedSecondsAgo);
    }

    public Map<String, BoneTransform> frame(double dt) {
        if (!initialized) {
            for (Molang.Expr e : lib.initialize) scope.run(e);
            initialized = true;
        }
        for (BoneTransform b : bones.values()) {
            b.reset();
            b.rotationRelativeToEntity = false;
        }
        for (Molang.Expr e : lib.preAnimation) scope.run(e);
        for (AnimLibrary.Entry e : lib.animate) play("", e, 1, dt);
        if (oneShot != null) {
            runAnimation(oneShot, oneShotState, 1, dt);
            if (oneShotState.finished) oneShot = null;
        }
        return bones;
    }

    private void play(String parent, AnimLibrary.Entry e, double weight, double dt) {
        String path = parent + "/" + e.name();
        double w = weight;
        if (e.blend() != null) w *= scope.num(e.blend());
        String full = lib.shortNames.getOrDefault(e.name(), e.name());
        AnimLibrary.Controller c = lib.controllers.get(full);
        if (w <= 0) {
            // Bedrock restarts an animation once its blend condition turns true again.
            AnimInstance a = anims.get(path);
            if (a != null) a.fresh = true;
            return;
        }
        if (c != null) {
            runController(path, c, w, dt);
            return;
        }
        BedrockAnimation a = lib.animations.get(full);
        if (a != null) runAnimation(a, anims.computeIfAbsent(path, k -> new AnimInstance()), w, dt);
    }

    private void runController(String path, AnimLibrary.Controller c, double w, double dt) {
        ControllerInstance ci = controllers.computeIfAbsent(path, k -> new ControllerInstance());
        if (ci.fresh) {
            ci.fresh = false;
            ci.state = c.initial();
            ci.stateTime = 0;
            AnimLibrary.State s = c.states().get(ci.state);
            if (s != null) for (Molang.Expr e : s.onEntry()) scope.run(e);
        }
        AnimLibrary.State st = c.states().get(ci.state);
        if (st == null) return;
        scope.stateTime = ci.stateTime;
        scope.anyFinished = ci.anyFinished;
        scope.allFinished = ci.allFinished;
        for (AnimLibrary.Transition t : st.transitions()) {
            AnimLibrary.State next = c.states().get(t.target());
            if (next == null) continue;
            scope.stateTime = ci.stateTime;
            scope.anyFinished = ci.anyFinished;
            scope.allFinished = ci.allFinished;
            if (!Molang.truthy(scope.run(t.condition()))) continue;
            for (Molang.Expr e : st.onExit()) scope.run(e);
            if (st.blendLength() > 0) {
                ci.leaving = st;
                ci.leavingTime = 0;
                // the old state's animations keep their time while fading out
                copyState(path, st.name(), "~out");
            } else {
                ci.leaving = null;
            }
            resetState(path, next.name());
            ci.state = next.name();
            ci.stateTime = 0;
            ci.anyFinished = false;
            ci.allFinished = false;
            for (Molang.Expr e : next.onEntry()) scope.run(e);
            st = next;
            break;
        }
        double fadeOut = 0;
        if (ci.leaving != null) {
            fadeOut = ci.leaving.blendOut(ci.leavingTime);
            if (fadeOut <= 0) ci.leaving = null;
        }
        String statePath = path + "#" + st.name();
        boolean any = false;
        boolean all = true;
        int count = 0;
        for (AnimLibrary.Entry e : st.animations()) {
            play(statePath, e, w * (1 - fadeOut), dt);
            AnimInstance a = anims.get(statePath + "/" + e.name());
            if (a != null && !a.fresh) {
                count++;
                any |= a.finished;
                all &= a.finished;
            }
        }
        ci.anyFinished = any;
        ci.allFinished = count == 0 || all;
        if (ci.leaving != null) {
            String outPath = path + "#" + ci.leaving.name() + "~out";
            for (AnimLibrary.Entry e : ci.leaving.animations()) play(outPath, e, w * fadeOut, dt);
            ci.leavingTime += dt;
        }
        ci.stateTime += dt;
    }

    private void resetState(String path, String state) {
        String prefix = path + "#" + state + "/";
        for (Map.Entry<String, AnimInstance> a : anims.entrySet()) {
            if (a.getKey().startsWith(prefix)) a.getValue().fresh = true;
        }
        for (Map.Entry<String, ControllerInstance> c : controllers.entrySet()) {
            if (c.getKey().startsWith(prefix)) c.getValue().fresh = true;
        }
    }

    private void copyState(String path, String state, String suffix) {
        String prefix = path + "#" + state + "/";
        String target = path + "#" + state + suffix + "/";
        List<Map.Entry<String, AnimInstance>> list = new ArrayList<>(anims.entrySet());
        for (Map.Entry<String, AnimInstance> a : list) {
            if (!a.getKey().startsWith(prefix)) continue;
            AnimInstance copy = new AnimInstance();
            copy.time = a.getValue().time;
            copy.fresh = a.getValue().fresh;
            copy.finished = a.getValue().finished;
            anims.put(target + a.getKey().substring(prefix.length()), copy);
        }
    }

    private void runAnimation(BedrockAnimation a, AnimInstance in, double w, double dt) {
        scope.temps.clear();
        double from;
        if (in.fresh) {
            in.fresh = false;
            in.time = 0;
            in.finished = false;
            from = -1;
        } else {
            from = in.time;
        }
        double next;
        if (from < 0) {
            next = 0;
        } else if (a.animTimeUpdate != null) {
            scope.animTime = in.time;
            next = scope.num(a.animTimeUpdate);
        } else {
            next = in.time + dt;
        }
        double len = a.length;
        in.finished = false;
        if (len > 0 && next >= len) {
            switch (a.loop) {
                case LOOP -> {
                    fire(a, from, len);
                    next = next % len;
                    from = -1;
                    in.finished = true;
                }
                case HOLD -> {
                    next = len;
                    in.finished = true;
                }
                case ONCE -> in.finished = true;
            }
        }
        fire(a, from, next);
        in.time = next;
        if (a.loop == BedrockAnimation.Loop.ONCE && in.finished) return;
        double weight = w;
        if (a.blendWeight != null) {
            scope.animTime = next;
            weight *= scope.num(a.blendWeight);
        }
        if (weight <= 0 || a.bones.isEmpty()) return;
        scope.animTime = next;
        for (BedrockAnimation.BoneChannels bc : a.bones) {
            BoneTransform t = bones.computeIfAbsent(bc.bone(), k -> new BoneTransform());
            if (a.overridePrevious) t.reset();
            if (bc.rotation() != null) {
                bc.rotation().eval(scope, next, tmp, t.rotation);
                for (int i = 0; i < 3; i++) t.rotation[i] += tmp[i] * weight;
            }
            if (bc.position() != null) {
                bc.position().eval(scope, next, tmp, t.position);
                for (int i = 0; i < 3; i++) t.position[i] += tmp[i] * weight;
            }
            if (bc.scale() != null) {
                bc.scale().eval(scope, next, tmp, t.scale);
                for (int i = 0; i < 3; i++) t.scale[i] *= 1 + (tmp[i] - 1) * weight;
            }
            if (bc.rotationRelativeToEntity()) t.rotationRelativeToEntity = true;
        }
    }

    /** Runs timeline events in (from, to]; from &lt; 0 includes time 0. */
    private void fire(BedrockAnimation a, double from, double to) {
        if (a.timeline.isEmpty()) return;
        for (Map.Entry<Double, List<Molang.Expr>> e : a.timeline.entrySet()) {
            double t = e.getKey();
            if ((from < 0 ? t >= 0 : t > from) && t <= to) {
                for (Molang.Expr x : e.getValue()) scope.run(x);
            }
        }
    }
}

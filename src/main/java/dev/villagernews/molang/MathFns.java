package dev.villagernews.molang;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Bedrock's {@code Math.*} functions. Angles are in degrees. */
final class MathFns {
    private MathFns() {}

    static Molang.Expr of(String fn, List<Molang.Expr> a) {
        Molang.Expr x = a.size() > 0 ? a.get(0) : Molang.ZERO;
        Molang.Expr y = a.size() > 1 ? a.get(1) : Molang.ZERO;
        Molang.Expr z = a.size() > 2 ? a.get(2) : Molang.ZERO;
        return switch (fn) {
            case "abs" -> s -> Math.abs(x.num(s));
            case "sin" -> s -> Math.sin(Math.toRadians(x.num(s)));
            case "cos" -> s -> Math.cos(Math.toRadians(x.num(s)));
            case "asin" -> s -> Math.toDegrees(Math.asin(x.num(s)));
            case "acos" -> s -> Math.toDegrees(Math.acos(x.num(s)));
            case "atan" -> s -> Math.toDegrees(Math.atan(x.num(s)));
            case "atan2" -> s -> Math.toDegrees(Math.atan2(x.num(s), y.num(s)));
            case "sqrt" -> s -> Math.sqrt(Math.max(0, x.num(s)));
            case "exp" -> s -> Math.exp(x.num(s));
            case "ln" -> s -> Math.log(x.num(s));
            case "pow" -> s -> Math.pow(x.num(s), y.num(s));
            case "floor" -> s -> Math.floor(x.num(s));
            case "ceil" -> s -> Math.ceil(x.num(s));
            case "round" -> s -> (double) Math.round(x.num(s));
            case "trunc" -> s -> (double) (long) x.num(s);
            case "mod" -> s -> {
                double b = y.num(s);
                return b == 0 ? 0.0 : x.num(s) % b;
            };
            case "min" -> s -> Math.min(x.num(s), y.num(s));
            case "max" -> s -> Math.max(x.num(s), y.num(s));
            case "clamp" -> s -> Math.max(y.num(s), Math.min(z.num(s), x.num(s)));
            case "lerp" -> s -> {
                double from = x.num(s);
                return from + (y.num(s) - from) * z.num(s);
            };
            case "lerprotate" -> s -> {
                double from = x.num(s);
                double diff = wrap(y.num(s) - from);
                return from + diff * z.num(s);
            };
            case "hermite_blend" -> s -> {
                double t = x.num(s);
                return 3 * t * t - 2 * t * t * t;
            };
            case "copy_sign" -> s -> Math.copySign(x.num(s), y.num(s));
            case "sign" -> s -> Math.signum(x.num(s));
            case "pi" -> s -> Math.PI;
            case "random" -> s -> {
                double lo = x.num(s);
                double hi = y.num(s);
                return lo + ThreadLocalRandom.current().nextDouble() * (hi - lo);
            };
            case "random_integer" -> s -> {
                long lo = Math.round(x.num(s));
                long hi = Math.round(y.num(s));
                return (double) (hi <= lo ? lo : ThreadLocalRandom.current().nextLong(lo, hi + 1));
            };
            case "die_roll" -> s -> {
                int n = (int) x.num(s);
                double lo = y.num(s);
                double hi = z.num(s);
                double sum = 0;
                for (int i = 0; i < n; i++) sum += lo + ThreadLocalRandom.current().nextDouble() * (hi - lo);
                return sum;
            };
            case "ease_in_out_cubic" -> s -> ease(x.num(s), y.num(s), z.num(s));
            case "ease_in_cubic" -> s -> {
                double t = z.num(s);
                return x.num(s) + (y.num(s) - x.num(s)) * t * t * t;
            };
            case "ease_out_cubic" -> s -> {
                double t = 1 - z.num(s);
                return x.num(s) + (y.num(s) - x.num(s)) * (1 - t * t * t);
            };
            case "ease_in_out_sine" -> s -> {
                double t = z.num(s);
                return x.num(s) + (y.num(s) - x.num(s)) * (-(Math.cos(Math.PI * t) - 1) / 2);
            };
            case "ease_in_out_quad" -> s -> {
                double t = z.num(s);
                double k = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
                return x.num(s) + (y.num(s) - x.num(s)) * k;
            };
            case "min_angle" -> s -> wrap(x.num(s));
            default -> Molang.ZERO;
        };
    }

    private static double ease(double a, double b, double t) {
        double k = t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
        return a + (b - a) * k;
    }

    private static double wrap(double deg) {
        deg %= 360;
        if (deg >= 180) deg -= 360;
        if (deg < -180) deg += 360;
        return deg;
    }
}

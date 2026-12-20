package dev.villagernews.molang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A small Molang interpreter covering what the add-on's client scripts use: numbers and
 * strings, {@code v./t./q./c./Math.} names, struct paths ({@code v.a.b.c}), assignments,
 * statement lists, blocks with {@code return}, {@code ?:}, {@code ??}, {@code loop},
 * {@code break}/{@code continue} and {@code this}.
 *
 * <p>Values are {@link Double}, {@link String} or {@link Struct}. Unknown names read as 0,
 * as in Bedrock. Trig functions take and return degrees.
 */
public final class Molang {
    private Molang() {}

    /** A compiled expression. */
    public interface Expr {
        Object eval(Scope s);

        default double num(Scope s) {
            return toNum(eval(s));
        }
    }

    /** Nested values from queries such as {@code q.bone_orientation_trs}. */
    public record Struct(Map<String, Object> fields) {}

    /** What an expression can see while it runs. */
    public interface Scope {
        Map<String, Object> variables();

        Map<String, Object> temps();

        /** A query ({@code q.name} or {@code q.name(args)}); {@code args} is empty without parentheses. */
        Object query(String name, List<Object> args);

        /** {@code this}: the value of the channel being worked out, before this animation. */
        double self();
    }

    public static final Expr ZERO = s -> 0.0;
    private static final Map<String, Expr> CACHE = new HashMap<>();
    private static int parseErrors;

    /** Compiles once and caches; bad input logs nothing and evaluates to 0. */
    public static synchronized Expr compile(String src) {
        Expr e = CACHE.get(src);
        if (e != null) return e;
        try {
            e = new Parser(src).parseProgram();
        } catch (RuntimeException ex) {
            if (parseErrors++ < 10) {
                dev.villagernews.VillagerNews.LOG.warn("Could not read Molang '{}': {}", src, ex.toString());
            }
            e = ZERO;
        }
        CACHE.put(src, e);
        return e;
    }

    /** A JSON value from an animation file: a number, or a Molang string. */
    public static Expr of(com.google.gson.JsonElement el) {
        if (el == null || el.isJsonNull()) return ZERO;
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            double d = el.getAsDouble();
            return s -> d;
        }
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            double d = el.getAsBoolean() ? 1 : 0;
            return s -> d;
        }
        return compile(el.getAsString());
    }

    public static double toNum(Object o) {
        if (o instanceof Double d) return d;
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof Boolean b) return b ? 1 : 0;
        return 0;
    }

    public static boolean truthy(Object o) {
        if (o instanceof String str) return !str.isEmpty();
        if (o instanceof Struct) return true;
        return toNum(o) != 0;
    }

    private static Double bool(boolean b) {
        return b ? 1.0 : 0.0;
    }

    // Control flow inside a program.
    private static final class Return extends RuntimeException {
        final Object value;

        Return(Object value) {
            super(null, null, false, false);
            this.value = value;
        }
    }

    private static final class Break extends RuntimeException {
        Break() {
            super(null, null, false, false);
        }
    }

    private static final class Continue extends RuntimeException {
        Continue() {
            super(null, null, false, false);
        }
    }

    // ---- names -------------------------------------------------------------------

    /** Reads {@code v.path} / {@code t.path}, walking stored structs when needed. */
    static Object read(Map<String, Object> map, String path) {
        Object v = map.get(path);
        if (v != null) return v;
        int dot = path.indexOf('.');
        while (dot > 0) {
            Object base = map.get(path.substring(0, dot));
            if (base instanceof Struct st) {
                Object cur = st;
                for (String part : path.substring(dot + 1).split("\\.")) {
                    if (!(cur instanceof Struct c)) return 0.0;
                    cur = c.fields().get(part);
                    if (cur == null) return 0.0;
                }
                return cur;
            }
            dot = path.indexOf('.', dot + 1);
        }
        return null;
    }

    /** Writes a value; a struct is stored whole and also flattened so dotted reads find it. */
    static void write(Map<String, Object> map, String path, Object value) {
        map.put(path, value);
        if (value instanceof Struct st) flatten(map, path, st);
    }

    private static void flatten(Map<String, Object> map, String prefix, Struct st) {
        for (Map.Entry<String, Object> f : st.fields().entrySet()) {
            String p = prefix + "." + f.getKey();
            if (f.getValue() instanceof Struct inner) {
                map.put(p, 0.0);
                flatten(map, p, inner);
            } else {
                map.put(p, f.getValue());
            }
        }
    }

    // ---- parser ------------------------------------------------------------------

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) {
            this.src = src;
        }

        Expr parseProgram() {
            List<Expr> stmts = new ArrayList<>();
            boolean complex = false;
            skip();
            while (pos < src.length()) {
                if (peek(';')) {
                    pos++;
                    complex = true;
                    skip();
                    continue;
                }
                stmts.add(parseStatement());
                skip();
                if (peek(';')) {
                    complex = true;
                }
            }
            if (stmts.isEmpty()) return ZERO;
            if (!complex && stmts.size() == 1) {
                Expr only = stmts.getFirst();
                return s -> {
                    try {
                        return only.eval(s);
                    } catch (Return r) {
                        return r.value;
                    }
                };
            }
            Expr[] arr = stmts.toArray(Expr[]::new);
            // A statement list's value is whatever it returns, else 0.
            return s -> {
                try {
                    for (Expr e : arr) e.eval(s);
                    return 0.0;
                } catch (Return r) {
                    return r.value;
                }
            };
        }

        private Expr parseStatement() {
            skip();
            if (word("return")) {
                Expr v = parseExpr();
                return s -> {
                    throw new Return(v.eval(s));
                };
            }
            if (word("break")) {
                return s -> {
                    throw new Break();
                };
            }
            if (word("continue")) {
                return s -> {
                    throw new Continue();
                };
            }
            return parseExpr();
        }

        private Expr parseBlock() {
            // after '{'
            List<Expr> stmts = new ArrayList<>();
            skip();
            while (!peek('}')) {
                if (pos >= src.length()) throw new IllegalStateException("unclosed {");
                if (peek(';')) {
                    pos++;
                    skip();
                    continue;
                }
                stmts.add(parseStatement());
                skip();
            }
            pos++;
            Expr[] arr = stmts.toArray(Expr[]::new);
            return s -> {
                for (Expr e : arr) e.eval(s);
                return 0.0;
            };
        }

        Expr parseExpr() {
            return parseAssign();
        }

        private Expr parseAssign() {
            Expr left = parseTernary();
            skip();
            if (peek('=') && !peekAt(1, '=')) {
                pos++;
                Expr right = parseAssign();
                if (!(left instanceof Name n)) return right; // assigning to anything else does nothing
                String path = n.path();
                if (n.variable()) {
                    return s -> {
                        Object v = right.eval(s);
                        write(s.variables(), path, v);
                        return v;
                    };
                }
                return s -> {
                    Object v = right.eval(s);
                    write(s.temps(), path, v);
                    return v;
                };
            }
            return left;
        }

        private Expr parseTernary() {
            Expr cond = parseCoalesce();
            skip();
            if (peek('?') && !peekAt(1, '?')) {
                pos++;
                Expr a = parseTernary();
                skip();
                if (peek(':')) {
                    pos++;
                    Expr b = parseTernary();
                    return s -> truthy(cond.eval(s)) ? a.eval(s) : b.eval(s);
                }
                return s -> truthy(cond.eval(s)) ? a.eval(s) : 0.0;
            }
            return cond;
        }

        private Expr parseCoalesce() {
            Expr left = parseOr();
            skip();
            while (peek('?') && peekAt(1, '?')) {
                pos += 2;
                Expr l = left;
                Expr r = parseOr();
                left = s -> {
                    Object v = l instanceof Name n ? n.raw(s) : l.eval(s);
                    return v == null ? r.eval(s) : v;
                };
                skip();
            }
            return left;
        }

        private Expr parseOr() {
            Expr left = parseAnd();
            skip();
            while (peek('|') && peekAt(1, '|')) {
                pos += 2;
                Expr l = left;
                Expr r = parseAnd();
                left = s -> bool(truthy(l.eval(s)) || truthy(r.eval(s)));
                skip();
            }
            return left;
        }

        private Expr parseAnd() {
            Expr left = parseEquality();
            skip();
            while (peek('&') && peekAt(1, '&')) {
                pos += 2;
                Expr l = left;
                Expr r = parseEquality();
                left = s -> bool(truthy(l.eval(s)) && truthy(r.eval(s)));
                skip();
            }
            return left;
        }

        private Expr parseEquality() {
            Expr left = parseRelational();
            skip();
            while ((peek('=') && peekAt(1, '=')) || (peek('!') && peekAt(1, '='))) {
                boolean eq = peek('=');
                pos += 2;
                Expr l = left;
                Expr r = parseRelational();
                left = s -> {
                    Object a = l.eval(s);
                    Object b = r.eval(s);
                    boolean same = (a instanceof String || b instanceof String)
                            ? String.valueOf(a).equals(String.valueOf(b)) : toNum(a) == toNum(b);
                    return bool(eq == same);
                };
                skip();
            }
            return left;
        }

        private Expr parseRelational() {
            Expr left = parseAdditive();
            skip();
            while (peek('<') || peek('>')) {
                char op = src.charAt(pos);
                boolean orEq = peekAt(1, '=');
                pos += orEq ? 2 : 1;
                Expr l = left;
                Expr r = parseAdditive();
                if (op == '<') left = orEq ? s -> bool(l.num(s) <= r.num(s)) : s -> bool(l.num(s) < r.num(s));
                else left = orEq ? s -> bool(l.num(s) >= r.num(s)) : s -> bool(l.num(s) > r.num(s));
                skip();
            }
            return left;
        }

        private Expr parseAdditive() {
            Expr left = parseMultiplicative();
            skip();
            while ((peek('+') || peek('-')) && !peekAt(1, '>')) {
                char op = src.charAt(pos++);
                Expr l = left;
                Expr r = parseMultiplicative();
                left = op == '+' ? s -> l.num(s) + r.num(s) : s -> l.num(s) - r.num(s);
                skip();
            }
            return left;
        }

        private Expr parseMultiplicative() {
            Expr left = parseUnary();
            skip();
            while (peek('*') || peek('/')) {
                char op = src.charAt(pos++);
                Expr l = left;
                Expr r = parseUnary();
                left = op == '*' ? s -> l.num(s) * r.num(s) : s -> {
                    double d = r.num(s);
                    return d == 0 ? 0.0 : l.num(s) / d;
                };
                skip();
            }
            return left;
        }

        private Expr parseUnary() {
            skip();
            if (peek('!')) {
                pos++;
                Expr e = parseUnary();
                return s -> bool(!truthy(e.eval(s)));
            }
            if (peek('-')) {
                pos++;
                Expr e = parseUnary();
                return s -> -e.num(s);
            }
            if (peek('+')) {
                pos++;
                return parseUnary();
            }
            return parseArrow();
        }

        private Expr parseArrow() {
            Expr left = parsePrimary();
            skip();
            while (peek('-') && peekAt(1, '>')) {
                pos += 2;
                parsePrimary(); // other entities are not modelled: the result is 0
                left = ZERO;
                skip();
            }
            return left;
        }

        private Expr parsePrimary() {
            skip();
            if (pos >= src.length()) throw new IllegalStateException("unexpected end");
            char c = src.charAt(pos);
            if (c == '(') {
                pos++;
                Expr e = parseExpr();
                skip();
                expect(')');
                return e;
            }
            if (c == '{') {
                pos++;
                return parseBlock();
            }
            if (c == '\'') {
                int end = src.indexOf('\'', pos + 1);
                if (end < 0) throw new IllegalStateException("unclosed string");
                String str = src.substring(pos + 1, end);
                pos = end + 1;
                return s -> str;
            }
            if (Character.isDigit(c) || c == '.') {
                int start = pos;
                while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) pos++;
                double d = Double.parseDouble(src.substring(start, pos));
                if (pos < src.length() && (src.charAt(pos) == 'f' || src.charAt(pos) == 'F')) pos++;
                return s -> d;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = pos;
                while (pos < src.length()) {
                    char ch = src.charAt(pos);
                    if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '.') pos++;
                    else break;
                }
                String name = src.substring(start, pos).toLowerCase(Locale.ROOT);
                skip();
                List<Expr> args = null;
                if (peek('(')) {
                    pos++;
                    args = new ArrayList<>();
                    skip();
                    while (!peek(')')) {
                        args.add(parseExpr());
                        skip();
                        if (peek(',')) pos++;
                        skip();
                        if (pos >= src.length()) throw new IllegalStateException("unclosed (");
                    }
                    pos++;
                }
                return name(name, args);
            }
            throw new IllegalStateException("unexpected '" + c + "' at " + pos);
        }

        private Expr name(String name, List<Expr> args) {
            if (name.equals("true")) return s -> 1.0;
            if (name.equals("false")) return s -> 0.0;
            if (name.equals("this")) return s -> s.self();
            if (name.equals("loop") && args != null && args.size() == 2) {
                Expr count = args.get(0);
                Expr body = args.get(1);
                return s -> {
                    int n = (int) Math.min(1024, count.num(s));
                    for (int i = 0; i < n; i++) {
                        try {
                            body.eval(s);
                        } catch (Break b) {
                            break;
                        } catch (Continue cont) {
                            // next round
                        }
                    }
                    return 0.0;
                };
            }
            if (name.startsWith("math.")) return MathFns.of(name.substring(5), args == null ? List.of() : args);
            if (name.startsWith("variable.")) name = "v." + name.substring(9);
            else if (name.startsWith("temp.")) name = "t." + name.substring(5);
            else if (name.startsWith("query.")) name = "q." + name.substring(6);
            else if (name.startsWith("context.")) name = "c." + name.substring(8);
            if (name.startsWith("q.")) {
                String q = name.substring(2);
                Expr[] a = args == null ? new Expr[0] : args.toArray(Expr[]::new);
                return s -> {
                    List<Object> vals = new ArrayList<>(a.length);
                    for (Expr e : a) vals.add(e.eval(s));
                    Object r = s.query(q, vals);
                    return r == null ? 0.0 : r;
                };
            }
            if (name.startsWith("v.")) return new Name(true, name.substring(2));
            if (name.startsWith("t.")) return new Name(false, name.substring(2));
            if (name.startsWith("c.")) return ZERO;
            return ZERO;
        }

        private boolean word(String w) {
            if (src.regionMatches(true, pos, w, 0, w.length())) {
                int end = pos + w.length();
                if (end >= src.length() || !(Character.isLetterOrDigit(src.charAt(end)) || src.charAt(end) == '_')) {
                    pos = end;
                    return true;
                }
            }
            return false;
        }

        private void skip() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        private boolean peek(char c) {
            return pos < src.length() && src.charAt(pos) == c;
        }

        private boolean peekAt(int off, char c) {
            return pos + off < src.length() && src.charAt(pos + off) == c;
        }

        private void expect(char c) {
            if (!peek(c)) throw new IllegalStateException("expected '" + c + "' at " + pos);
            pos++;
        }
    }

    /** A variable or temp read; {@link #raw} gives null when unset, for {@code ??}. */
    private record Name(boolean variable, String path) implements Expr {
        Object raw(Scope s) {
            return read(variable ? s.variables() : s.temps(), path);
        }

        @Override
        public Object eval(Scope s) {
            Object v = raw(s);
            return v == null ? 0.0 : v;
        }
    }
}

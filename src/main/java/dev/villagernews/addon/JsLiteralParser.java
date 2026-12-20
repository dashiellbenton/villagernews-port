package dev.villagernews.addon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Parses the subset of JavaScript literal syntax that minifiers emit for data tables:
 * objects with bare or quoted keys, arrays, strings in any quote style, numbers such as
 * {@code .5} or {@code 8e3}, {@code !0}/{@code !1}, {@code true}/{@code false},
 * {@code null} and {@code void 0}.
 */
public final class JsLiteralParser {
    private final String src;
    private int pos;

    private JsLiteralParser(String src, int pos) {
        this.src = src;
        this.pos = pos;
    }

    /** Parses one literal starting at {@code start}. */
    public static Result parse(String src, int start) {
        JsLiteralParser p = new JsLiteralParser(src, start);
        JsonElement value = p.value();
        return new Result(value, p.pos);
    }

    public record Result(JsonElement value, int end) {}

    private JsonElement value() {
        skipSpace();
        char c = peek();
        switch (c) {
            case '{':
                return object();
            case '[':
                return array();
            case '"':
            case '\'':
            case '`':
                return new JsonPrimitive(string());
            case '!': {
                pos++;
                char d = src.charAt(pos++);
                if (d == '0') return new JsonPrimitive(true);
                if (d == '1') return new JsonPrimitive(false);
                throw error("unexpected !" + d);
            }
            default:
                break;
        }
        if (c == '-' || c == '+' || c == '.' || Character.isDigit(c)) return number();
        if (src.startsWith("true", pos)) {
            pos += 4;
            return new JsonPrimitive(true);
        }
        if (src.startsWith("false", pos)) {
            pos += 5;
            return new JsonPrimitive(false);
        }
        if (src.startsWith("null", pos)) {
            pos += 4;
            return JsonNull.INSTANCE;
        }
        if (src.startsWith("void 0", pos)) {
            pos += 6;
            return JsonNull.INSTANCE;
        }
        if (src.startsWith("1/0", pos)) {
            pos += 3;
            return new JsonPrimitive(Double.MAX_VALUE);
        }
        throw error("unexpected character '" + c + "'");
    }

    private JsonObject object() {
        expect('{');
        JsonObject obj = new JsonObject();
        skipSpace();
        if (peek() == '}') {
            pos++;
            return obj;
        }
        while (true) {
            skipSpace();
            String key;
            char c = peek();
            if (c == '"' || c == '\'' || c == '`') {
                key = string();
            } else if (c == '[') {
                // computed key: [expr] -- only string/number literals are supported
                pos++;
                JsonElement k = value();
                skipSpace();
                expect(']');
                key = k.getAsString();
            } else {
                int s = pos;
                while (pos < src.length() && isIdentChar(src.charAt(pos))) pos++;
                if (s == pos) throw error("expected key");
                key = src.substring(s, pos);
            }
            skipSpace();
            expect(':');
            JsonElement v = value();
            obj.add(key, v);
            skipSpace();
            char d = src.charAt(pos++);
            if (d == '}') return obj;
            if (d != ',') throw error("expected , or } in object");
            skipSpace();
            if (peek() == '}') {
                pos++;
                return obj;
            }
        }
    }

    private JsonArray array() {
        expect('[');
        JsonArray arr = new JsonArray();
        skipSpace();
        if (peek() == ']') {
            pos++;
            return arr;
        }
        while (true) {
            skipSpace();
            if (peek() == ',') {
                // elision
                arr.add(JsonNull.INSTANCE);
                pos++;
                continue;
            }
            arr.add(value());
            skipSpace();
            char d = src.charAt(pos++);
            if (d == ']') return arr;
            if (d != ',') throw error("expected , or ] in array");
            skipSpace();
            if (peek() == ']') {
                pos++;
                return arr;
            }
        }
    }

    /** Reads a quoted string literal and returns its unescaped value. */
    public static String readString(String src, int start) {
        return new JsLiteralParser(src, start).string();
    }

    private String string() {
        char quote = src.charAt(pos++);
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = src.charAt(pos++);
            if (c == quote) return sb.toString();
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            char e = src.charAt(pos++);
            switch (e) {
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> sb.append('\r');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'v' -> sb.append('\u000b');
                case '0' -> sb.append('\0');
                case 'x' -> {
                    sb.append((char) Integer.parseInt(src.substring(pos, pos + 2), 16));
                    pos += 2;
                }
                case 'u' -> {
                    if (src.charAt(pos) == '{') {
                        int close = src.indexOf('}', pos);
                        sb.appendCodePoint(Integer.parseInt(src.substring(pos + 1, close), 16));
                        pos = close + 1;
                    } else {
                        sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                        pos += 4;
                    }
                }
                case '\n' -> {
                    // line continuation
                }
                default -> sb.append(e);
            }
        }
    }

    private JsonPrimitive number() {
        int s = pos;
        if (peek() == '-' || peek() == '+') pos++;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isDigit(c) || c == '.' || c == 'e' || c == 'E') {
                pos++;
            } else if ((c == '-' || c == '+') && (src.charAt(pos - 1) == 'e' || src.charAt(pos - 1) == 'E')) {
                pos++;
            } else {
                break;
            }
        }
        String text = src.substring(s, pos);
        double d = Double.parseDouble(text);
        if (d == Math.rint(d) && Math.abs(d) < 1e15 && !text.contains(".") && !text.contains("e") && !text.contains("E")) {
            return new JsonPrimitive((long) d);
        }
        return new JsonPrimitive(d);
    }

    private static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private void skipSpace() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
            } else if (c == '/' && pos + 1 < src.length() && src.charAt(pos + 1) == '*') {
                pos = src.indexOf("*/", pos + 2) + 2;
            } else if (c == '/' && pos + 1 < src.length() && src.charAt(pos + 1) == '/') {
                int nl = src.indexOf('\n', pos);
                pos = nl < 0 ? src.length() : nl + 1;
            } else {
                break;
            }
        }
    }

    private char peek() {
        return src.charAt(pos);
    }

    private void expect(char c) {
        if (src.charAt(pos) != c) throw error("expected '" + c + "'");
        pos++;
    }

    private IllegalStateException error(String msg) {
        int from = Math.max(0, pos - 40);
        int to = Math.min(src.length(), pos + 40);
        return new IllegalStateException(msg + " at " + pos + ": ..." + src.substring(from, to) + "...");
    }
}

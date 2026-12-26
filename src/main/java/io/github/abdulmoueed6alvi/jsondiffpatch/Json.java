package io.github.abdulmoueed6alvi.jsondiffpatch;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads and writes JSON the way JavaScript's {@code JSON.parse} and
 * {@code JSON.stringify} do, so deltas come out byte for byte as
 * jsondiffpatch writes them.
 *
 * <p>{@link #parse(String)} gives {@code LinkedHashMap<String, Object>} for
 * objects (keys in their order), {@code ArrayList<Object>} for arrays,
 * {@code Double} for numbers, {@code String}, {@code Boolean} and
 * {@code null}. {@link #stringify(Object)} writes object keys in JavaScript's
 * order (integer-like keys first), numbers as JavaScript prints them
 * ({@code 1e+21}, {@code 0.000001}) and the same string escapes.
 */
public final class Json {
    private static final int MAX_DEPTH = 10000;
    private static final DateTimeFormatter REST =
        DateTimeFormatter.ofPattern("-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private final String text;
    private int pos;

    private Json(String text) {
        this.text = text;
    }

    /**
     * Parses JSON text as {@code JSON.parse} does: duplicate keys keep their
     * first place and their last value, and lone surrogate escapes survive.
     *
     * @param text the JSON text
     * @return the value
     * @throws IllegalArgumentException when the text is not valid JSON
     */
    public static Object parse(String text) {
        Json p = new Json(text);
        p.skipSpace();
        Object v = p.value(0);
        p.skipSpace();
        if (p.pos != text.length()) {
            throw p.error("unexpected data after the JSON value");
        }
        return v;
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException("jsondiffpatch: invalid JSON at offset " + pos + ": " + message);
    }

    private void skipSpace() {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                break;
            }
            pos++;
        }
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH) {
            throw error("nested too deeply");
        }
        if (pos >= text.length()) {
            throw error("unexpected end");
        }
        char c = text.charAt(pos);
        switch (c) {
            case '{':
                return object(depth);
            case '[':
                return array(depth);
            case '"':
                return string();
            case 't':
                return literal("true", Boolean.TRUE);
            case 'f':
                return literal("false", Boolean.FALSE);
            case 'n':
                return literal("null", null);
            default:
                if (c == '-' || (c >= '0' && c <= '9')) {
                    return number();
                }
                throw error("unexpected character '" + c + "'");
        }
    }

    private Object literal(String word, Object v) {
        if (!text.startsWith(word, pos)) {
            throw error("expected " + word);
        }
        pos += word.length();
        return v;
    }

    private Map<String, Object> object(int depth) {
        Map<String, Object> out = new LinkedHashMap<>();
        pos++;
        skipSpace();
        if (pos < text.length() && text.charAt(pos) == '}') {
            pos++;
            return out;
        }
        while (true) {
            skipSpace();
            if (pos >= text.length() || text.charAt(pos) != '"') {
                throw error("expected a string key");
            }
            String key = string();
            skipSpace();
            if (pos >= text.length() || text.charAt(pos) != ':') {
                throw error("expected ':'");
            }
            pos++;
            skipSpace();
            out.put(key, value(depth + 1));
            skipSpace();
            if (pos < text.length() && text.charAt(pos) == ',') {
                pos++;
                continue;
            }
            if (pos < text.length() && text.charAt(pos) == '}') {
                pos++;
                return out;
            }
            throw error("expected ',' or '}'");
        }
    }

    private List<Object> array(int depth) {
        List<Object> out = new ArrayList<>();
        pos++;
        skipSpace();
        if (pos < text.length() && text.charAt(pos) == ']') {
            pos++;
            return out;
        }
        while (true) {
            skipSpace();
            out.add(value(depth + 1));
            skipSpace();
            if (pos < text.length() && text.charAt(pos) == ',') {
                pos++;
                continue;
            }
            if (pos < text.length() && text.charAt(pos) == ']') {
                pos++;
                return out;
            }
            throw error("expected ',' or ']'");
        }
    }

    private String string() {
        pos++;
        StringBuilder b = new StringBuilder();
        while (true) {
            if (pos >= text.length()) {
                throw error("unterminated string");
            }
            char c = text.charAt(pos++);
            if (c == '"') {
                return b.toString();
            }
            if (c < 0x20) {
                throw error("control character in string");
            }
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (pos >= text.length()) {
                throw error("unterminated string");
            }
            char e = text.charAt(pos++);
            switch (e) {
                case '"': b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/': b.append('/'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'u':
                    if (pos + 4 > text.length()) {
                        throw error("short \\u escape");
                    }
                    int code = 0;
                    for (int i = 0; i < 4; i++) {
                        int h = Character.digit(text.charAt(pos + i), 16);
                        if (h < 0 || text.charAt(pos + i) > 'f') {
                            throw error("invalid \\u escape");
                        }
                        code = code * 16 + h;
                    }
                    pos += 4;
                    b.append((char) code);
                    break;
                default:
                    throw error("invalid escape");
            }
        }
    }

    private Double number() {
        int start = pos;
        if (text.charAt(pos) == '-') {
            pos++;
        }
        if (pos < text.length() && text.charAt(pos) == '0') {
            pos++;
        } else if (digits() == 0) {
            throw error("invalid number");
        }
        if (pos < text.length() && text.charAt(pos) == '.') {
            pos++;
            if (digits() == 0) {
                throw error("invalid number");
            }
        }
        if (pos < text.length() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
            pos++;
            if (pos < text.length() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) {
                pos++;
            }
            if (digits() == 0) {
                throw error("invalid number");
            }
        }
        return Double.parseDouble(text.substring(start, pos));
    }

    private int digits() {
        int n = 0;
        while (pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') {
            pos++;
            n++;
        }
        return n;
    }

    // ------------------------------------------------------------ writing

    /**
     * Writes a value as {@code JSON.stringify(value)} would. Maps and lists
     * may hold any of the values {@link #parse(String)} gives, other
     * {@code Number}s, {@code java.util.Date} and {@code java.time.Instant}
     * (written as {@code Date.prototype.toJSON} writes a date) and
     * {@link JsonPatchOperation}s. Other objects are written as strings of
     * their {@code toString()}.
     *
     * @param value the value
     * @return the JSON text
     * @throws IllegalArgumentException when the value holds itself
     */
    public static String stringify(Object value) {
        return stringify(value, 0);
    }

    /**
     * Writes a value as {@code JSON.stringify(value, null, indent)} would.
     *
     * @param value the value
     * @param indent spaces per level (0 for one line, at most 10)
     * @return the JSON text
     */
    public static String stringify(Object value, int indent) {
        StringBuilder b = new StringBuilder();
        new Writer(b, " ".repeat(Math.max(0, Math.min(10, indent)))).write(value, "");
        return b.toString();
    }

    private static final class Writer {
        private final StringBuilder b;
        private final String gap;
        private final Map<Object, Boolean> stack = new IdentityHashMap<>();

        Writer(StringBuilder b, String gap) {
            this.b = b;
            this.gap = gap;
        }

        void write(Object v, String indent) {
            if (v instanceof JsonPatchOperation) {
                v = ((JsonPatchOperation) v).toMap();
            }
            if (v == null || v == Js.MISSING) {
                b.append("null");
            } else if (v instanceof Boolean) {
                b.append(v.toString());
            } else if (v instanceof Number) {
                double d = ((Number) v).doubleValue();
                b.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : Js.numberToString(d));
            } else if (v instanceof String) {
                quote(b, (String) v);
            } else if (v instanceof Date || v instanceof Instant) {
                Instant t = v instanceof Date ? ((Date) v).toInstant() : (Instant) v;
                int year = t.atZone(ZoneOffset.UTC).getYear();
                String rest = REST.format(t);
                if (year >= 0 && year <= 9999) {
                    quote(b, String.format(Locale.ROOT, "%04d", year) + rest);
                } else {
                    quote(b, (year < 0 ? "-" : "+") + String.format(Locale.ROOT, "%06d", Math.abs(year)) + rest);
                }
            } else if (v instanceof Map) {
                enter(v);
                Map<?, ?> map = (Map<?, ?>) v;
                String inner = indent + gap;
                b.append('{');
                boolean first = true;
                for (String k : Js.keys(map)) {
                    Object x = map.get(k);
                    if (x == Js.MISSING) {
                        continue;
                    }
                    if (!first) {
                        b.append(',');
                    }
                    first = false;
                    newline(inner);
                    quote(b, k);
                    b.append(gap.isEmpty() ? ":" : ": ");
                    write(x, inner);
                }
                if (!first) {
                    newline(indent);
                }
                b.append('}');
                stack.remove(v);
            } else if (v instanceof List) {
                enter(v);
                String inner = indent + gap;
                b.append('[');
                boolean first = true;
                for (Object x : (List<?>) v) {
                    if (!first) {
                        b.append(',');
                    }
                    first = false;
                    newline(inner);
                    write(x, inner);
                }
                if (!first) {
                    newline(indent);
                }
                b.append(']');
                stack.remove(v);
            } else {
                quote(b, v.toString());
            }
        }

        private void enter(Object v) {
            if (stack.put(v, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("jsondiffpatch: cannot write a value that holds itself as JSON");
            }
        }

        private void newline(String indent) {
            if (!gap.isEmpty()) {
                b.append('\n').append(indent);
            }
        }
    }

    static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20 || (Character.isSurrogate(c) && !pairedSurrogate(s, i))) {
                        b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
            }
        }
        b.append('"');
    }

    private static boolean pairedSurrogate(String s, int i) {
        char c = s.charAt(i);
        if (Character.isHighSurrogate(c)) {
            return i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1));
        }
        return i > 0 && Character.isHighSurrogate(s.charAt(i - 1));
    }
}

package io.github.abdulmoueed6alvi.jsondiffpatch;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;

/** JavaScript semantics that the port needs: typeof, ===, key order, number text. */
final class Js {
    private Js() {
    }

    /** JavaScript's undefined: a property that is not there. */
    static final Object MISSING = new Object() {
        @Override
        public String toString() {
            return "undefined";
        }
    };

    static final int NULL = 0;
    static final int BOOLEAN = 1;
    static final int NUMBER = 2;
    static final int STRING = 3;
    static final int ARRAY = 4;
    static final int OBJECT = 5;
    static final int DATE = 6;
    static final int OTHER = 7;

    static int kind(Object v) {
        if (v == null) {
            return NULL;
        }
        if (v instanceof Boolean) {
            return BOOLEAN;
        }
        if (v instanceof Number) {
            return NUMBER;
        }
        if (v instanceof String) {
            return STRING;
        }
        if (v instanceof List) {
            return ARRAY;
        }
        if (v instanceof Map) {
            return OBJECT;
        }
        if (v instanceof Date || v instanceof Instant) {
            return DATE;
        }
        return OTHER;
    }

    /** typeof for a kind (null is "null"; arrays, dates and objects are "object"). */
    static String typeOf(int kind) {
        switch (kind) {
            case NULL:
                return "null";
            case BOOLEAN:
                return "boolean";
            case NUMBER:
                return "number";
            case STRING:
                return "string";
            default:
                return "object";
        }
    }

    /** typeof with null as "object". */
    static String jsTypeOf(Object v) {
        int k = kind(v);
        return k == NULL ? "object" : typeOf(k);
    }

    /** JavaScript's ===: primitives by value, objects and arrays by identity. */
    static boolean strictEqual(Object a, Object b) {
        if (a == MISSING || b == MISSING) {
            return a == b;
        }
        int ka = kind(a);
        int kb = kind(b);
        if (ka != kb) {
            return false;
        }
        switch (ka) {
            case NULL:
                return true;
            case BOOLEAN:
            case STRING:
                return a.equals(b);
            case NUMBER:
                return ((Number) a).doubleValue() == ((Number) b).doubleValue();
            default:
                return a == b;
        }
    }

    static boolean isNumber(Object v, double n) {
        return v instanceof Number && ((Number) v).doubleValue() == n;
    }

    /** Boolean(v). */
    static boolean truthy(Object v) {
        if (v == null || v == MISSING) {
            return false;
        }
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof String) {
            return !((String) v).isEmpty();
        }
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            return d != 0 && !Double.isNaN(d);
        }
        return true;
    }

    static boolean dateEqual(Object a, Object b) {
        return epochMillis(a) == epochMillis(b) && Objects.equals(nanos(a), nanos(b));
    }

    private static long epochMillis(Object v) {
        return v instanceof Date ? ((Date) v).getTime() : ((Instant) v).toEpochMilli();
    }

    private static Integer nanos(Object v) {
        return v instanceof Date ? (int) Math.floorMod(((Date) v).getTime(), 1000L) * 1_000_000 : ((Instant) v).getNano();
    }

    // ------------------------------------------------------------ objects

    /**
     * The keys of a map in JavaScript's order: integer-like keys first,
     * ascending, then the others in the map's own order (sorted for maps
     * without an order of their own, such as HashMap).
     */
    static List<String> keys(Map<?, ?> map) {
        List<String> ks = new ArrayList<>(map.size());
        for (Object k : map.keySet()) {
            ks.add(String.valueOf(k));
        }
        if (!(map instanceof LinkedHashMap) && !(map instanceof SortedMap)) {
            ks.sort(null);
        }
        return jsKeyOrder(ks);
    }

    static boolean isArrayIndex(String key) {
        int n = key.length();
        if (n == 0 || n > 10 || (key.charAt(0) == '0' && n > 1)) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            char c = key.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return Long.parseLong(key) < 4294967295L;
    }

    static List<String> jsKeyOrder(Collection<String> keys) {
        List<String> numeric = new ArrayList<>();
        List<String> other = new ArrayList<>();
        for (String k : keys) {
            (isArrayIndex(k) ? numeric : other).add(k);
        }
        if (numeric.isEmpty()) {
            return other;
        }
        numeric.sort((a, b) -> Long.compare(Long.parseLong(a), Long.parseLong(b)));
        numeric.addAll(other);
        return numeric;
    }

    /** A copy of a map with its keys in JavaScript's order. */
    static Map<String, Object> ordered(Map<String, Object> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : jsKeyOrder(map.keySet())) {
            out.put(k, map.get(k));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object v) {
        return (Map<String, Object>) v;
    }

    @SuppressWarnings("unchecked")
    static List<Object> asList(Object v) {
        return (List<Object>) v;
    }

    static Object get(Map<String, Object> map, String key) {
        return map.containsKey(key) ? map.get(key) : MISSING;
    }

    // ------------------------------------------------------------ copies

    static Object deepClone(Object v) {
        if (v instanceof Map) {
            Map<?, ?> src = (Map<?, ?>) v;
            Map<String, Object> out = new LinkedHashMap<>();
            for (String k : keysInOwnOrder(src)) {
                out.put(k, deepClone(src.get(k)));
            }
            return out;
        }
        if (v instanceof List) {
            List<?> src = (List<?>) v;
            List<Object> out = new ArrayList<>(src.size());
            for (Object item : src) {
                out.add(deepClone(item));
            }
            return out;
        }
        if (v instanceof Date) {
            return new Date(((Date) v).getTime());
        }
        return v;
    }

    private static List<String> keysInOwnOrder(Map<?, ?> map) {
        List<String> ks = new ArrayList<>(map.size());
        for (Object k : map.keySet()) {
            ks.add(String.valueOf(k));
        }
        if (!(map instanceof LinkedHashMap) && !(map instanceof SortedMap)) {
            ks.sort(null);
        }
        return ks;
    }

    // ------------------------------------------------------------ numbers

    /** Number.prototype.toString() for a finite double. */
    static String numberToString(double f) {
        if (f == 0) {
            return "0";
        }
        Object[] sd = shortestDigits(Math.abs(f));
        String digits = (String) sd[0];
        int point = (Integer) sd[1];
        int k = digits.length();
        String body;
        if (k <= point && point <= 21) {
            body = digits + "0".repeat(point - k);
        } else if (0 < point && point <= 21) {
            body = digits.substring(0, point) + "." + digits.substring(point);
        } else if (-6 < point && point <= 0) {
            body = "0." + "0".repeat(-point) + digits;
        } else {
            int e = point - 1;
            String mantissa = k > 1 ? digits.charAt(0) + "." + digits.substring(1) : digits;
            body = mantissa + "e" + (e < 0 ? "-" : "+") + Math.abs(e);
        }
        return f < 0 ? "-" + body : body;
    }

    /** The shortest round-trip digits of a positive finite double and the point position. */
    private static Object[] shortestDigits(double d) {
        BigDecimal exact = new BigDecimal(d);
        for (int p = 1; p <= 17; p++) {
            BigDecimal r = exact.round(new MathContext(p, RoundingMode.HALF_EVEN));
            if (r.doubleValue() == d) {
                BigInteger unscaled = r.unscaledValue();
                String digits = unscaled.toString();
                int point = digits.length() - r.scale();
                String trimmed = digits.replaceAll("0+$", "");
                if (trimmed.isEmpty()) {
                    return new Object[] {"0", 1};
                }
                return new Object[] {trimmed, point};
            }
        }
        throw new IllegalStateException("no digits for " + d);
    }
}

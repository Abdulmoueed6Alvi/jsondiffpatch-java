package io.github.abdulmoueed6alvi.jsondiffpatch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Diffs and patches JSON values with the deltas of the JavaScript library
 * jsondiffpatch (0.7.7): a delta made here can be applied, reversed or shown
 * by jsondiffpatch in a browser or Node, and a delta made there can be
 * applied here.
 *
 * <p>Values are what a JSON library gives: {@code null}, {@code Boolean},
 * any {@code Number}, {@code String}, {@code List} and {@code Map} with
 * string keys. {@code java.util.Date} and {@code java.time.Instant} are
 * compared as dates. {@link Json#parse(String)} reads JSON into such values
 * with the key order kept, and {@link Json#stringify(Object)} writes deltas
 * byte for byte as jsondiffpatch does.
 *
 * <p>A delta is {@code null} when nothing changed, a {@code List} for a change
 * to one value ({@code [new]}, {@code [old, new]}, {@code [old, 0, 0]} for a
 * removal, {@code [textDiff, 0, 2]}, {@code ["", index, 3]} for an array move)
 * or a {@code Map} for changes inside an object or array (array deltas have
 * {@code "_t": "a"}).
 *
 * <pre>{@code
 * JsonDiffPatch dp = new JsonDiffPatch();
 * Object left = Json.parse("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"]}");
 * Object right = Json.parse("{\"name\":\"Ada Lovelace\",\"langs\":[\"en\",\"fr\",\"it\"]}");
 * Object delta = dp.diff(left, right);
 * Json.stringify(delta); // {"name":["Ada","Ada Lovelace"],"langs":{"2":["it"],"_t":"a"}}
 * }</pre>
 *
 * <p>An instance holds no state between calls and can be shared between threads.
 */
public final class JsonDiffPatch {
    private static final int TEXT_DIFF = 2;
    private static final int ARRAY_MOVE = 3;
    private static final int DEFAULT_MIN_LENGTH = 60;

    private final ObjectHash objectHash;
    private final Boolean matchByPosition;
    private final boolean detectMove;
    private final boolean includeValueOnMove;
    private final boolean textDiff;
    private final int textDiffMinLength;
    private final PropertyFilter propertyFilter;
    private final boolean cloneDiffValues;
    private final UnaryOperator<Object> cloneFunction;
    private final boolean omitRemovedValues;

    /** A patcher with jsondiffpatch's default options: no object hash, move detection on, no text diffs. */
    public JsonDiffPatch() {
        this(new Builder());
    }

    private JsonDiffPatch(Builder b) {
        objectHash = b.objectHash;
        matchByPosition = b.matchByPosition;
        detectMove = b.detectMove;
        includeValueOnMove = b.includeValueOnMove;
        textDiff = b.textDiff;
        textDiffMinLength = b.textDiffMinLength > 0 ? b.textDiffMinLength : DEFAULT_MIN_LENGTH;
        propertyFilter = b.propertyFilter;
        cloneDiffValues = b.cloneDiffValues;
        cloneFunction = b.cloneFunction != null ? b.cloneFunction : JsonDiffPatch::deepClone;
        omitRemovedValues = b.omitRemovedValues;
    }

    /** @return a builder for a patcher with other options */
    public static Builder builder() {
        return new Builder();
    }

    /** The options of a {@link JsonDiffPatch}, with jsondiffpatch's defaults. */
    public static final class Builder {
        private ObjectHash objectHash;
        private Boolean matchByPosition;
        private boolean detectMove = true;
        private boolean includeValueOnMove;
        private boolean textDiff;
        private int textDiffMinLength;
        private PropertyFilter propertyFilter;
        private boolean cloneDiffValues;
        private UnaryOperator<Object> cloneFunction;
        private boolean omitRemovedValues;

        private Builder() {
        }

        /**
         * Matches objects inside arrays by a key, such as their id, so that
         * moved or edited items show up as moves and edits.
         *
         * @param objectHash gives an item's key, or null when it has none
         * @return this builder
         */
        public Builder objectHash(ObjectHash objectHash) {
            this.objectHash = objectHash;
            return this;
        }

        /**
         * Without an object hash, matches objects in arrays by their position
         * (true) or never (false). Unset, it is decided for each array, as
         * jsondiffpatch does: by position unless the arrays share an object.
         *
         * @param matchByPosition true, false, or null for the default
         * @return this builder
         */
        public Builder matchByPosition(Boolean matchByPosition) {
            this.matchByPosition = matchByPosition;
            return this;
        }

        /**
         * @param detectMove false to turn off the detection of items that moved inside arrays (default true)
         * @return this builder
         */
        public Builder detectMove(boolean detectMove) {
            this.detectMove = detectMove;
            return this;
        }

        /**
         * @param includeValueOnMove true to keep the moved item's value in move deltas
         * @return this builder
         */
        public Builder includeValueOnMove(boolean includeValueOnMove) {
            this.includeValueOnMove = includeValueOnMove;
            return this;
        }

        /**
         * Stores changes to long strings as diff-match-patch text diffs, like
         * {@code jsondiffpatch/with-text-diffs}. The patch text is the same as
         * JavaScript's, so it can be applied on either side.
         *
         * @param textDiff true for text diffs
         * @return this builder
         */
        public Builder textDiff(boolean textDiff) {
            this.textDiff = textDiff;
            return this;
        }

        /**
         * @param minLength strings shorter than this (in UTF-16 units) are replaced whole; 0 means 60
         * @return this builder
         */
        public Builder textDiffMinLength(int minLength) {
            this.textDiffMinLength = minLength;
            return this;
        }

        /**
         * @param propertyFilter returns false for object properties to leave out of the diff
         * @return this builder
         */
        public Builder propertyFilter(PropertyFilter propertyFilter) {
            this.propertyFilter = propertyFilter;
            return this;
        }

        /**
         * Copies the values put in a delta, so later changes to the inputs
         * don't change it.
         *
         * @param cloneDiffValues true to copy
         * @return this builder
         */
        public Builder cloneDiffValues(boolean cloneDiffValues) {
            this.cloneDiffValues = cloneDiffValues;
            return this;
        }

        /**
         * @param cloneFunction the copy function for {@link #cloneDiffValues(boolean)} (default {@link JsonDiffPatch#deepClone(Object)})
         * @return this builder
         */
        public Builder cloneFunction(UnaryOperator<Object> cloneFunction) {
            this.cloneFunction = cloneFunction;
            return this;
        }

        /**
         * Leaves old values out of the delta (0 in their place). Deltas get
         * smaller, but can't be reversed or unpatched.
         *
         * @param omitRemovedValues true to leave them out
         * @return this builder
         */
        public Builder omitRemovedValues(boolean omitRemovedValues) {
            this.omitRemovedValues = omitRemovedValues;
            return this;
        }

        /** @return the patcher */
        public JsonDiffPatch build() {
            return new JsonDiffPatch(this);
        }
    }

    // ------------------------------------------------------------ copies

    /**
     * A deep copy of a JSON value: maps become {@code LinkedHashMap}s, lists
     * {@code ArrayList}s and dates new dates; other values are kept.
     *
     * @param value the value
     * @return the copy
     */
    public static Object deepClone(Object value) {
        return Js.deepClone(value);
    }

    // ------------------------------------------------------------ diff

    /**
     * Returns the delta that turns left into right.
     *
     * @param left the old value
     * @param right the new value
     * @return the delta, or null when they are equal
     */
    public Object diff(Object left, Object right) {
        Object d = diff(left, right, null, null);
        return d == Js.MISSING ? null : d;
    }

    private List<Object> prepare(List<Object> result) {
        if (omitRemovedValues && result.size() > 1
            && (result.size() == 2 || Js.isNumber(result.get(2), 0) || Js.isNumber(result.get(2), ARRAY_MOVE))) {
            result.set(0, 0);
        }
        if (cloneDiffValues) {
            for (int i = 0; i < 2 && i < result.size(); i++) {
                if (Js.kind(result.get(i)) >= Js.ARRAY) {
                    result.set(i, cloneFunction.apply(result.get(i)));
                }
            }
        }
        return result;
    }

    private static List<Object> list(Object... items) {
        List<Object> out = new ArrayList<>(items.length);
        Collections.addAll(out, items);
        return out;
    }

    private Object diff(Object left, Object right, Context parent, Object name) {
        if (left != Js.MISSING && right != Js.MISSING && Js.strictEqual(left, right)) {
            return Js.MISSING;
        }
        if (left == Js.MISSING) {
            return right == Js.MISSING ? Js.MISSING : prepare(list(right));
        }
        if (right == Js.MISSING) {
            return prepare(list(left, 0, 0));
        }
        int lk = Js.kind(left);
        int rk = Js.kind(right);
        String lt = Js.typeOf(lk);
        String rt = Js.typeOf(rk);
        if (!lt.equals(rt) || lt.equals("boolean") || lt.equals("number")) {
            return prepare(list(left, right));
        }
        if (lt.equals("null")) {
            return Js.MISSING;
        }
        if ((lk == Js.ARRAY) != (rk == Js.ARRAY)) {
            return prepare(list(left, right));
        }
        if (lk == Js.DATE || rk == Js.DATE) {
            if (lk == Js.DATE && rk == Js.DATE && Js.dateEqual(left, right)) {
                return Js.MISSING;
            }
            return prepare(list(left, right));
        }
        if (lt.equals("string")) {
            String l = (String) left;
            String r = (String) right;
            if (!textDiff || l.length() < textDiffMinLength || r.length() < textDiffMinLength) {
                return prepare(list(left, right));
            }
            String text = makeTextDiff(l, r);
            if (text != null) {
                return prepare(list(text, 0, TEXT_DIFF));
            }
            return prepare(list(left, right));
        }
        if (lk == Js.OTHER || rk == Js.OTHER) {
            if (left.equals(right)) {
                return Js.MISSING;
            }
            return prepare(list(left, right));
        }
        Context ctx = new Context(left, right, parent, name);
        if (lk == Js.OBJECT) {
            return diffObjects(Js.asMap(left), Js.asMap(right), ctx);
        }
        return diffArrays(Js.asList(left), Js.asList(right), ctx);
    }

    private static final class Child {
        final Object name;
        final Object left;
        final Object right;

        Child(Object name, Object left, Object right) {
            this.name = name;
            this.left = left;
            this.right = right;
        }
    }

    private Object diffObjects(Map<String, Object> left, Map<String, Object> right, Context ctx) {
        List<Child> children = new ArrayList<>();
        for (String name : Js.keys(left)) {
            if (propertyFilter != null && !propertyFilter.include(name, ctx)) {
                continue;
            }
            children.add(new Child(name, left.get(name), Js.get(right, name)));
        }
        for (String name : Js.keys(right)) {
            if (propertyFilter != null && !propertyFilter.include(name, ctx)) {
                continue;
            }
            if (!left.containsKey(name)) {
                children.add(new Child(name, Js.MISSING, right.get(name)));
            }
        }
        Map<String, Object> result = null;
        for (Child c : children) {
            Object d = diff(c.left, c.right, ctx, c.name);
            if (d == Js.MISSING) {
                continue;
            }
            if (result == null) {
                result = new LinkedHashMap<>();
            }
            result.put((String) c.name, d);
        }
        return result == null ? Js.MISSING : Js.ordered(result);
    }

    private static final class MatchContext {
        final ObjectHash objectHash;
        Boolean matchByPosition;
        Map<Integer, Object> hash1 = new HashMap<>();
        Map<Integer, Object> hash2 = new HashMap<>();

        MatchContext(ObjectHash objectHash, Boolean matchByPosition) {
            this.objectHash = objectHash;
            this.matchByPosition = matchByPosition;
        }
    }

    private static boolean arraysHaveMatchByRef(List<Object> a1, List<Object> a2) {
        for (int i1 = 0; i1 < a1.size(); i1++) {
            Object v1 = a1.get(i1);
            for (int i2 = 0; i2 < a2.size(); i2++) {
                if (i1 != i2 && Js.strictEqual(v1, a2.get(i2))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Object cachedHash(Map<Integer, Object> cache, ObjectHash hash, Object item, int index) {
        if (cache.containsKey(index)) {
            return cache.get(index);
        }
        Object h = hash.hash(item, index);
        cache.put(index, h);
        return h;
    }

    private static boolean matchItems(List<Object> a1, List<Object> a2, int i1, int i2, MatchContext mc) {
        Object v1 = a1.get(i1);
        Object v2 = a2.get(i2);
        if (Js.strictEqual(v1, v2)) {
            return true;
        }
        if (!Js.jsTypeOf(v1).equals("object") || !Js.jsTypeOf(v2).equals("object")) {
            return false;
        }
        if (mc.objectHash == null) {
            return Boolean.TRUE.equals(mc.matchByPosition) && i1 == i2;
        }
        Object h1 = cachedHash(mc.hash1, mc.objectHash, v1, i1);
        if (h1 == null) {
            return false;
        }
        Object h2 = cachedHash(mc.hash2, mc.objectHash, v2, i2);
        if (h2 == null) {
            return false;
        }
        return Js.strictEqual(h1, h2);
    }

    private Object diffArrays(List<Object> a1, List<Object> a2, Context ctx) {
        MatchContext mc = new MatchContext(objectHash, matchByPosition);
        int len1 = a1.size();
        int len2 = a2.size();
        List<Child> children = new ArrayList<>();
        if (len1 > 0 && len2 > 0 && mc.objectHash == null && mc.matchByPosition == null) {
            mc.matchByPosition = !arraysHaveMatchByRef(a1, a2);
        }
        int head = 0;
        while (head < len1 && head < len2 && matchItems(a1, a2, head, head, mc)) {
            children.add(new Child(head, a1.get(head), a2.get(head)));
            head++;
        }
        int tail = 0;
        while (tail + head < len1 && tail + head < len2 && matchItems(a1, a2, len1 - 1 - tail, len2 - 1 - tail, mc)) {
            int i1 = len1 - 1 - tail;
            int i2 = len2 - 1 - tail;
            children.add(new Child(i2, a1.get(i1), a2.get(i2)));
            tail++;
        }
        Map<String, Object> result;
        if (head + tail == len1) {
            result = null;
            if (len1 != len2) {
                result = arrayDelta();
                for (int i = head; i < len2 - tail; i++) {
                    result.put(Integer.toString(i), prepare(list(a2.get(i))));
                }
            }
            return collectArray(result, children, ctx);
        }
        if (head + tail == len2) {
            result = arrayDelta();
            for (int i = head; i < len1 - tail; i++) {
                result.put("_" + i, prepare(list(a1.get(i), 0, 0)));
            }
            return collectArray(result, children, ctx);
        }
        mc.hash1 = new HashMap<>();
        mc.hash2 = new HashMap<>();
        List<Object> trimmed1 = a1.subList(head, len1 - tail);
        List<Object> trimmed2 = a2.subList(head, len2 - tail);
        int[][] seq = lcs(trimmed1, trimmed2, mc);
        int[] idx1 = seq[0];
        int[] idx2 = seq[1];
        Set<Integer> inSeq1 = new HashSet<>();
        for (int v : idx1) {
            inSeq1.add(v);
        }
        Map<Integer, Integer> posInSeq2 = new HashMap<>();
        for (int i = 0; i < idx2.length; i++) {
            posInSeq2.put(idx2[i], i);
        }
        List<Integer> removed = new ArrayList<>();
        result = arrayDelta();
        for (int i = head; i < len1 - tail; i++) {
            if (!inSeq1.contains(i - head)) {
                result.put("_" + i, prepare(list(a1.get(i), 0, 0)));
                removed.add(i);
            }
        }
        for (int i = head; i < len2 - tail; i++) {
            Integer seqPos = posInSeq2.get(i - head);
            if (seqPos == null) {
                boolean isMove = false;
                if (detectMove && !removed.isEmpty()) {
                    for (int k = 0; k < removed.size(); k++) {
                        int index1 = removed.get(k);
                        Object itemValue = result.get("_" + index1);
                        if (itemValue instanceof List && ((List<?>) itemValue).size() == 3
                            && matchItems(trimmed1, trimmed2, index1 - head, i - head, mc)) {
                            List<Object> item = Js.asList(itemValue);
                            item.set(1, i);
                            item.set(2, ARRAY_MOVE);
                            if (!includeValueOnMove) {
                                item.set(0, "");
                            }
                            children.add(new Child(i, a1.get(index1), a2.get(i)));
                            removed.remove(k);
                            isMove = true;
                            break;
                        }
                    }
                }
                if (!isMove) {
                    result.put(Integer.toString(i), prepare(list(a2.get(i))));
                }
            } else {
                int i1 = idx1[seqPos] + head;
                int i2 = idx2[seqPos] + head;
                children.add(new Child(i2, a1.get(i1), a2.get(i2)));
            }
        }
        return collectArray(result, children, ctx);
    }

    private static Map<String, Object> arrayDelta() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("_t", "a");
        return m;
    }

    private Object collectArray(Map<String, Object> result, List<Child> children, Context ctx) {
        for (Child c : children) {
            Object d = diff(c.left, c.right, ctx, c.name);
            if (d == Js.MISSING) {
                continue;
            }
            if (result == null) {
                result = new LinkedHashMap<>();
            }
            result.put(Integer.toString((Integer) c.name), d);
        }
        if (result == null) {
            return Js.MISSING;
        }
        result.put("_t", "a");
        return Js.ordered(result);
    }

    /** jsondiffpatch's longest common subsequence (same tie breaking): the matched indices in a1 and a2. */
    private static int[][] lcs(List<Object> a1, List<Object> a2, MatchContext mc) {
        int len1 = a1.size();
        int len2 = a2.size();
        int[][] matrix = new int[len1 + 1][len2 + 1];
        for (int x = 1; x <= len1; x++) {
            int[] row = matrix[x];
            int[] before = matrix[x - 1];
            for (int y = 1; y <= len2; y++) {
                if (matchItems(a1, a2, x - 1, y - 1, mc)) {
                    row[y] = before[y - 1] + 1;
                } else if (before[y] > row[y - 1]) {
                    row[y] = before[y];
                } else {
                    row[y] = row[y - 1];
                }
            }
        }
        List<Integer> idx1 = new ArrayList<>();
        List<Integer> idx2 = new ArrayList<>();
        int i1 = len1;
        int i2 = len2;
        while (i1 != 0 && i2 != 0) {
            if (matchItems(a1, a2, i1 - 1, i2 - 1, mc)) {
                idx1.add(i1 - 1);
                idx2.add(i2 - 1);
                i1--;
                i2--;
            } else if (matrix[i1][i2 - 1] > matrix[i1 - 1][i2]) {
                i2--;
            } else {
                i1--;
            }
        }
        int n = idx1.size();
        int[] out1 = new int[n];
        int[] out2 = new int[n];
        for (int i = 0; i < n; i++) {
            out1[i] = idx1.get(n - 1 - i);
            out2[i] = idx2.get(n - 1 - i);
        }
        return new int[][] {out1, out2};
    }

    // ------------------------------------------------------------ patch

    /**
     * Applies a delta to left and returns the result. Maps and lists inside
     * left are changed in place where they can be, as jsondiffpatch does
     * (immutable ones are copied), so use the returned value, and pass
     * {@link #deepClone(Object)} of left to keep the original.
     *
     * @param left the old value
     * @param delta the delta, null for no change
     * @return the new value
     * @throws PatchException when the delta doesn't fit the value
     */
    public Object patch(Object left, Object delta) {
        if (delta == null) {
            return left;
        }
        Object r = patchValue(left, delta);
        return r == Js.MISSING ? null : r;
    }

    /**
     * Undoes a delta on right (changing it as {@link #patch(Object, Object)} does).
     *
     * @param right the new value
     * @param delta the delta that made it
     * @return the old value
     * @throws PatchException when the delta doesn't fit the value
     */
    public Object unpatch(Object right, Object delta) {
        return patch(right, reverse(delta));
    }

    private Object patchValue(Object left, Object delta) {
        if (delta == null || delta == Js.MISSING) {
            return left;
        }
        if (delta instanceof List) {
            List<?> d = (List<?>) delta;
            if (d.size() == 1) {
                return d.get(0);
            }
            if (d.size() == 2) {
                return d.get(1);
            }
            if (d.size() == 3 && Js.isNumber(d.get(2), 0)) {
                return Js.MISSING;
            }
            if (d.size() == 3 && Js.isNumber(d.get(2), TEXT_DIFF)) {
                if (!(left instanceof String)) {
                    throw new PatchException("a text diff can only be applied to a string");
                }
                if (!(d.get(0) instanceof String)) {
                    throw new PatchException("invalid text diff");
                }
                return applyTextDiff((String) left, (String) d.get(0));
            }
            throw new PatchException("cannot apply delta " + Json.stringify(d));
        }
        if (!(delta instanceof Map)) {
            throw new PatchException("invalid delta of type " + delta.getClass().getName());
        }
        Map<String, Object> obj = Js.asMap(delta);
        if (obj.containsKey("_t")) {
            Object t = obj.get("_t");
            if ("a".equals(t)) {
                return patchArray(left, obj);
            }
            if (Js.truthy(t)) {
                throw new PatchException("unknown delta type " + Json.stringify(t));
            }
        }
        return patchObject(left, obj);
    }

    private static Map<String, Object> mutableMap(Map<String, Object> m) {
        if (m instanceof HashMap || m instanceof TreeMap) {
            return m;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (String k : Js.keys(m)) {
            copy.put(k, m.get(k));
        }
        return copy;
    }

    private static List<Object> mutableList(List<Object> l) {
        if (l instanceof ArrayList || l instanceof LinkedList) {
            return l;
        }
        return new ArrayList<>(l);
    }

    private Object patchObject(Object left, Map<String, Object> delta) {
        boolean isObj = left instanceof Map;
        Map<String, Object> target = isObj ? Js.asMap(left) : null;
        List<String> names = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        for (String name : Js.keys(delta)) {
            if (name.equals("__proto__")) {
                continue;
            }
            Object lv = isObj ? Js.get(target, name) : Js.MISSING;
            names.add(name);
            values.add(patchValue(lv, delta.get(name)));
        }
        if (names.isEmpty() || !isObj) {
            return left;
        }
        target = mutableMap(target);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            Object v = values.get(i);
            if (v == Js.MISSING) {
                target.remove(name);
                continue;
            }
            if (!target.containsKey(name) || !Js.strictEqual(target.get(name), v)) {
                target.put(name, v);
            }
        }
        return target;
    }

    private static int arrayIndex(String key) {
        try {
            int n = Integer.parseInt(key);
            if (n >= 0) {
                return n;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        throw new PatchException("invalid array index \"" + key + "\"");
    }

    private static int moveTarget(Object v) {
        if (!(v instanceof Number)) {
            throw new PatchException("invalid move target " + Json.stringify(v));
        }
        return ((Number) v).intValue();
    }

    private Object patchArray(Object left, Map<String, Object> delta) {
        if (!(left instanceof List)) {
            throw new PatchException("an array delta can only be applied to an array");
        }
        List<Object> array = mutableList(Js.asList(left));
        List<Integer> toRemove = new ArrayList<>();
        List<Object[]> toInsert = new ArrayList<>();
        List<Object[]> toModify = new ArrayList<>();
        for (String key : Js.keys(delta)) {
            if (key.equals("_t")) {
                continue;
            }
            Object item = delta.get(key);
            List<?> leaf = item instanceof List ? (List<?>) item : null;
            if (key.charAt(0) == '_') {
                if (leaf != null && leaf.size() == 3 && (Js.isNumber(leaf.get(2), 0) || Js.isNumber(leaf.get(2), ARRAY_MOVE))) {
                    toRemove.add(arrayIndex(key.substring(1)));
                    continue;
                }
                Object kind = leaf != null && leaf.size() > 2 ? leaf.get(2) : null;
                throw new PatchException("only removal or move can be applied at original array indices, invalid diff type: "
                    + Json.stringify(kind));
            }
            int i = arrayIndex(key);
            if (leaf != null && leaf.size() == 1) {
                toInsert.add(new Object[] {i, leaf.get(0)});
            } else {
                toModify.add(new Object[] {i, item});
            }
        }
        Collections.sort(toRemove);
        for (int k = toRemove.size() - 1; k >= 0; k--) {
            int i = toRemove.get(k);
            List<?> item = (List<?>) delta.get("_" + i);
            Object removedValue = Js.MISSING;
            if (i < array.size()) {
                removedValue = array.remove(i);
            }
            if (item.size() == 3 && Js.isNumber(item.get(2), ARRAY_MOVE)) {
                toInsert.add(new Object[] {moveTarget(item.get(1)), removedValue});
            }
        }
        toInsert.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        for (Object[] ins : toInsert) {
            Object v = ins[1] == Js.MISSING ? null : ins[1];
            int i = Math.max(0, Math.min((Integer) ins[0], array.size()));
            array.add(i, v);
        }
        for (Object[] mod : toModify) {
            int index = (Integer) mod[0];
            Object cur = index < array.size() ? array.get(index) : Js.MISSING;
            Object v = patchValue(cur, mod[1]);
            while (array.size() <= index) {
                array.add(null);
            }
            array.set(index, v == Js.MISSING ? null : v);
        }
        return array;
    }

    // ------------------------------------------------------------ reverse

    /**
     * Returns the delta that undoes a delta.
     *
     * @param delta the delta
     * @return the reversed delta, null for null
     * @throws PatchException when the delta is not valid
     */
    public Object reverse(Object delta) {
        if (delta == null) {
            return null;
        }
        Object r = reverseValue(delta, "");
        return r == Js.MISSING ? null : r;
    }

    private Object reverseValue(Object delta, String childName) {
        if (delta == null || delta == Js.MISSING) {
            return Js.MISSING;
        }
        if (delta instanceof List) {
            List<?> d = (List<?>) delta;
            if (d.size() == 1) {
                return list(d.get(0), 0, 0);
            }
            if (d.size() == 2) {
                return list(d.get(1), d.get(0));
            }
            if (d.size() == 3 && Js.isNumber(d.get(2), 0)) {
                return list(d.get(0));
            }
            if (d.size() == 3 && Js.isNumber(d.get(2), TEXT_DIFF)) {
                if (!(d.get(0) instanceof String)) {
                    throw new PatchException("invalid text diff");
                }
                return list(reverseTextDelta((String) d.get(0)), 0, TEXT_DIFF);
            }
            if (d.size() == 3 && Js.isNumber(d.get(2), ARRAY_MOVE) && childName.length() > 1) {
                return list(d.get(0), arrayIndex(childName.substring(1)), ARRAY_MOVE);
            }
            throw new PatchException("cannot reverse delta " + Json.stringify(d));
        }
        if (!(delta instanceof Map)) {
            throw new PatchException("invalid delta of type " + delta.getClass().getName());
        }
        Map<String, Object> obj = Js.asMap(delta);
        if ("a".equals(obj.get("_t"))) {
            return reverseArray(obj);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : Js.keys(obj)) {
            if (name.equals("__proto__")) {
                continue;
            }
            Object r = reverseValue(obj.get(name), "");
            if (r != Js.MISSING) {
                result.put(name, r);
            }
        }
        return Js.ordered(result);
    }

    private Object reverseArray(Map<String, Object> delta) {
        Map<String, Object> result = arrayDelta();
        for (String name : Js.keys(delta)) {
            if (name.equals("_t")) {
                continue;
            }
            Object item = delta.get(name);
            List<?> leaf = item instanceof List ? (List<?>) item : null;
            String newName;
            Object c;
            if (leaf != null && leaf.size() == 3 && Js.isNumber(leaf.get(2), ARRAY_MOVE)) {
                if (name.charAt(0) != '_') {
                    throw new PatchException("a move must be at an original index, not \"" + name + "\"");
                }
                int to = moveTarget(leaf.get(1));
                int from = arrayIndex(name.substring(1));
                newName = "_" + to;
                c = list(leaf.get(0), from, ARRAY_MOVE);
            } else {
                c = reverseValue(item, name);
                newName = reverseArrayDeltaIndex(delta, name, c);
            }
            result.put(newName, c);
        }
        return Js.ordered(result);
    }

    /**
     * Where an item of the new array was in the old one. jsondiffpatch adjusts
     * the index while walking the delta and can get it wrong when several items
     * were inserted before it (its unpatch then fails); this computes it
     * directly: items that were not inserted or moved keep their order, so the
     * k-th of them in the new array is the k-th old item that was not removed
     * or moved away.
     */
    private static String reverseArrayDeltaIndex(Map<String, Object> delta, String index, Object itemDelta) {
        if (index.charAt(0) == '_') {
            return Integer.toString(arrayIndex(index.substring(1)));
        }
        if (itemDelta instanceof List && ((List<?>) itemDelta).size() > 2 && Js.isNumber(((List<?>) itemDelta).get(2), 0)) {
            return "_" + index;
        }
        int newIndex = arrayIndex(index);
        Set<Integer> removed = new HashSet<>();
        Set<Integer> targets = new HashSet<>();
        for (String key : Js.keys(delta)) {
            if (key.equals("_t")) {
                continue;
            }
            Object v = delta.get(key);
            if (!(v instanceof List)) {
                continue;
            }
            List<?> item = (List<?>) v;
            if (key.charAt(0) == '_') {
                int k = arrayIndex(key.substring(1));
                if (item.size() > 2 && (Js.isNumber(item.get(2), 0) || Js.isNumber(item.get(2), ARRAY_MOVE))) {
                    removed.add(k);
                }
                if (item.size() > 2 && Js.isNumber(item.get(2), ARRAY_MOVE)) {
                    int to = moveTarget(item.get(1));
                    if (to == newIndex) {
                        return Integer.toString(k);
                    }
                    targets.add(to);
                }
            } else if (item.size() == 1) {
                targets.add(arrayIndex(key));
            }
        }
        int remaining = newIndex;
        for (int t : targets) {
            if (t < newIndex) {
                remaining--;
            }
        }
        for (int old = 0; ; old++) {
            if (!removed.contains(old)) {
                if (remaining == 0) {
                    return Integer.toString(old);
                }
                remaining--;
            }
            if (old > newIndex + removed.size() + 1) {
                throw new PatchException("cannot reverse array delta");
            }
        }
    }

    // ------------------------------------------------------------ text

    /** patch_toText(patch_make(a, b)), or null when the text can't be written as a text diff (a lone surrogate). */
    private static String makeTextDiff(String a, String b) {
        DiffMatchPatch dmp = new DiffMatchPatch();
        try {
            return DiffMatchPatch.patchToText(dmp.patchMake(a, b));
        } catch (DiffMatchPatch.UriException e) {
            return null;
        }
    }

    private static String applyTextDiff(String text, String patch) {
        DiffMatchPatch dmp = new DiffMatchPatch();
        List<DiffMatchPatch.Patch> patches;
        try {
            patches = DiffMatchPatch.patchFromText(patch);
        } catch (IllegalArgumentException e) {
            throw new PatchException("invalid text diff: " + e.getMessage());
        }
        Object[] out = dmp.patchApply(patches, text);
        for (boolean ok : (boolean[]) out[1]) {
            if (!ok) {
                throw new PatchException("text patch failed");
            }
        }
        return (String) out[0];
    }

    private static final Pattern TEXT_HEADER = Pattern.compile("@@ +-(\\d+),(\\d+) +\\+(\\d+),(\\d+) +@@");

    private static String reverseTextDelta(String delta) {
        String[] lines = delta.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) {
                continue;
            }
            char start = line.charAt(0);
            if (start == '@') {
                Matcher m = TEXT_HEADER.matcher(line);
                if (m.matches()) {
                    lines[i] = "@@ -" + m.group(3) + "," + m.group(4) + " +" + m.group(1) + "," + m.group(2) + " @@";
                }
            } else if (start == '+') {
                lines[i] = "-" + line.substring(1);
                if (i > 0 && lines[i - 1].startsWith("+")) {
                    String tmp = lines[i];
                    lines[i] = lines[i - 1];
                    lines[i - 1] = tmp;
                }
            } else if (start == '-') {
                lines[i] = "+" + line.substring(1);
            }
        }
        return String.join("\n", lines);
    }

    // ------------------------------------------------------------ JSON Patch

    private static final String TEXT_DIFF_IN_JSON_PATCH =
        "JSONPatch (RFC 6902) doesn't support text diffs, disable textDiff option";

    private static String escapePointer(String name) {
        if (name.indexOf('/') < 0 && name.indexOf('~') < 0) {
            return name;
        }
        return name.replace("~", "~0").replace("/", "~1");
    }

    /**
     * Turns a delta into JSON Patch (RFC 6902) operations, the same ones and in
     * the same order as jsondiffpatch's {@code jsonpatch} formatter gives.
     * {@link Json#stringify(Object)} writes the list as JavaScript would.
     *
     * @param delta the delta
     * @return the operations (empty for null)
     * @throws PatchException for deltas with text diffs, which JSON Patch can't express
     */
    public static List<JsonPatchOperation> toJsonPatch(Object delta) {
        List<JsonPatchOperation> ops = new ArrayList<>();
        List<Object[]> stack = new ArrayList<>();
        stack.add(new Object[] {"", delta});
        while (!stack.isEmpty()) {
            Object[] cur = stack.remove(stack.size() - 1);
            if (!Js.truthy(cur[1])) {
                break;
            }
            String path = (String) cur[0];
            if (cur[1] instanceof List) {
                List<?> d = (List<?>) cur[1];
                if (d.size() == 1) {
                    ops.add(new JsonPatchOperation("add", null, path, d.get(0)));
                }
                if (d.size() == 2) {
                    ops.add(new JsonPatchOperation("replace", null, path, d.get(1)));
                }
                if (d.size() > 2 && Js.isNumber(d.get(2), 0)) {
                    ops.add(new JsonPatchOperation("remove", null, path, null));
                }
                if (d.size() > 2 && Js.isNumber(d.get(2), TEXT_DIFF)) {
                    throw new PatchException(TEXT_DIFF_IN_JSON_PATCH);
                }
                continue;
            }
            if (!(cur[1] instanceof Map)) {
                continue;
            }
            Map<String, Object> obj = Js.asMap(cur[1]);
            if (!"a".equals(obj.get("_t"))) {
                List<String> keys = Js.keys(obj);
                for (int i = keys.size() - 1; i >= 0; i--) {
                    stack.add(new Object[] {path + "/" + escapePointer(keys.get(i)), obj.get(keys.get(i))});
                }
                continue;
            }
            List<Integer> deletes = new ArrayList<>();
            List<int[]> moves = new ArrayList<>();
            List<Object[]> inserts = new ArrayList<>();
            List<Object[]> updates = new ArrayList<>();
            for (String key : Js.keys(obj)) {
                if (key.equals("_t")) {
                    continue;
                }
                Object item = obj.get(key);
                List<?> leaf = item instanceof List ? (List<?>) item : null;
                if (key.charAt(0) == '_') {
                    int index = arrayIndex(key.substring(1));
                    if (!Js.truthy(item)) {
                        continue;
                    }
                    if (leaf == null) {
                        updates.add(new Object[] {index, item});
                    } else if (leaf.size() == 3) {
                        if (Js.isNumber(leaf.get(2), ARRAY_MOVE)) {
                            moves.add(new int[] {index, moveTarget(leaf.get(1))});
                        } else if (Js.isNumber(leaf.get(2), 0)) {
                            deletes.add(index);
                        }
                    }
                    continue;
                }
                int index = arrayIndex(key);
                if (!Js.truthy(item)) {
                    continue;
                }
                if (leaf == null) {
                    updates.add(new Object[] {index, item});
                } else if (leaf.size() == 1) {
                    inserts.add(new Object[] {index, leaf.get(0)});
                } else if (leaf.size() == 2) {
                    updates.add(new Object[] {index, item});
                } else if (leaf.size() == 3 && Js.isNumber(leaf.get(2), ARRAY_MOVE)) {
                    throw new PatchException(TEXT_DIFF_IN_JSON_PATCH);
                }
            }
            inserts.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
            deletes.sort(Collections.reverseOrder());
            for (int index : deletes) {
                ops.add(new JsonPatchOperation("remove", null, path + "/" + index, null));
                for (int[] m : moves) {
                    if (index < m[0]) {
                        m[0]--;
                    }
                }
            }
            if (!moves.isEmpty()) {
                for (int i = inserts.size() - 1; i >= 0; i--) {
                    int to = (Integer) inserts.get(i)[0];
                    for (int[] m : moves) {
                        if (to < m[1]) {
                            m[1]--;
                        }
                    }
                }
                for (int[] m : moveOpsFromPositionDeltas(moves)) {
                    ops.add(new JsonPatchOperation("move", path + "/" + m[0], path + "/" + m[1], null));
                }
            }
            for (Object[] ins : inserts) {
                ops.add(new JsonPatchOperation("add", null, path + "/" + ins[0], ins[1]));
            }
            List<Object[]> nested = new ArrayList<>();
            for (Object[] u : updates) {
                if (u[1] instanceof List) {
                    List<?> leaf = (List<?>) u[1];
                    if (leaf.size() == 2) {
                        ops.add(new JsonPatchOperation("replace", null, path + "/" + u[0], leaf.get(1)));
                    }
                    continue;
                }
                nested.add(new Object[] {path + "/" + u[0], u[1]});
            }
            for (int i = nested.size() - 1; i >= 0; i--) {
                stack.add(nested.get(i));
            }
        }
        return ops;
    }

    /**
     * Turns array position changes into single moves that, applied one after
     * another, take each item from its old place to its new one (jsondiffpatch's
     * moves/delta-to-sequence).
     */
    private static List<int[]> moveOpsFromPositionDeltas(List<int[]> indexDelta) {
        List<int[]> ops = new ArrayList<>();
        List<int[]> pending = new ArrayList<>(indexDelta);
        int extraCount = 0;
        while (!pending.isEmpty()) {
            int[][] picked = pickNextMove(pending);
            int[] next = picked[0];
            if (next[0] != next[1]) {
                ops.add(new int[] {next[0], next[1]});
                for (int[] d : pending) {
                    if (next[0] == d[0]) {
                        throw new PatchException("trying to move the same item twice");
                    }
                    if (next[0] < d[0]) {
                        d[0]--;
                    }
                    if (next[1] <= d[0]) {
                        d[0]++;
                    }
                }
            }
            if (picked[1] != null) {
                extraCount++;
                if (extraCount > 100) {
                    throw new PatchException("failed to apply all array moves");
                }
                pending.add(picked[1]);
            }
        }
        return ops;
    }

    /** Removes the next move from deltas; returns it and an extra move to make later (or null). */
    private static int[][] pickNextMove(List<int[]> deltas) {
        if (deltas.size() == 1) {
            return new int[][] {deltas.remove(0), null};
        }
        int[] leftTo = deltas.get(0);
        int leftToI = -1;
        int[] rightTo = deltas.get(0);
        int rightToI = -1;
        for (int i = 0; i < deltas.size(); i++) {
            int[] m = deltas.get(i);
            if (leftToI < 0 || m[1] < leftTo[1]) {
                leftTo = m;
                leftToI = i;
            }
            if (rightToI < 0 || m[1] > rightTo[1]) {
                rightTo = m;
                rightToI = i;
            }
        }
        int[] leftFrom = deltas.get(0);
        int leftFromI = -1;
        int[] rightFrom = deltas.get(0);
        int rightFromI = -1;
        for (int i = 0; i < deltas.size(); i++) {
            int[] m = deltas.get(i);
            if (i != leftToI && (leftFromI < 0 || m[0] < leftFrom[0])) {
                leftFrom = m;
                leftFromI = i;
            }
            if (i != rightToI && (rightFromI < 0 || m[0] > rightFrom[0])) {
                rightFrom = m;
                rightFromI = i;
            }
        }
        if (leftFromI < 0 || leftTo[1] < leftFrom[0] || (leftTo[1] < leftTo[0] && leftTo[1] == leftFrom[0])) {
            return new int[][] {deltas.remove(leftToI), null};
        }
        if (rightFromI < 0 || rightTo[1] > rightFrom[0] || (rightTo[1] > rightTo[0] && rightTo[1] == rightFrom[0])) {
            return new int[][] {deltas.remove(rightToI), null};
        }
        int[] m = deltas.remove(leftFromI);
        int shift = 0;
        for (int[] o : deltas) {
            if (o[1] < m[1]) {
                shift--;
            }
            if (o[0] < m[1]) {
                shift++;
            }
        }
        int corrected = m[1] + shift;
        return new int[][] {{m[0], corrected}, {corrected, m[1]}};
    }
}

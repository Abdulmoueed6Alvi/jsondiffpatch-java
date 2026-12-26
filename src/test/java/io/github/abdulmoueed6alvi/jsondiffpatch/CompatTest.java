package io.github.abdulmoueed6alvi.jsondiffpatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Runs the same diffs in jsondiffpatch 0.7.7 (Node, src/test/js) and here, and
 * compares delta, reverse, patch, unpatch and JSON Patch results. More random
 * documents: JSONDIFFPATCH_SEEDS=1-50 mvn test.
 */
class CompatTest {

    static final class Scenario {
        final Object left;
        final Object right;
        final Map<String, Object> options;
        Object foreignDelta;

        Scenario(Object left, Object right, Map<String, Object> options) {
            this.left = left;
            this.right = right;
            this.options = options;
        }

        Object opt(String name) {
            return options == null ? null : options.get(name);
        }
    }

    static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }

    /** jsondiffpatch caches its text-diff engine once any instance uses it, so scenarios with text diffs run apart. */
    static List<Map<String, Object>> runJS(List<Scenario> scenarios) throws Exception {
        Node.node();
        List<Map<String, Object>> results = new ArrayList<>();
        for (int i = 0; i < scenarios.size(); i++) {
            results.add(null);
        }
        for (boolean withText : new boolean[] {false, true}) {
            List<Integer> idx = new ArrayList<>();
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < scenarios.size(); i++) {
                Scenario s = scenarios.get(i);
                if (Js.truthy(s.opt("text_diff")) == withText) {
                    Map<String, Object> o = obj("left", s.left, "right", s.right);
                    if (s.options != null) {
                        o.put("options", s.options);
                    }
                    if (s.foreignDelta != null) {
                        o.put("foreign_delta", s.foreignDelta);
                    }
                    idx.add(i);
                    list.add(o);
                }
            }
            if (list.isEmpty()) {
                continue;
            }
            List<Object> parsed = Js.asList(Json.parse(Node.compat(Json.stringify(list))));
            for (int k = 0; k < parsed.size(); k++) {
                results.set(idx.get(k), Js.asMap(parsed.get(k)));
            }
        }
        return results;
    }

    static JsonDiffPatch makePatcher(Scenario s) {
        JsonDiffPatch.Builder b = JsonDiffPatch.builder();
        if (s.opt("object_hash_key") instanceof String) {
            String key = (String) s.opt("object_hash_key");
            b.objectHash((item, index) -> item instanceof Map ? ((Map<?, ?>) item).get(key) : null);
        }
        if (Js.truthy(s.opt("object_hash_index"))) {
            b.objectHash((item, index) -> "$$index:" + index);
        }
        if (s.opt("match_by_position") instanceof Boolean) {
            b.matchByPosition((Boolean) s.opt("match_by_position"));
        }
        if (s.opt("detect_move") instanceof Boolean) {
            b.detectMove((Boolean) s.opt("detect_move"));
        }
        b.includeValueOnMove(Js.truthy(s.opt("include_value_on_move")));
        b.textDiff(Js.truthy(s.opt("text_diff")));
        if (s.opt("text_diff_min_length") instanceof Number) {
            b.textDiffMinLength(((Number) s.opt("text_diff_min_length")).intValue());
        }
        if (s.opt("exclude") instanceof List) {
            List<?> names = (List<?>) s.opt("exclude");
            b.propertyFilter((name, ctx) -> !names.contains(name));
        }
        b.omitRemovedValues(Js.truthy(s.opt("omit_removed_values")));
        return b.build();
    }

    static Object clone(Object v) {
        return JsonDiffPatch.deepClone(v);
    }

    /** What compat.mjs computes, as JSON text per field. */
    static Map<String, String> javaResults(Scenario s) {
        JsonDiffPatch dp = makePatcher(s);
        Map<String, String> res = new HashMap<>();
        Object delta = dp.diff(clone(s.left), clone(s.right));
        res.put("delta", Json.stringify(delta));
        if (delta != null) {
            if (!Js.truthy(s.opt("omit_removed_values"))) {
                try {
                    res.put("reverse", Json.stringify(dp.reverse(clone(delta))));
                } catch (PatchException e) {
                    Map<String, String> err = new HashMap<>();
                    err.put("error", e.getMessage());
                    return err;
                }
                try {
                    res.put("unpatched", Json.stringify(dp.unpatch(clone(s.right), clone(delta))));
                } catch (PatchException e) {
                    Map<String, String> err = new HashMap<>();
                    err.put("error", e.getMessage());
                    err.put("delta", res.get("delta"));
                    return err;
                }
            }
            try {
                res.put("patched", Json.stringify(dp.patch(clone(s.left), clone(delta))));
            } catch (PatchException e) {
                Map<String, String> err = new HashMap<>();
                err.put("error", e.getMessage());
                err.put("delta", res.get("delta"));
                return err;
            }
            try {
                res.put("jsonpatch", Json.stringify(JsonDiffPatch.toJsonPatch(clone(delta))));
            } catch (PatchException e) {
                res.put("jsonpatch_error", "true");
            }
        }
        return res;
    }

    /** A value written with every object's keys sorted. */
    static String sortedJSON(Object v) {
        return Json.stringify(sorted(v));
    }

    private static Object sorted(Object v) {
        if (v instanceof Map) {
            Map<String, Object> m = new TreeMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                m.put((String) e.getKey(), sorted(e.getValue()));
            }
            return m;
        }
        if (v instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object item : (List<?>) v) {
                out.add(sorted(item));
            }
            return out;
        }
        return v;
    }

    static Map<String, String> jsResults(Map<String, Object> o) {
        Map<String, String> res = new HashMap<>();
        for (Map.Entry<String, Object> e : o.entrySet()) {
            if (!e.getKey().equals("delta_json")) {
                res.put(e.getKey(), Json.stringify(e.getValue()));
            }
        }
        return res;
    }

    static final String[] COMPARE_KEYS = {"delta", "reverse", "patched", "unpatched", "jsonpatch", "jsonpatch_error"};

    static boolean unpatchedOK(Map<String, String> r, String leftSorted) {
        String text = r.get("unpatched");
        if (text == null) {
            return false;
        }
        try {
            return sortedJSON(Json.parse(text)).equals(leftSorted);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static void check(List<Scenario> scenarios) throws Exception {
        List<Map<String, Object>> js = runJS(scenarios);
        List<String> mismatches = new ArrayList<>();
        int fixed = 0;
        for (int i = 0; i < scenarios.size(); i++) {
            Scenario s = scenarios.get(i);
            Map<String, String> g = javaResults(s);
            Map<String, String> j = jsResults(js.get(i));
            String leftSorted = sortedJSON(s.left);
            final int n = i;
            java.util.function.BiConsumer<String, String[]> report = (what, pair) -> mismatches.add(String.format(Locale.ROOT,
                "scenario %d (%s)%nleft:  %s%nright: %s%noptions: %s%njava: %s%njs:   %s",
                n, what, Json.stringify(s.left), Json.stringify(s.right), Json.stringify(s.options), pair[0], pair[1]));
            boolean jsErr = j.containsKey("error");
            boolean javaErr = g.containsKey("error");
            if (jsErr && !javaErr && unpatchedOK(g, leftSorted)) {
                // jsondiffpatch failed to unpatch (wrong reversed index); this port did not.
                if (!g.get("delta").equals(j.get("delta"))) {
                    report.accept("delta", new String[] {g.get("delta"), j.get("delta")});
                }
                fixed++;
                continue;
            }
            if (jsErr && javaErr && g.get("delta") != null && g.get("delta").equals(j.get("delta"))) {
                // Same delta, and both refuse to apply it (diff-match-patch can fail on repeated text).
                continue;
            }
            if (jsErr || javaErr) {
                report.accept("error", new String[] {g.get("error"), j.get("error")});
                continue;
            }
            // The JSON text must be identical, key order included.
            Object deltaJson = js.get(i).get("delta_json");
            if (deltaJson != null && !deltaJson.equals(g.get("delta"))) {
                report.accept("delta text", new String[] {g.get("delta"), (String) deltaJson});
                continue;
            }
            for (String k : COMPARE_KEYS) {
                if (java.util.Objects.equals(g.get(k), j.get(k))) {
                    continue;
                }
                if ((k.equals("reverse") || k.equals("unpatched")) && !unpatchedOK(j, leftSorted) && unpatchedOK(g, leftSorted)) {
                    // jsondiffpatch reversed this array delta wrongly; this port fixes it.
                    fixed++;
                    break;
                }
                report.accept(k, new String[] {g.get(k), j.get(k)});
                break;
            }
        }
        if (!mismatches.isEmpty()) {
            fail(mismatches.size() + " of " + scenarios.size() + " scenarios differ from jsondiffpatch:\n\n"
                + String.join("\n\n", mismatches.subList(0, Math.min(3, mismatches.size()))));
        }
        int limit = Math.max(2, scenarios.size() / 10);
        if (fixed > limit) {
            fail(fixed + " scenarios hit the jsondiffpatch reverse bug (more than " + limit + ")");
        }
    }

    // ------------------------------------------------------------ random data

    static final String[] WORDS = {"alpha", "beta", "gamma", "δέλτα", "東京", "café", "naïve", "x", "", "a/b", "c~d", "10", "2", "_t",
        "id", "😀 smile", "𝒳"};

    /** jsondiffpatch can't patch objects with a "_t" key (it marks array deltas), so that key is left out. */
    static final String[] KEYS;

    static {
        List<String> k = new ArrayList<>();
        for (String w : WORDS) {
            if (!w.equals("_t")) {
                k.add(w);
            }
        }
        k.addAll(Arrays.asList("k1", "k2", "k3", "nested"));
        KEYS = k.toArray(new String[0]);
    }

    static final String LONG_TEXT = "The quick brown fox jumps over the lazy dog. Pack my box with five dozen liquor jugs. "
        + "How vexingly quick daft zebras jump! Sphinx of black quartz, judge my vow. Ünïcödé 😀 ok. ";

    static final class Gen {
        final Random r;
        int nextId;

        Gen(long seed) {
            r = new Random(seed);
        }

        /** A cut that never splits a surrogate pair. */
        int whole(String s, int i) {
            if (i > 0 && i < s.length() && Character.isLowSurrogate(s.charAt(i))) {
                return i + 1;
            }
            return i;
        }

        Object scalar() {
            double x = r.nextDouble();
            if (x < 0.2) {
                return (double) (r.nextInt(56) - 5);
            }
            if (x < 0.3) {
                return Double.parseDouble(String.format(Locale.ROOT, "%.3f", r.nextDouble() * 20 - 10));
            }
            if (x < 0.4) {
                return r.nextBoolean();
            }
            if (x < 0.45) {
                return null;
            }
            if (x < 0.55) {
                return LONG_TEXT.substring(0, 40 + r.nextInt(LONG_TEXT.length() - 40));
            }
            return WORDS[r.nextInt(WORDS.length)];
        }

        Object value(int depth) {
            double x = r.nextDouble();
            if (depth > 3 || x < 0.5) {
                return scalar();
            }
            if (x < 0.75) {
                int n = r.nextInt(8);
                List<Object> out = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    out.add(value(depth + 1));
                }
                return out;
            }
            if (x < 0.85) {
                int n = r.nextInt(7);
                List<Object> out = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    nextId++;
                    out.add(obj("id", (double) nextId, "name", WORDS[r.nextInt(WORDS.length)], "v", scalar()));
                }
                return out;
            }
            Map<String, Object> o = new LinkedHashMap<>();
            for (int i = 0, n = r.nextInt(7); i < n; i++) {
                o.put(KEYS[r.nextInt(KEYS.length)], value(depth + 1));
            }
            return o;
        }

        Object mutate(Object v, int depth) {
            if (v instanceof Map) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<String, Object> e : Js.asMap(v).entrySet()) {
                    double x = r.nextDouble();
                    if (x < 0.15) {
                        continue;
                    }
                    out.put(e.getKey(), x < 0.5 ? mutate(e.getValue(), depth + 1) : e.getValue());
                }
                if (r.nextDouble() < 0.4) {
                    List<String> names = new ArrayList<>(Arrays.asList(KEYS));
                    names.add("new1");
                    names.add("new2");
                    out.put(names.get(r.nextInt(names.size())), value(depth + 1));
                }
                return out;
            }
            if (v instanceof List) {
                List<Object> items = new ArrayList<>();
                for (Object item : Js.asList(v)) {
                    items.add(r.nextDouble() < 0.3 ? mutate(item, depth + 1) : item);
                }
                for (int n = r.nextInt(4); n > 0; n--) {
                    double op = r.nextDouble();
                    if (op < 0.3 && !items.isEmpty()) {
                        items.remove(r.nextInt(items.size()));
                    } else if (op < 0.6) {
                        items.add(r.nextInt(items.size() + 1), value(depth + 1));
                    } else if (!items.isEmpty()) {
                        Object item = items.remove(r.nextInt(items.size()));
                        items.add(r.nextInt(items.size() + 1), item);
                    }
                }
                return items;
            }
            if (v instanceof String) {
                String s = (String) v;
                if (s.length() > 30 && r.nextDouble() < 0.7) {
                    int cut = whole(s, r.nextInt(s.length()));
                    int end = whole(s, Math.min(s.length(), cut + 5));
                    String ins = new String[] {" brave new ", "", "!", " lazy ", "ä😀"}[r.nextInt(5)];
                    return s.substring(0, cut) + ins + s.substring(end);
                }
            }
            if (r.nextDouble() < 0.6) {
                return scalar();
            }
            return v;
        }

        static final String[] TEXT_PIECES = {
            "The quick brown fox", " jumps over", " the lazy dog.", "\n", "\n\n", "Ünïcödé ", "😀", "𝒳𝒴", "東京は", " 100% sure", " #tag",
            " a/b?c=d&e", "\r\n", "Lorem ipsum dolor sit amet, consectetur adipiscing elit. ", "x", " ", "-- ", "'quoted' ", "\"q\" ", "\t",
        };

        String text(int minUnits) {
            StringBuilder b = new StringBuilder();
            while (b.length() < minUnits) {
                b.append(TEXT_PIECES[r.nextInt(TEXT_PIECES.length)]);
            }
            return b.toString();
        }

        /** Changes a few places of s (never splitting a surrogate pair: jsondiffpatch throws on text with a lone surrogate). */
        String editText(String s) {
            for (int n = 1 + r.nextInt(4); n > 0; n--) {
                int at = whole(s, r.nextInt(s.length() + 1));
                switch (r.nextInt(3)) {
                    case 0:
                        s = s.substring(0, at) + TEXT_PIECES[r.nextInt(TEXT_PIECES.length)] + s.substring(at);
                        break;
                    case 1: {
                        int end = whole(s, Math.min(s.length(), at + 1 + r.nextInt(20)));
                        s = s.substring(0, at) + s.substring(end);
                        break;
                    }
                    default: {
                        int end = whole(s, Math.min(s.length(), at + r.nextInt(10)));
                        s = s.substring(0, at) + s.substring(at, end).toUpperCase(Locale.ROOT) + s.substring(end);
                        break;
                    }
                }
            }
            return s;
        }
    }

    static List<Map<String, Object>> optionSets() {
        return Arrays.asList(
            null,
            obj("object_hash_key", "id"),
            obj("object_hash_key", "id", "include_value_on_move", true),
            obj("detect_move", false),
            obj("object_hash_key", "id", "detect_move", false),
            obj("match_by_position", true),
            obj("match_by_position", false),
            obj("object_hash_index", true),
            obj("exclude", Arrays.asList("k2", "_t")),
            obj("omit_removed_values", true, "object_hash_key", "id"),
            obj("text_diff", true),
            obj("text_diff", true, "text_diff_min_length", 20.0, "object_hash_key", "id"));
    }

    static List<Scenario> makeScenarios(int count, long seed) {
        Gen g = new Gen(seed);
        List<Map<String, Object>> sets = optionSets();
        List<Scenario> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            g.nextId = 0;
            Object left = g.value(0);
            if (g.r.nextDouble() < 0.7) {
                left = obj("root", left, "list", g.value(2), "objs", g.value(3));
            }
            Object right = g.mutate(clone(left), 0);
            out.add(new Scenario(left, right, sets.get(i % sets.size())));
        }
        return out;
    }

    static int randomCount() {
        try {
            int n = Integer.parseInt(System.getenv().getOrDefault("JSONDIFFPATCH_CASES", ""));
            if (n > 0) {
                return n;
            }
        } catch (NumberFormatException e) {
            // default
        }
        return 360;
    }

    /** JSONDIFFPATCH_SEEDS: a comma-separated list of seeds or ranges, "1,2,3" or "1-50". */
    static List<Long> randomSeeds() {
        String text = System.getenv("JSONDIFFPATCH_SEEDS");
        if (text == null || text.isEmpty()) {
            return Arrays.asList(1L, 2L, 3L);
        }
        List<Long> seeds = new ArrayList<>();
        for (String s : text.split(",")) {
            s = s.trim();
            String[] parts = s.split("-", 2);
            try {
                long a = Long.parseLong(parts[0]);
                long b = parts.length == 2 ? Long.parseLong(parts[1]) : a;
                for (long n = a; n <= b; n++) {
                    seeds.add(n);
                }
            } catch (NumberFormatException e) {
                // skip
            }
        }
        return seeds;
    }

    static String quote(String s) {
        return Json.stringify(s);
    }

    static List<Scenario> handpicked() {
        String longText = LONG_TEXT.repeat(3);
        String[][] pairs = {
            {"[1,2,3,4,5]", "[5,1,2,3,4]", ""},
            {"[1,2,3,4,5,6,7]", "[7,3,1,6,2,5,4]", ""},
            {"[\"a\",\"b\",\"c\",\"d\"]", "[\"d\",\"c\",\"b\",\"a\"]", ""},
            {"[1,2,3]", "[1,2,3,4,5]", ""},
            {"[1,2,3,4,5]", "[1,5]", ""},
            {"[{\"id\":1,\"v\":1},{\"id\":2,\"v\":2},{\"id\":3}]", "[{\"id\":3},{\"id\":1,\"v\":9}]", "{\"object_hash_key\":\"id\"}"},
            {"[{\"a\":1},{\"b\":2}]", "[{\"a\":2},{\"b\":2},{\"c\":3}]", ""},
            {"[null,{\"a\":1}]", "[{\"b\":1},{\"a\":1}]", ""},
            {"{\"a/b\":1,\"c~d\":[1,2]}", "{\"a/b\":2,\"c~d\":[2,1]}", ""},
            {"{\"10\":1,\"2\":2,\"b\":3,\"a\":4}", "{\"10\":0,\"2\":0,\"b\":0,\"a\":0,\"1\":9}", ""},
            {"1", "\"1\"", ""},
            {"true", "1", ""},
            {"[]", "{}", ""},
            {"null", "{\"a\":null}", ""},
            {"{\"x\":[1,[2,[3,4]]]}", "{\"x\":[1,[2,[4,3,5]]]}", ""},
            {"0.1", "1e21", ""},
            {"{\"n\":1e-7}", "{\"n\":123456789012345680000}", ""},
            {quote(LONG_TEXT), quote(LONG_TEXT.replaceFirst("lazy", "sleepy")), "{\"text_diff\":true}"},
            {"{\"t\":" + quote(longText) + "}", "{\"t\":" + quote(longText.replace("box", "crate")) + "}", "{\"text_diff\":true}"},
            {quote(longText), quote(longText.replace("😀", "😁")), "{\"text_diff\":true}"},
            {quote(longText), quote("%20 # ; / ? 100% & = + $ , " + longText + "\n\nend\r\n"), "{\"text_diff\":true}"},
            {"\"short\"", "\"shorter\"", "{\"text_diff\":true}"},
        };
        List<Scenario> out = new ArrayList<>();
        for (String[] p : pairs) {
            out.add(new Scenario(Json.parse(p[0]), Json.parse(p[1]), p[2].isEmpty() ? null : Js.asMap(Json.parse(p[2]))));
        }
        return out;
    }

    @Test
    void handpickedMatchJavaScript() throws Exception {
        check(handpicked());
    }

    @Test
    void randomDocumentsMatchJavaScript() throws Exception {
        for (long seed : randomSeeds()) {
            check(makeScenarios(randomCount(), seed));
        }
    }

    @Test
    void javaDeltasApplyInJavaScript() throws Exception {
        Node.node();
        List<Scenario> scenarios = makeScenarios(160, 9);
        for (Scenario s : scenarios) {
            s.foreignDelta = makePatcher(s).diff(s.left, s.right);
        }
        List<Map<String, Object>> js = runJS(scenarios);
        for (int i = 0; i < scenarios.size(); i++) {
            Scenario s = scenarios.get(i);
            if (s.foreignDelta == null || s.opt("exclude") != null) {
                continue; // a filtered delta doesn't give the whole right side
            }
            Object patched = js.get(i).get("foreign_patched");
            // Key order may differ here (a key put back goes last), so compare sorted.
            if (!Js.truthy(s.opt("omit_removed_values"))) {
                assertEquals(sortedJSON(s.right), sortedJSON(patched), "scenario " + i + ": jsondiffpatch applied our delta");
            }
            if (js.get(i).containsKey("foreign_unpatched")) {
                assertEquals(sortedJSON(s.left), sortedJSON(js.get(i).get("foreign_unpatched")),
                    "scenario " + i + ": jsondiffpatch unpatched our delta");
            }
        }
    }

    /** Text diffs: the same patch text as jsondiffpatch, and the same result on text that changed since (fuzzy matching). */
    @Test
    void textDiffsMatchJavaScript() throws Exception {
        for (long seed : randomSeeds()) {
            checkTextDiffs(seed);
        }
    }

    static void checkTextDiffs(long seed) throws Exception {
        Gen g = new Gen(seed + 1000);
        Map<String, Object> opts = obj("text_diff", true);
        List<Scenario> scenarios = new ArrayList<>();
        for (int i = 0; i < 240; i++) {
            String a = g.text(60 + g.r.nextInt(1500));
            String b = g.editText(a);
            if (i % 3 == 0) {
                // a lot of lines, for diff-match-patch's line mode
                a = (a + "\n").repeat(1 + g.r.nextInt(4));
                b = g.editText((b + "\n").repeat(1 + g.r.nextInt(4)));
            }
            scenarios.add(new Scenario(a, b, opts));
        }
        check(scenarios);

        List<Scenario> foreign = new ArrayList<>();
        List<Object> mine = new ArrayList<>();
        for (Scenario s : scenarios) {
            JsonDiffPatch dp = makePatcher(s);
            Object delta = dp.diff(s.left, s.right);
            String changed = g.editText((String) s.left);
            Scenario f = new Scenario(changed, s.right, opts);
            f.foreignDelta = delta;
            foreign.add(f);
            Object got;
            try {
                got = dp.patch(changed, delta);
            } catch (PatchException e) {
                got = "<error>";
            }
            mine.add(got);
        }
        List<Map<String, Object>> js = runJS(foreign);
        int failed = 0;
        StringBuilder first = new StringBuilder();
        for (int i = 0; i < foreign.size(); i++) {
            if (foreign.get(i).foreignDelta == null) {
                continue;
            }
            Object want = js.get(i).containsKey("foreign_patched") ? js.get(i).get("foreign_patched") : "<error>";
            if (!java.util.Objects.equals(mine.get(i), want)) {
                failed++;
                if (failed <= 2) {
                    first.append("fuzzy patch ").append(i).append(": java ").append(Json.stringify(mine.get(i)))
                        .append("\njs ").append(Json.stringify(want)).append('\n');
                }
            }
        }
        if (failed > 0) {
            fail(failed + " of " + foreign.size() + " fuzzy patches differ\n" + first);
        }
    }
}

package io.github.abdulmoueed6alvi.jsondiffpatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Fixed cases (the expected JSON comes from jsondiffpatch 0.7.7); they run without Node. */
class JsonDiffPatchTest {
    private final JsonDiffPatch dp = new JsonDiffPatch();

    private String delta(String left, String right) {
        return Json.stringify(dp.diff(Json.parse(left), Json.parse(right)));
    }

    @Test
    void objectsAndArrays() {
        assertEquals("{\"name\":[\"Ada\",\"Ada Lovelace\"],\"langs\":{\"2\":[\"it\"],\"_t\":\"a\"}}",
            delta("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"]}", "{\"name\":\"Ada Lovelace\",\"langs\":[\"en\",\"fr\",\"it\"]}"));
        assertEquals("{\"_t\":\"a\",\"_4\":[\"\",0,3]}", delta("[1,2,3,4,5]", "[5,1,2,3,4]"));
        assertEquals("{\"_t\":\"a\",\"_1\":[2,0,0],\"_2\":[3,0,0],\"_3\":[4,0,0]}", delta("[1,2,3,4,5]", "[1,5]"));
        assertEquals("{\"a\":[1,0,0],\"b\":[2]}", delta("{\"a\":1}", "{\"b\":2}"));
        assertEquals("[1,\"1\"]", delta("1", "\"1\""));
        assertEquals("[[],{}]", delta("[]", "{}"));
        assertEquals("null", delta("{\"a\":[1,{\"b\":2}]}", "{\"a\":[1,{\"b\":2}]}"));
    }

    @Test
    void keysComeOutInJavaScriptOrder() {
        assertEquals("{\"1\":[9],\"2\":[2,0],\"10\":[1,0],\"b\":[3,0],\"a\":[4,0]}",
            delta("{\"10\":1,\"2\":2,\"b\":3,\"a\":4}", "{\"10\":0,\"2\":0,\"b\":0,\"a\":0,\"1\":9}"));
        Map<String, Object> plain = new HashMap<>();
        plain.put("z", 1.0);
        plain.put("a", 1.0);
        plain.put("7", 1.0);
        assertEquals("{\"7\":1,\"a\":1,\"z\":1}", Json.stringify(plain));
    }

    @Test
    void numbersAndStringsAreWrittenAsJavaScriptWritesThem() {
        assertEquals("[0.1,1e+21]", delta("0.1", "1e21"));
        assertEquals("[1e-7,0.000001,123456789012345680000,-0.5,5]",
            Json.stringify(Arrays.asList(1e-7, 0.000001, 123456789012345678901.0, -0.5, 5)));
        assertEquals("\"\\u0001\\n\\\"\\ud800😀\"", Json.stringify("\u0001\n\"\ud800😀"));
        assertEquals("[null,null]", Json.stringify(Arrays.asList(Double.NaN, Double.POSITIVE_INFINITY)));
    }

    @Test
    void patchUnpatchAndReverse() {
        Object left = Json.parse("{\"a\":[1,2,{\"x\":1}],\"b\":\"text\",\"c\":true}");
        Object right = Json.parse("{\"a\":[{\"x\":2},1,3],\"b\":\"text!\",\"d\":null}");
        Object delta = dp.diff(left, right);
        assertEquals(Json.stringify(right), Json.stringify(dp.patch(JsonDiffPatch.deepClone(left), delta)));
        assertEquals(Json.stringify(left), Json.stringify(dp.unpatch(JsonDiffPatch.deepClone(right), delta)));
        Object back = dp.diff(right, left);
        assertEquals(Json.stringify(dp.patch(JsonDiffPatch.deepClone(right), back)),
            Json.stringify(dp.patch(JsonDiffPatch.deepClone(right), dp.reverse(delta))));
        assertNull(dp.reverse(null));
        assertEquals(left, dp.patch(left, null));
    }

    @Test
    void immutableValuesAreCopiedWhenPatched() {
        Object left = Map.of("list", List.of(1, 2, 3), "n", 1);
        Object delta = dp.diff(left, Json.parse("{\"list\":[1,3],\"n\":2}"));
        Object patched = dp.patch(left, delta);
        assertEquals("{\"list\":[1,3],\"n\":2}", Json.stringify(patched));
        assertEquals(Map.of("list", List.of(1, 2, 3), "n", 1), left);
    }

    @Test
    void objectHashMatchesItemsById() {
        JsonDiffPatch byId = JsonDiffPatch.builder()
            .objectHash((item, index) -> item instanceof Map ? ((Map<?, ?>) item).get("id") : null)
            .build();
        Object delta = byId.diff(Json.parse("[{\"id\":1,\"v\":1},{\"id\":2,\"v\":2},{\"id\":3}]"),
            Json.parse("[{\"id\":3},{\"id\":1,\"v\":9}]"));
        assertEquals("{\"1\":{\"v\":[1,9]},\"_t\":\"a\",\"_1\":[{\"id\":2,\"v\":2},0,0],\"_2\":[\"\",0,3]}", Json.stringify(delta));
    }

    @Test
    void textDiffs() {
        JsonDiffPatch text = JsonDiffPatch.builder().textDiff(true).build();
        String a = "The quick brown fox jumps over the lazy dog. Pack my box with five dozen liquor jugs.";
        String b = a.replace("lazy", "sleepy");
        Object delta = text.diff(a, b);
        assertEquals("[\"@@ -32,11 +32,13 @@\\n the \\n-laz\\n+sleep\\n y do\\n\",0,2]", Json.stringify(delta));
        assertEquals(b, text.patch(a, delta));
        assertEquals(a, text.unpatch(b, delta));
        assertEquals("[\"short\",\"shorter\"]", Json.stringify(text.diff("short", "shorter")));
        assertThrows(PatchException.class, () -> text.patch("something else entirely, nothing like it at all", delta));
    }

    @Test
    void propertyFilterAndOmitRemovedValues() {
        JsonDiffPatch filtered = JsonDiffPatch.builder().propertyFilter((name, ctx) -> !name.equals("updatedAt")).build();
        assertEquals("{\"a\":[1,2]}", Json.stringify(filtered.diff(Json.parse("{\"a\":1,\"updatedAt\":1}"),
            Json.parse("{\"a\":2,\"updatedAt\":2}"))));
        JsonDiffPatch small = JsonDiffPatch.builder().omitRemovedValues(true).build();
        assertEquals("{\"a\":[0,2],\"b\":[0,0,0]}", Json.stringify(small.diff(Json.parse("{\"a\":1,\"b\":{\"big\":true}}"),
            Json.parse("{\"a\":2}"))));
    }

    @Test
    void dates() {
        Date d1 = new Date(0);
        assertNull(dp.diff(d1, Instant.EPOCH));
        Object delta = dp.diff(Map.of("at", d1), Map.of("at", Instant.parse("2026-12-22T10:00:00Z")));
        assertEquals("{\"at\":[\"1970-01-01T00:00:00.000Z\",\"2026-12-22T10:00:00.000Z\"]}", Json.stringify(delta));
    }

    @Test
    void jsonPatch() {
        Object delta = dp.diff(Json.parse("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"],\"a/b\":1}"),
            Json.parse("{\"name\":\"Ada Lovelace\",\"langs\":[\"fr\",\"en\",\"it\"]}"));
        assertEquals("[{\"op\":\"replace\",\"path\":\"/name\",\"value\":\"Ada Lovelace\"},"
            + "{\"op\":\"move\",\"from\":\"/langs/1\",\"path\":\"/langs/0\"},"
            + "{\"op\":\"add\",\"path\":\"/langs/2\",\"value\":\"it\"},"
            + "{\"op\":\"remove\",\"path\":\"/a~1b\"}]", Json.stringify(JsonDiffPatch.toJsonPatch(delta)));
        assertTrue(JsonDiffPatch.toJsonPatch(null).isEmpty());
        JsonDiffPatch text = JsonDiffPatch.builder().textDiff(true).textDiffMinLength(5).build();
        assertThrows(PatchException.class, () -> JsonDiffPatch.toJsonPatch(text.diff("hello world", "hello there")));
    }

    @Test
    void badDeltas() {
        assertThrows(PatchException.class, () -> dp.patch(Json.parse("{}"), Json.parse("{\"_t\":\"a\",\"0\":[1]}")));
        assertThrows(PatchException.class, () -> dp.patch(Json.parse("[1]"), Json.parse("{\"_t\":\"a\",\"_0\":[1,2]}")));
        assertThrows(PatchException.class, () -> dp.reverse(Json.parse("[1,2,3,4]")));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1] x"));
    }

    @Test
    void prettyJson() {
        assertEquals("{\n  \"a\": [\n    1,\n    {}\n  ],\n  \"b\": []\n}", Json.stringify(Json.parse("{\"a\":[1,{}],\"b\":[]}"), 2));
    }
}

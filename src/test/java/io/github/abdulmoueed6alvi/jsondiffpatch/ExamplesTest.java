package io.github.abdulmoueed6alvi.jsondiffpatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The Java code in README.md is the body of the example methods here; this
 * runs each one and checks its output against the text block after it.
 */
class ExamplesTest {
    static void quickStart() {
        JsonDiffPatch dp = new JsonDiffPatch();
        Object left = Json.parse("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"],\"born\":1815}");
        Object right = Json.parse("{\"name\":\"Ada Lovelace\",\"langs\":[\"en\",\"fr\",\"it\"],\"born\":1815}");

        Object delta = dp.diff(left, right);
        System.out.println(Json.stringify(delta));

        Object patched = dp.patch(JsonDiffPatch.deepClone(left), delta); // equal to right
        Object original = dp.unpatch(patched, delta);                    // equal to left
        System.out.println(Json.stringify(original));
        System.out.println(Json.stringify(dp.reverse(delta)));
    }

    static void options() {
        JsonDiffPatch dp = JsonDiffPatch.builder()
            // Match array items by id instead of by value, so edits and moves show up.
            .objectHash((item, index) -> item instanceof Map ? ((Map<?, ?>) item).get("id") : null)
            // Store long strings (60 characters or more) as small text diffs.
            .textDiff(true)
            // Leave some properties out of the diff.
            .propertyFilter((name, context) -> !name.equals("updatedAt"))
            .build();

        Object left = Json.parse("{\"todos\":[{\"id\":1,\"done\":false},{\"id\":2,\"done\":false}],"
            + "\"notes\":\"Buy milk, bread and eggs on the way home, and call the plumber about the sink.\","
            + "\"updatedAt\":\"2026-12-21\"}");
        Object right = Json.parse("{\"todos\":[{\"id\":2,\"done\":true},{\"id\":1,\"done\":false}],"
            + "\"notes\":\"Buy milk, bread and cheese on the way home, and call the plumber about the sink.\","
            + "\"updatedAt\":\"2026-12-22\"}");
        System.out.println(Json.stringify(dp.diff(left, right)));
    }

    static void jsonPatch() {
        JsonDiffPatch dp = new JsonDiffPatch();
        Object delta = dp.diff(
            Json.parse("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"]}"),
            Json.parse("{\"name\":\"Ada Lovelace\",\"langs\":[\"fr\",\"en\",\"it\"]}"));
        for (JsonPatchOperation op : JsonDiffPatch.toJsonPatch(delta)) {
            System.out.println(op);
        }
    }

    interface Example {
        void run() throws Exception;
    }

    static String capture(Example e) throws Exception {
        PrintStream old = System.out;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        System.setOut(new PrintStream(b, true, StandardCharsets.UTF_8));
        try {
            e.run();
        } finally {
            System.setOut(old);
        }
        return b.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    void readmeExamplesRunAndPrintWhatTheReadmeSays() throws Exception {
        String readme = new String(Files.readAllBytes(Paths.get("README.md")), StandardCharsets.UTF_8);
        String source = new String(Files.readAllBytes(
            Paths.get("src/test/java/io/github/abdulmoueed6alvi/jsondiffpatch/ExamplesTest.java")), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("```java\n(.*?)```\n\n```text\n(.*?)```", Pattern.DOTALL).matcher(readme);
        List<Example> examples = List.of(ExamplesTest::quickStart, ExamplesTest::options, ExamplesTest::jsonPatch);
        List<String> outputs = new ArrayList<>();
        for (Example e : examples) {
            outputs.add(capture(e));
        }
        int found = 0;
        while (m.find()) {
            found++;
            String indented = m.group(1).replaceAll("(?m)^(?=.)", "        ");
            assertTrue(source.contains(indented), "README block is not in ExamplesTest:\n" + m.group(1));
            assertTrue(outputs.contains(m.group(2)), "README output does not match any example:\n" + m.group(2));
        }
        assertEquals(examples.size(), found, "README java+text block pairs");
    }
}

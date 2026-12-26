// An audit log: store the delta of every change to a record, then show or undo
// any of them. The same deltas can be shown in a browser with jsondiffpatch's
// HTML formatter.
//
//   mvn -q compile && java -cp target/classes examples/AuditLog.java

import io.github.abdulmoueed6alvi.jsondiffpatch.Json;
import io.github.abdulmoueed6alvi.jsondiffpatch.JsonDiffPatch;
import io.github.abdulmoueed6alvi.jsondiffpatch.JsonPatchOperation;
import io.github.abdulmoueed6alvi.jsondiffpatch.ObjectHash;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AuditLog {
    public static void main(String[] args) {
        // Items in "lines" are matched by their sku, so a moved line is a move.
        ObjectHash bySku = (item, index) -> item instanceof Map ? ((Map<?, ?>) item).get("sku") : null;
        // Long strings are stored as small text diffs in the log.
        JsonDiffPatch dp = JsonDiffPatch.builder().objectHash(bySku).textDiff(true).build();
        // JSON Patch has no text diffs, so that view uses a patcher without them.
        JsonDiffPatch plain = JsonDiffPatch.builder().objectHash(bySku).build();

        String[] versions = {
            "{\"status\":\"draft\",\"note\":\"Deliver to the side door, ring twice. The code for the gate is on the invoice.\","
                + "\"lines\":[{\"sku\":\"A1\",\"qty\":1},{\"sku\":\"B2\",\"qty\":3}]}",
            "{\"status\":\"paid\",\"note\":\"Deliver to the side door, ring twice. The code for the gate is on the invoice.\","
                + "\"lines\":[{\"sku\":\"B2\",\"qty\":2},{\"sku\":\"A1\",\"qty\":1}]}",
            "{\"status\":\"shipped\",\"note\":\"Deliver to the front door, knock twice. The code for the gate is on the invoice.\","
                + "\"lines\":[{\"sku\":\"B2\",\"qty\":2},{\"sku\":\"A1\",\"qty\":1},{\"sku\":\"C3\",\"qty\":1}]}",
        };
        List<Object> docs = new ArrayList<>();
        for (String v : versions) {
            docs.add(Json.parse(v));
        }

        List<Object> changes = new ArrayList<>();
        for (int i = 1; i < docs.size(); i++) {
            Object delta = dp.diff(docs.get(i - 1), docs.get(i));
            changes.add(delta);
            System.out.println("change " + i + ": " + Json.stringify(delta));
            List<JsonPatchOperation> ops = JsonDiffPatch.toJsonPatch(plain.diff(docs.get(i - 1), docs.get(i)));
            if (!ops.isEmpty()) {
                System.out.println("  as JSON Patch: " + Json.stringify(ops));
            }
        }

        // Undo the last change.
        Object current = JsonDiffPatch.deepClone(docs.get(docs.size() - 1));
        Object previous = dp.unpatch(current, changes.get(changes.size() - 1));
        System.out.println("after undo: " + Json.stringify(previous));
    }
}

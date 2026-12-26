package io.github.abdulmoueed6alvi.jsondiffpatch;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One JSON Patch (RFC 6902) operation: {@code add}, {@code remove},
 * {@code replace} or {@code move}, as jsondiffpatch's {@code jsonpatch}
 * formatter gives them.
 */
public final class JsonPatchOperation {
    private final String op;
    private final String from;
    private final String path;
    private final Object value;

    JsonPatchOperation(String op, String from, String path, Object value) {
        this.op = op;
        this.from = from;
        this.path = path;
        this.value = value;
    }

    /** @return "add", "remove", "replace" or "move" */
    public String getOp() {
        return op;
    }

    /** @return the JSON Pointer a "move" takes the item from, null for the others */
    public String getFrom() {
        return from;
    }

    /** @return the JSON Pointer of the change */
    public String getPath() {
        return path;
    }

    /** @return the new value for "add" and "replace", null for the others */
    public Object getValue() {
        return value;
    }

    /**
     * The operation as a map with jsondiffpatch's key order, ready for any
     * JSON library: {@code {"op":"move","from":"/a/0","path":"/a/2"}}.
     *
     * @return a new map
     */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("op", op);
        if (op.equals("move")) {
            m.put("from", from);
        }
        m.put("path", path);
        if (op.equals("add") || op.equals("replace")) {
            m.put("value", value);
        }
        return m;
    }

    @Override
    public String toString() {
        return Json.stringify(toMap());
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof JsonPatchOperation)) {
            return false;
        }
        JsonPatchOperation x = (JsonPatchOperation) o;
        return op.equals(x.op) && Objects.equals(from, x.from) && path.equals(x.path) && Objects.equals(value, x.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(op, from, path, value);
    }
}

package io.github.abdulmoueed6alvi.jsondiffpatch;

/** Thrown when a delta cannot be applied or reversed, or turned into JSON Patch. */
public class PatchException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * @param message what went wrong
     */
    public PatchException(String message) {
        super("jsondiffpatch: " + message);
    }
}

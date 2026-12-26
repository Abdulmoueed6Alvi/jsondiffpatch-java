package io.github.abdulmoueed6alvi.jsondiffpatch;

/**
 * Gives a key that identifies an object inside an array, such as its
 * {@code "id"}, so that moved or edited items are matched instead of being
 * removed and added again. Keys are compared as JavaScript's {@code ===}
 * compares them: strings, numbers and booleans by value, maps and lists by
 * identity.
 */
@FunctionalInterface
public interface ObjectHash {
    /**
     * Returns the key of an item.
     *
     * @param item an object (a map) or list inside an array
     * @param index the item's index in its array
     * @return the key, or null when the item has none
     */
    Object hash(Object item, int index);
}

package io.github.abdulmoueed6alvi.jsondiffpatch;

/** Chooses which object properties take part in a diff. */
@FunctionalInterface
public interface PropertyFilter {
    /**
     * Says whether a property is compared.
     *
     * @param name the property name
     * @param context the two objects being compared and where they are
     * @return false to leave the property out of the delta
     */
    boolean include(String name, Context context);
}

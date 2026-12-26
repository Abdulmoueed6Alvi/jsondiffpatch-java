package io.github.abdulmoueed6alvi.jsondiffpatch;

/** Where a {@link PropertyFilter} is called: the two objects being compared and their parents. */
public final class Context {
    private final Object left;
    private final Object right;
    private final Context parent;
    private final Object childName;

    Context(Object left, Object right, Context parent, Object childName) {
        this.left = left;
        this.right = right;
        this.parent = parent;
        this.childName = childName;
    }

    /** @return the old object */
    public Object getLeft() {
        return left;
    }

    /** @return the new object */
    public Object getRight() {
        return right;
    }

    /** @return the context of the enclosing object or array, null at the top */
    public Context getParent() {
        return parent;
    }

    /** @return this object's property name (a String) or index (an Integer) in its parent, null at the top */
    public Object getChildName() {
        return childName;
    }
}

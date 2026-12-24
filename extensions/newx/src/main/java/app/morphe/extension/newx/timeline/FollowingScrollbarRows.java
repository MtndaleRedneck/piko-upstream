package app.morphe.extension.newx.timeline;

import java.util.WeakHashMap;

/** The exact stock LazyColumn scope that produced a measured row, never the latest composition. */
public final class FollowingScrollbarRows {
    // These donor scope and measured-row classes use Object identity for equals and hashCode.
    // Values must not hold their keys. Scoped lists can outlive or be replaced independently of a draw.
    private static final WeakHashMap<Object, Exclusions> SCOPES = new WeakHashMap<>();
    private static final WeakHashMap<Object, Exclusions> MEASURED = new WeakHashMap<>();

    private FollowingScrollbarRows() {}

    /** Called only after stock appends a top/bottom paging indicator or the outer timeline footer. */
    public static synchronized void excludeLastAddedRow(Object scope, int sizeAfterAdd) {
        if (sizeAfterAdd <= 0) return;
        Exclusions previous = SCOPES.get(scope);
        int size = previous == null ? 0 : previous.indices.length;
        if (size == 3 || (size != 0 && previous.indices[size - 1] >= sizeAfterAdd - 1)) return;
        int[] indices = new int[size + 1];
        if (size != 0) System.arraycopy(previous.indices, 0, indices, 0, size);
        indices[size] = sizeAfterAdd - 1;
        SCOPES.put(scope, new Exclusions(indices, -1));
    }

    /** Bind exclusions from the same scope that stock used to create this particular measured item. */
    public static synchronized void measured(Object scope, Object item, int total) {
        Exclusions source = SCOPES.get(scope);
        if (source != null && total > source.indices[source.indices.length - 1]) {
            MEASURED.put(item, new Exclusions(source.indices, total));
        }
    }

    static synchronized Exclusions forMeasure(Object firstMeasured, int total) {
        Exclusions snapshot = MEASURED.get(firstMeasured);
        return snapshot != null && snapshot.total == total ? snapshot : null;
    }

    static final class Exclusions {
        private final int[] indices;
        private final int total;

        private Exclusions(int[] indices, int total) {
            this.indices = indices;
            this.total = total;
        }

        int contentCount() { return total - indices.length; }
        int size() { return indices.length; }
        int discarded(int slot) { return indices[slot]; }

        /** Return the content-relative rank, or -1 for a structural row. */
        int contentIndex(int index) {
            int count = 0;
            for (int ignored : indices) {
                if (ignored == index) return -1;
                if (ignored > index) break;
                count++;
            }
            return index - count;
        }
    }
}

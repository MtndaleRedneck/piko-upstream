package app.morphe.extension.newx.misc;

final class ClassicComposePlacement {
    static final String ID = "PIKO_COMPOSE_ACTION";
    private ClassicComposePlacement() {}

    /** Return the one real middle slot; odd native counts keep the existing floating button. */
    static int slot(int nativeCount, boolean hidden, int capacity) {
        if (hidden || nativeCount < 2 || nativeCount >= capacity || (nativeCount & 1) != 0) return -1;
        return nativeCount / 2;
    }
}

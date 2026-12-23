package app.morphe.extension.newx.timeline;

/** A chrome guard, independent of list/paging metrics. Never relax the real clip. */
final class FollowingThumbHeader {
    private static final int HOLD_MS = 160;
    private static final int RELEASE_MS = 260;
    private int live = -1, from;
    private long at;

    void update(int top, long now) {
        if (live == top) return;
        // Movement into newly occupied screen space is not allowed. A retreat can lag:
        // ride through short hide/show cycles without jumping to the status bar and back.
        from = live == -1 ? top : Math.max(top, position(now));
        live = top;
        at = now;
    }

    int position(long now) {
        if (!animating(now)) return live;
        double t = Math.max(0, (double) (now - at - HOLD_MS) / RELEASE_MS);
        double remaining = 1 - t * t * (3 - 2 * t);
        return live + (int) Math.round((from - live) * remaining);
    }

    boolean animating(long now) {
        return from > live && now - at < HOLD_MS + RELEASE_MS;
    }

    void reset() { live = from = -1; }
}

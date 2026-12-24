package app.morphe.extension.newx.timeline;

/** Presents one app-local bottom pass before a nearby native page append rebases the thumb. */
final class FollowingThumbPaging {
    static final int UNITS = 1_000_000;
    private int loaded, frontier, epoch;
    private boolean sawBottom, fitted;
    private double lastHead, lastTail, rowsPerScreen;

    TimelineThumbGeometry.Metrics measure(int count, double head, double tail) {
        if (count <= 0 || tail <= head) {
            reset();
            return null;
        }
        double viewport = tail - head;
        // A touch fling can move several screens in one frame; magnitude alone is not
        // a seek. The native request-scroll hook explicitly resets independent jumps.
        if (frontier == 0 || count < loaded || (fitted && count > frontier) || (head == 0 && lastHead > 0)) {
            setFrontier(count, viewport);
        } else {
            if (head < lastHead && tail < frontier) retreat();
            if (count > frontier && (sawBottom || (frontier == loaded &&
                    frontier - lastTail > Math.max(Math.min(20, frontier / 3d), viewport * 2)))) {
                // Delaying an append far offscreen would invent a false page boundary.
                setFrontier(count, viewport);
            }
        }
        loaded = count;
        lastHead = head;
        lastTail = tail;
        double remaining = Math.max(0, frontier - tail);
        fitted = head == 0 && remaining == 0;
        if (fitted) return null;
        int extent = Math.max(1, Math.min(UNITS - 1, (int) Math.round(UNITS * rowsPerScreen / frontier)));
        int travel = UNITS - extent;
        int offset = remaining == 0 ? travel : Math.min(travel - 1,
                (int) Math.round(travel * head / (head + remaining)));
        return new TimelineThumbGeometry.Metrics(UNITS, extent, offset, epoch);
    }

    private void setFrontier(int count, double viewport) {
        frontier = count;
        rowsPerScreen = viewport;
        sawBottom = false;
        epoch++;
    }

    void retreat() {
        if (sawBottom) {
            sawBottom = false;
            epoch++;
        }
    }

    boolean paintedBottom(int generation) {
        if (generation != epoch || sawBottom || lastTail < frontier) return false;
        sawBottom = true;
        return true;
    }

    boolean needsRebase() { return sawBottom && loaded > frontier; }

    void reset() {
        loaded = frontier = 0;
        lastHead = lastTail = rowsPerScreen = 0;
        sawBottom = fitted = false;
        epoch++;
    }
}

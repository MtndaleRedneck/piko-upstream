/*
 * Adapted from DrawerGuard in richomeless/x-swipe-patch
 * (https://github.com/richomeless/x-swipe-patch), GPL-3.0.
 * Modified for Piko on 2026-12-27.
 */
package app.morphe.extension.newx.navigation;

/**
 * One touch gesture. A rejected gesture keeps the side menu shut only while the finger is down
 * and for a moment after it lifts, when X reads the release velocity. Main thread only.
 */
final class DrawerSwipeAngle {
    private static final float MAX_SLOPE = 0.364f; // tan(20 degrees)
    static final long RELEASE_MS = 300L;

    final int pointerId;
    private final float downX, downY;
    private final boolean rtl;
    private boolean decided;
    private boolean opens;
    private boolean ended;
    private boolean sawOpen;
    private long endedAt;

    DrawerSwipeAngle(int pointerId, float x, float y, boolean rtl) {
        this.pointerId = pointerId;
        this.downX = x;
        this.downY = y;
        this.rtl = rtl;
    }

    static boolean opens(float dx, float dy, boolean rtl) {
        float opening = rtl ? -dx : dx;
        return opening > 0f && Math.abs(dy) <= opening * MAX_SLOPE;
    }

    void move(float x, float y, float slop) {
        // Twice the touch slop: the first few pixels of a thumb swipe give a noisy angle.
        if (ended || decided || Math.hypot(x - downX, y - downY) < 2f * slop) return;
        decide(x, y);
    }

    /**
     * The menu was open at some point of this gesture, so it is not an accidental open: closing
     * part way and coming back must behave as before.
     */
    void sawOpen() { sawOpen = true; }

    /** The tracked finger lifted. Other fingers may still be down. */
    void lift(float x, float y, float slop) {
        if (ended) return;
        // A finger lifted without really moving is a tap, which is never blocked.
        if (!decided) {
            if (Math.hypot(x - downX, y - downY) < slop) {
                decided = true;
                opens = true;
            } else {
                decide(x, y);
            }
        }
    }

    /** The last finger lifted or the touch was cancelled. */
    void end(long now) {
        if (ended) return;
        ended = true;
        endedAt = now;
    }

    boolean blocks(long now) {
        if (sawOpen || ended && now - endedAt > RELEASE_MS) return false;
        // Until the angle is known nothing may open the menu, except after a cancel.
        return decided ? !opens : !ended;
    }

    private void decide(float x, float y) {
        decided = true;
        opens = opens(x - downX, y - downY, rtl);
    }
}

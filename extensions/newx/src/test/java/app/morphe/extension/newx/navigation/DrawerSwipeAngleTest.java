package app.morphe.extension.newx.navigation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DrawerSwipeAngleTest {
    private static final float SLOP = 8f;

    private static DrawerSwipeAngle down() { return new DrawerSwipeAngle(0, 0, 0, false); }

    @Test public void flatSwipeOpens() {
        assertTrue(DrawerSwipeAngle.opens(100, 0, false));
        assertTrue(DrawerSwipeAngle.opens(100, -36, false));
        assertTrue(DrawerSwipeAngle.opens(-100, 36, true));
    }

    @Test public void diagonalVerticalAndBackwardDoNotOpen() {
        assertFalse(DrawerSwipeAngle.opens(100, 38, false));
        assertFalse(DrawerSwipeAngle.opens(100, -100, false));
        assertFalse(DrawerSwipeAngle.opens(0, 100, false));
        assertFalse(DrawerSwipeAngle.opens(-100, 0, false));
        assertFalse(DrawerSwipeAngle.opens(100, 0, true));
    }

    @Test public void rejectedGestureStopsBlockingAfterRelease() {
        DrawerSwipeAngle g = down();
        g.move(50, 50, SLOP);
        assertTrue(g.blocks(0));
        g.lift(60, 60, SLOP);
        g.end(1000);
        assertTrue(g.blocks(1000 + DrawerSwipeAngle.RELEASE_MS));
        assertFalse(g.blocks(1001 + DrawerSwipeAngle.RELEASE_MS));
    }

    @Test public void acceptedGestureAndTapNeverBlock() {
        DrawerSwipeAngle swipe = down();
        swipe.move(100, 5, SLOP);
        assertFalse(swipe.blocks(0));
        DrawerSwipeAngle tap = down();
        tap.lift(2, 3, SLOP);
        tap.end(10);
        assertFalse(tap.blocks(10));
    }

    @Test public void cancelBeforeADecisionDoesNotBlock() {
        DrawerSwipeAngle g = down();
        assertTrue(g.blocks(0));
        g.end(5);
        assertFalse(g.blocks(5));
        g.move(50, 50, SLOP);
        assertFalse(g.blocks(6));
    }

    @Test public void closeThenReverseKeepsAnOpenMenuUsable() {
        DrawerSwipeAngle g = down();
        g.sawOpen();
        g.move(-100, 0, SLOP);
        assertFalse(g.blocks(0));
        g.lift(-20, 0, SLOP);
        g.end(10);
        assertFalse(g.blocks(10));
        DrawerSwipeAngle next = down();
        next.move(50, 50, SLOP);
        assertTrue(next.blocks(20));
    }

    @Test public void liftingTheFirstFingerKeepsTheRejection() {
        DrawerSwipeAngle g = down();
        g.move(50, 50, SLOP);
        g.lift(60, 60, SLOP);
        assertTrue(g.blocks(10_000));
    }
}

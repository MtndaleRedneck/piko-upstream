package app.morphe.extension.newx.timeline;

import org.junit.Test;
import static org.junit.Assert.*;

public class FollowingThumbPagingTest {
    private static double progress(TimelineThumbGeometry.Metrics m) {
        return (double) m.offset / (m.range - m.extent);
    }

    @Test public void mixedVisibleSizesMoveContinuouslyThroughRowBoundaries() {
        var p = new FollowingThumbPaging();
        var a = p.measure(100, 69.995, 73.5);
        var b = p.measure(100, 70.0, 73.5025);
        var c = p.measure(100, 70.01, 73.505);
        assertTrue(progress(a) < progress(b));
        assertTrue(progress(b) < progress(c));
        assertTrue(progress(c) - progress(a) < .001);
        assertEquals(a.extent, c.extent);
        assertEquals(progress(a), progress(p.measure(100, 69.995, 73.5)), .00001);
    }

    @Test public void nearbyPrefetchReachesPaintedBottomBeforeJumpingBack() {
        var p = new FollowingThumbPaging();
        var original = p.measure(20, 14, 18);
        var append = p.measure(40, 14, 18);
        assertEquals(progress(original), progress(append), 0);
        assertEquals(original.extent, append.extent);
        assertTrue(progress(p.measure(40, 15, 19)) > progress(original));
        var edge = p.measure(40, 16, 20);
        assertEquals(1, progress(edge), 0);
        p.paintedBottom(edge.presentationEpoch - 1);
        assertEquals(1, progress(p.measure(40, 16, 20)), 0);
        p.paintedBottom(edge.presentationEpoch);
        var jumped = p.measure(40, 16, 20);
        assertEquals(16d / 36, progress(jumped), .00001);
        assertTrue(progress(p.measure(40, 17, 21)) > progress(jumped));
    }

    @Test public void alreadyPaintedBottomImmediatelyUsesNewPageOnAppend() {
        var p = new FollowingThumbPaging();
        var edge = p.measure(20, 16, 20);
        p.paintedBottom(edge.presentationEpoch);
        assertEquals(16d / 36, progress(p.measure(40, 16, 20)), .00001);
    }

    @Test public void retreatInvalidatesPriorPaintAndFlingDoesNotSkipTheNewBottom() {
        var p = new FollowingThumbPaging();
        var old = p.measure(30, 26, 30);
        p.paintedBottom(old.presentationEpoch);
        var retreat = p.measure(50, 25, 29);
        assertNotEquals(old.presentationEpoch, retreat.presentationEpoch);
        assertEquals(25d / 26, progress(retreat), .00001);
        var fast = p.measure(50, 40, 44);
        assertEquals(1, progress(fast), 0);
        assertFalse(p.paintedBottom(old.presentationEpoch));
        assertTrue(p.paintedBottom(fast.presentationEpoch));
        assertEquals(40d / 46, progress(p.measure(50, 40, 44)), .00001);
    }

    @Test public void largeSeekAndFeedShrinkDoNotInheritExistingPageBoundary() {
        var p = new FollowingThumbPaging();
        p.measure(30, 20, 24);
        p.measure(40, 21, 25);
        assertEquals(0, progress(p.measure(40, 0, 3)), 0);
        assertEquals(0, progress(p.measure(12, 0, 3)), 0);
        assertEquals(1, progress(p.measure(12, 9, 12)), 0);
        p.reset();
        assertNull(p.measure(3, 0, 3));
    }
}

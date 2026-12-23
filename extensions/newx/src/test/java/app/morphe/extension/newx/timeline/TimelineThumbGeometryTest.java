package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class TimelineThumbGeometryTest {
    private static TimelineThumbGeometry.Bounds measure(int total, int first, int last, long start, long end) {
        return TimelineThumbGeometry.measureRecyclerView(total, first, last, start, end, 0, 100, 100, 4);
    }

    @Test public void noScrollableRangeHasNoThumb() {
        assertNull(measure(3, 0, 2, 0, 100));
        assertNull(measure(0, 0, 0, 0, 100));
    }

    @Test public void minimumLengthIsTwiceWidth() {
        var bounds = measure(200, 0, 2, 0, 150);
        assertEquals(0, bounds.top, 0);
        assertEquals(8, bounds.bottom, 0);
    }

    @Test public void proportionalLengthAndTravelUsePixelMetrics() {
        var bounds = measure(20, 4, 6, -25, 125);
        assertEquals(23, bounds.top, 0);
        assertEquals(33, bounds.bottom, 0);
    }

    @Test public void clampsToBothTrackEnds() {
        var start = measure(200, 0, 2, 12, 162);
        var end = measure(200, 197, 199, -62, 88);
        assertEquals(0, start.top, 0);
        assertEquals(100, end.bottom, 0);
    }

    @Test public void supportsOneTallRow() {
        var bounds = measure(1, 0, 0, -50, 150);
        assertEquals(25, bounds.top, 0);
        assertEquals(75, bounds.bottom, 0);
    }

    @Test public void moreLoadedRowsYieldAShorterThumb() {
        var before = measure(12, 4, 6, -25, 125);
        var after = measure(24, 4, 6, -25, 125);
        assertEquals(17, before.bottom - before.top, 0);
        assertEquals(8, after.bottom - after.top, 0);
    }

    @Test public void rejectsMalformedMetrics() {
        assertNull(measure(10, 4, 3, 0, 100));
        assertNull(measure(10, 1, 10, 0, 100));
        assertNull(measure(10, 1, 4, 0, 0));
        assertNull(TimelineThumbGeometry.measureRecyclerView(20, 1, 6, 0, 100, 0, 100, 7, 4));
    }
}

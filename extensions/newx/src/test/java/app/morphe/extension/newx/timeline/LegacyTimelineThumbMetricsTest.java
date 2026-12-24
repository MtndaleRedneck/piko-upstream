package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class LegacyTimelineThumbMetricsTest {
    @Test public void equalRowsAtTopAndFiveRowsDownUseTheSameProportionalLength() {
        var top = TimelineThumbGeometry.measureRecyclerView(20, 0, 4, 0, 500, 0, 500, 500, 4);
        var moved = TimelineThumbGeometry.measureRecyclerView(20, 5, 9, 0, 500, 0, 500, 500, 4);
        assertEquals(0, top.top, 0);
        assertEquals(125, top.bottom, 0);
        assertEquals(125, moved.top, 0);
        assertEquals(250, moved.bottom, 0);
    }

    @Test public void appendedRowsChangeTheExactRangeWithoutAnArtificialEndOffset() {
        var before = TimelineThumbGeometry.recyclerMetrics(10, 5, 9, 0, 500, 0, 500);
        var after = TimelineThumbGeometry.recyclerMetrics(20, 5, 9, 0, 500, 0, 500);
        assertEquals(1000, before.range);
        assertEquals(2000, after.range);
        assertEquals(500, before.extent);
        assertEquals(before.extent, after.extent);
        assertEquals(500, before.offset);
        assertEquals(before.offset, after.offset);
        var mixedEnd = TimelineThumbGeometry.recyclerMetrics(9, 6, 8, -65, 105, 0, 100);
        assertEquals(510, mixedEnd.range);
        assertEquals(405, mixedEnd.offset);
    }

    @Test public void noThumbForAnEmptyOrFittingViewport() {
        assertNull(TimelineThumbGeometry.recyclerMetrics(0, Integer.MAX_VALUE, -1, 0, 0, 0, 500));
        assertNull(TimelineThumbGeometry.recyclerMetrics(5, 0, 4, 0, 500, 0, 500));
    }
}

package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class LoadedTimelineThumbGeometryTest {
    @Test public void stockSmoothMetricsUsePartialEdgeChildrenAndPaddedViewport() {
        // Positions 4 to 7; decorated rows span -12 through 126, extent is the 100 px viewport.
        var m = TimelineThumbGeometry.recyclerMetrics(75, 4, 7, -12, 126, 0, 100);
        assertEquals(2587, m.range); // (int)(138 / 4f * 75)
        assertEquals(100, m.extent);
        assertEquals(150, m.offset); // round(4 * 34.5 + 12)
        assertSame(m, TimelineThumbGeometry.forLoadedViewport(m, true));
    }

    @Test public void stockOffsetRoundsAndRangeTruncatesSeparately() {
        var m = TimelineThumbGeometry.recyclerMetrics(31, 5, 10, -13, 112, 7, 107);
        assertEquals(645, m.range); // (int)(125 / 6f * 31)
        assertEquals(100, m.extent);
        assertEquals(124, m.offset); // round(5 * 125/6f + (7 - -13))
    }

    @Test public void appendUsesNewRangeAtSamePostCoordinatesOnFirstMeasuredFrame() {
        var before = TimelineThumbGeometry.recyclerMetrics(110, 104, 109, -24, 230, 0, 230);
        var after = TimelineThumbGeometry.recyclerMetrics(150, 104, 109, -24, 230, 0, 230);
        var end = TimelineThumbGeometry.forLoadedViewport(before, false);
        assertEquals(end.range - end.extent, end.offset);
        assertEquals(before.offset, after.offset);
        assertEquals(before.extent, after.extent);
        assertEquals(6350, after.range);
        assertEquals(4427, after.offset);
        assertSame(after, TimelineThumbGeometry.forLoadedViewport(after, true));
        var pixels = TimelineThumbGeometry.measureRecyclerView(150, 104, 109, -24, 230, 0, 230, 700, 4);
        assertEquals(488, pixels.top, 0);
        assertEquals(513, pixels.bottom, 0);
    }

    @Test public void trueLoadedEndPinsDespiteComposePaddingOrApproximation() {
        var m = TimelineThumbGeometry.recyclerMetrics(22, 18, 20, -30, 111, 0, 120);
        assertEquals(876, m.offset);
        assertEquals(914, m.range - m.extent);
        // A trailing zero-sized footer can be in the adapter count but outside pixel candidates.
        assertSame(m, TimelineThumbGeometry.forLoadedViewport(m, true));
        assertEquals(914, TimelineThumbGeometry.forLoadedViewport(m, false).offset);
    }

    @Test public void footerWhenPresentCountsAndCanSupplyTheVisibleBottomChild() {
        var before = TimelineThumbGeometry.recyclerMetrics(52, 47, 50, -23, 116, 0, 145);
        var footerVisible = TimelineThumbGeometry.recyclerMetrics(52, 47, 51, -23, 150, 0, 145);
        assertEquals(1807, before.range);
        assertEquals(1799, footerVisible.range);
        assertEquals(139, before.extent);
        assertEquals(145, footerVisible.extent);
    }

    @Test public void twoVisibleBottomBarsCannotWidenAnAlreadyClippedListTrack() {
        assertEquals(800, TimelineThumbGeometry.clipTrackBottom(800, 820, 840));
        assertEquals(770, TimelineThumbGeometry.clipTrackBottom(800, 820, 770));
        assertEquals(690, TimelineThumbGeometry.clipTrackBottom(800, 690, 770));
    }

    @Test public void noScrollableRangeDoesNotBecomeAnEndThumb() {
        assertNull(TimelineThumbGeometry.recyclerMetrics(3, 0, 2, 0, 220, 0, 240));
    }

    @Test public void visualAdapterKeepsOffsetInsideNativeTravel() {
        var origin = new TimelineThumbGeometry.Metrics(1500, 275, -3);
        var end = new TimelineThumbGeometry.Metrics(1500, 275, 1251);
        assertEquals(0, TimelineThumbGeometry.forLoadedViewport(origin, true).offset);
        assertEquals(1225, TimelineThumbGeometry.forLoadedViewport(end, true).offset);
    }
}

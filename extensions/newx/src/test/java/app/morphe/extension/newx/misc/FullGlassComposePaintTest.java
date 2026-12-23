package app.morphe.extension.newx.misc;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class FullGlassComposePaintTest {
    @Test public void roomySlotsPaintAnOvalWithTwoDpClearancePerEdge() {
        assertEquals(76f, FullGlassComposePaint.width(80f, 54f, 1f), 0);
        assertEquals(152f, FullGlassComposePaint.width(160f, 108f, 2f), 0);
    }

    @Test public void tightSlotsPaintACircleAtFullNativeHeight() {
        assertEquals(54f, FullGlassComposePaint.width(58f, 54f, 1f), 0);
        assertEquals(54f, FullGlassComposePaint.width(51f, 54f, 1f), 0);
        assertEquals(60f, FullGlassComposePaint.width(64f, 60f, 1f), 0);
        assertEquals(56f, FullGlassComposePaint.width(60f, 54f, 1f), 0);
    }

    @Test public void veryNarrowTransientSlotsKeepExistingPaint() {
        assertEquals(0f, FullGlassComposePaint.width(49f, 54f, 1f), 0);
        assertEquals(0f, FullGlassComposePaint.width(8f, 54f, 1f), 0);
        assertEquals(54f, FullGlassComposePaint.width(50f, 54f, 1f), 0);
    }

    @Test public void invalidBoundsNeverPaint() {
        assertEquals(0f, FullGlassComposePaint.width(Float.NaN, 54f, 1f), 0);
        assertEquals(0f, FullGlassComposePaint.width(64f, 0f, 1f), 0);
        assertEquals(0f, FullGlassComposePaint.width(64f, 54f, Float.POSITIVE_INFINITY), 0);
    }
}

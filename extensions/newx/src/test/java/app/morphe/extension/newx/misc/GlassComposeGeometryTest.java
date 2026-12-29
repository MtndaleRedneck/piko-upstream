package app.morphe.extension.newx.misc;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class GlassComposeGeometryTest {
    private record Row(float[] left, float[] widths, float padding, float extra, float height, float density) {
        // Exact settled i1.c/j1.a dimensions from the supported X. Width here is the glass
        // pill, not the phone viewport. Both f1 item layout and c.d paint use i1.c.
        static Row settled(int count, float pillWidthDp, float density) {
            float pill = pillWidthDp * density;
            float pad = 4f * density;
            float height = Math.round(62f * density) - Math.round(pad * 2f);
            float natural = (pill - 2f * pad) / count;
            float selected = Math.max(height, Math.min(Math.max(77f * density, natural), natural + 8f * density));
            float step = (pill - selected - 2f * pad) / (count - 1);
            float[] left = new float[count], widths = new float[count];
            for (int i = 0; i < count; i++) {
                widths[i] = natural;
                left[i] = selected / 2f + i * step - natural / 2f;
            }
            return new Row(left, widths, pad, selected - natural, height, density);
        }
        float[] insets(float index, int action) {
            return GlassComposeGeometry.inset(index, action, left.length, indicatorWidth(), height,
                    left, widths, padding, extra, density);
        }
        float indicatorWidth() { return Math.round(widths[0] + extra); }
        float actionWidth(int action) { return Math.min(height, Math.min(54f*density, Math.round(widths[action]))); }
        float center(int index, boolean indicator) {
            float x = padding + left[index];
            return indicator ? Math.round(x-extra/2f) + indicatorWidth()/2f : Math.round(x) + Math.round(widths[index])/2f;
        }
    }

    @Test public void roundOnlyEligibleSettledNeighborsAtEverySupportedPosition() {
        for (int count = 2; count <= 5; count++) {
            for (float dp : new float[]{258f, 263f, 273f, 312f, 390f}) {
                for(float density : new float[]{1f, 1.137f, 2.75f, 3f}) {
                    Row r = Row.settled(count, dp, density);
                    for (int action = 0; action < count; action++) for (int tab = 0; tab < count; tab++) {
                        float[] result = r.insets(tab, action);
                        if (action*2 != count-1 || Math.abs(tab-action) != 1 || tab == 0 || tab == count-1) {
                            assertNull(result);
                            continue;
                        }
                        assertNotNull(result);
                        float width = r.indicatorWidth() - 2f * result[0], height = r.height - 2f * result[1];
                        assertEquals(width, height, .002f);
                        assertTrue(width <= 54f * density + .002f);
                        float center = r.center(tab, true), blue = r.center(action, false);
                        float gap = Math.abs(center-blue)-(width+r.actionWidth(action))/2f;
                        assertTrue(gap + .002f >= 2f * density);
                        assertEquals(gap, Math.abs((dp*density-center)-(dp*density-blue))-(width+r.actionWidth(action))/2f, .002f);
                    }
                }
            }
        }
    }

    @Test public void neighborsMatchTheComposeCircleWhenThereIsRoom() {
        for (float density : new float[]{1f, 2.75f, 3f}) {
            Row r = Row.settled(5, 330f, density);
            for (int tab : new int[]{1, 3}) {
                float[] result = r.insets(tab, 2);
                assertEquals(r.actionWidth(2), r.indicatorWidth() - 2f * result[0], .002f);
                assertEquals(r.actionWidth(2), r.height() - 2f * result[1], .002f);
            }
        }
    }

    @Test public void nonAdjacentAndEndpointsRestoreExactlyAndCrossingNeverMovesTheCenter() {
        Row r = Row.settled(5, 270f, 1f);
        assertNull(r.insets(0f, 2));
        assertNull(r.insets(2f, 2));
        assertNull(r.insets(4f, 2));
        for (float x : new float[]{.25f, .5f, .9f, 1f, 1.25f, 1.75f, 2.25f, 2.75f, 3f, 3.1f, 3.5f, 3.75f}) {
            float[] insets = r.insets(x, 2);
            assertNotNull(insets);
            float paintWidth = r.indicatorWidth() - 2f*insets[0];
            assertEquals(r.indicatorWidth()/2f, insets[0] + paintWidth/2f, 0f);
            assertEquals(r.height()/2f, insets[1] + (r.height()-2f*insets[1])/2f, 0f);
            assertTrue(paintWidth >= 20f);
        }
    }

    @Test public void centeredThreeSlotRowPreservesBothStockEndpoints() {
        Row r = Row.settled(3, 270f, 1f);
        assertNull(r.insets(0f, 1));
        assertNull(r.insets(2f, 1));
    }

    @Test public void invalidOrMismatchedNativeDataDoesNotChangeStock() {
        Row r = Row.settled(5, 270f, 1f);
        assertNull(r.insets(Float.NaN, 2));
        assertNull(r.insets(1f, 5));
        assertNull(GlassComposeGeometry.inset(1f, 2, 6, 60f, 54f, r.left, r.widths, 4f, 8f, 1f));
        assertNull(GlassComposeGeometry.inset(1f, 2, 5, 60f, 54f, null, r.widths, 4f, 8f, 1f));
    }
}

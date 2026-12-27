package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GapAnchorGeometryTest {
    @Test public void modelChangeWithoutGeometryChangeCanKeepOriginalTarget() {
        assertTrue(GapAnchorGeometry.unchangedOutsideGap(210, 48, 210, 48, 258, 258));
    }
    @Test public void onlyAStockSpinnerResizingTheGapMayMoveTheLowerRow() {
        assertTrue(GapAnchorGeometry.unchangedOutsideGap(210, 48, 210, 30, 258, 240));
        assertFalse(GapAnchorGeometry.unchangedOutsideGap(210, 48, 210, 30, 258, 239));
        assertFalse(GapAnchorGeometry.unchangedOutsideGap(210, 48, 200, 30, 258, 230));
        assertFalse(GapAnchorGeometry.unchangedOutsideGap(210, 48, 210, 0, 258, 210));
    }
}

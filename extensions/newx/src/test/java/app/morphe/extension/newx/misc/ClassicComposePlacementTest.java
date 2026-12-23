package app.morphe.extension.newx.misc;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ClassicComposePlacementTest {
    @Test public void exactCenterWhenRealCenterSlotExists() {
        assertEquals(1, ClassicComposePlacement.slot(2, false, 5));
        assertEquals(2, ClassicComposePlacement.slot(4, false, 5));
    }

    @Test public void fullOrEvenTotalUsesFloatingWithoutReplacingNativeTabs() {
        for (int count : new int[]{0, 1, 3, 5, 6}) {
            assertEquals(-1, ClassicComposePlacement.slot(count, false, 5));
        }
    }

    @Test public void existingHiddenChoiceStillLeavesTheFab() {
        assertEquals(-1, ClassicComposePlacement.slot(2, true, 5));
        assertEquals(-1, ClassicComposePlacement.slot(4, true, 5));
    }
}

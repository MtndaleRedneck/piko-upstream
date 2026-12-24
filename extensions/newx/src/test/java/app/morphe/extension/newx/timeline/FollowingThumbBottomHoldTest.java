package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.*;

public final class FollowingThumbBottomHoldTest {
    @Test public void requiresTwoDistinctFullRastersAtLeastFortyEightMillisecondsApart() {
        var hold = new FollowingThumbBottomHold.HoldWindow();
        assertFalse(hold.ready());
        assertEquals(0, hold.delayAfter(100));
        hold.record(10, 100, true);
        assertFalse(hold.ready());
        assertEquals(48, hold.delayAfter(100));
        hold.record(11, 147, true);
        assertFalse(hold.ready());
        assertEquals(1, hold.delayAfter(147));
        hold.record(12, 148, true);
        assertTrue(hold.ready());
        assertEquals(0, hold.delayAfter(150));
    }

    @Test public void aSlowSingleTraversalCannotSatisfyBothCheckpoints() {
        var hold = new FollowingThumbBottomHold.HoldWindow();
        hold.record(10, 100, true);
        hold.record(10, 158, true);
        assertFalse(hold.ready());
        hold.record(11, 165, true);
        assertTrue(hold.ready());
    }

    @Test public void aMissingOrMaskedRasterClearsTheHoldAndReopeningNeedsAFullNewHold() {
        var hold = new FollowingThumbBottomHold.HoldWindow();
        hold.record(10, 100, true);
        hold.record(11, 130, false);
        hold.record(12, 149, true);
        assertFalse(hold.ready());
        assertEquals(48, hold.delayAfter(149));
        hold.record(13, 197, true);
        assertTrue(hold.ready());
        hold.record(14, 198, false);
        assertFalse(hold.ready());
    }
}

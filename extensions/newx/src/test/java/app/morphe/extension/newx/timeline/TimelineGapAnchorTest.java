package app.morphe.extension.newx.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;

/** The saved spot around a "Show more posts" button, with the sizes from a real device recording. */
public class TimelineGapAnchorTest {
    private final TimelineGapBridge.Gap gap = new TimelineGapBridge.Gap("cursor", 1, "value");
    private final TimelineGapBridge.Row above = new TimelineGapBridge.Row(188, "a", "tweet-1", 1, -1035, 1900, true);
    private final TimelineGapBridge.Row button = new TimelineGapBridge.Row(189, "g", "cursor", 1, 865, 144, false);
    private final TimelineGapBridge.Row below = new TimelineGapBridge.Row(190, "b", "tweet-2", 1, 1009, 600, true);
    private final TimelineGapBridge.Anchor saved =
            new TimelineGapBridge.Anchor(null, null, gap, above, button, below, 0, 0L);

    private static TimelineGapBridge.Pose pose(int start, int end, TimelineGapBridge.Row... rows) {
        return new TimelineGapBridge.Pose(Arrays.asList(rows), start, end);
    }

    @Test
    public void holdsWhenABarHidesOrShows() {
        assertNull(saved.mismatch(pose(0, 1698, above, button, below)));
        assertNull(saved.mismatch(pose(0, 1962, above, button, below)));
        assertNull(saved.mismatch(pose(0, 1443, above, button, below)));
    }

    @Test
    public void holdsWhenOnlyTheButtonGrowsIntoASpinner() {
        TimelineGapBridge.Row spinner = new TimelineGapBridge.Row(189, "g", "cursor", 1, 865, 200, false);
        TimelineGapBridge.Row pushed = new TimelineGapBridge.Row(190, "b", "tweet-2", 1, 1065, 600, true);
        assertNull(saved.mismatch(pose(0, 1962, above, spinner, pushed)));
    }

    @Test
    public void saysWhyItIsNotUsed() {
        TimelineGapBridge.Row scrolled = new TimelineGapBridge.Row(188, "a", "tweet-1", 1, -1059, 1900, true);
        assertEquals("the post above the button moved", saved.mismatch(pose(0, 1962, scrolled, button, below)));
        assertEquals("the button is no longer on screen", saved.mismatch(pose(0, 1962, above, below)));
        assertEquals("the post below the button changed", saved.mismatch(pose(0, 1962, above, button)));
    }

    @Test
    public void movingViewportUsesTheCurrentLowerPostOffset() {
        TimelineGapBridge.Row upperNow = new TimelineGapBridge.Row(188, "a", "tweet-1", 1, -1067, 1900, true);
        TimelineGapBridge.Row gapNow = new TimelineGapBridge.Row(189, "g", "cursor", 1, 833, 200, false);
        TimelineGapBridge.Row lowerNow = new TimelineGapBridge.Row(190, "b", "tweet-2", 1, 1033, 600, true);
        assertEquals(lowerNow, saved.visibleLowerPost(pose(0, 1698, upperNow, gapNow, lowerNow)));
    }

    @Test
    public void movingViewportNeverPullsAnOffscreenOrReplacedPostBackIntoView() {
        TimelineGapBridge.Row replacement = new TimelineGapBridge.Row(190, "c", "tweet-3", 1, 1009, 600, true);
        assertNull(saved.visibleLowerPost(pose(0, 1000, above, button, below)));
        assertNull(saved.visibleLowerPost(pose(1009, 1962, above, button, below)));
        assertNull(saved.visibleLowerPost(pose(0, 1962, above, button, replacement)));
        assertNull(saved.visibleLowerPost(pose(0, 1962, above, below)));
    }

    /** Scrolling away and back before the posts arrive must not lose the saved spot. */
    @Test
    public void leavingTheButtonOnlyMattersWhenThePostsArrive() {
        assertEquals(GapAnchorGeometry.LoadStep.WAIT, GapAnchorGeometry.loadStep(true, false, true));
        assertEquals(below, saved.visibleLowerPost(pose(0, 1962, above, button, below)));
        assertEquals(GapAnchorGeometry.LoadStep.APPLY, GapAnchorGeometry.loadStep(false, true, false));
        assertEquals(GapAnchorGeometry.LoadStep.OFF_SCREEN, GapAnchorGeometry.loadStep(true, true, false));
        assertEquals(GapAnchorGeometry.LoadStep.NOTHING_NEW, GapAnchorGeometry.loadStep(true, false, false));
    }

    @Test
    public void aLeftOverScrollFractionStillCountsAsStill() {
        org.junit.Assert.assertTrue(GapAnchorGeometry.atRest(false, 0f));
        org.junit.Assert.assertTrue(GapAnchorGeometry.atRest(false, 0.5f));
        org.junit.Assert.assertTrue(GapAnchorGeometry.atRest(false, -0.37f));
        org.junit.Assert.assertFalse(GapAnchorGeometry.atRest(false, 0.75f));
        org.junit.Assert.assertFalse(GapAnchorGeometry.atRest(false, -12f));
        org.junit.Assert.assertFalse(GapAnchorGeometry.atRest(true, 0f));
    }
}

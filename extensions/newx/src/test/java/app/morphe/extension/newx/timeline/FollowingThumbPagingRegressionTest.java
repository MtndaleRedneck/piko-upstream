package app.morphe.extension.newx.timeline;

import java.util.ArrayList;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FollowingThumbPagingRegressionTest {
    private static final int VIEWPORT = 1000;
    private static final int ROW = 200;
    private static final double FAR = Double.POSITIVE_INFINITY;

    private static double progress(TimelineThumbGeometry.Metrics frame) {
        return (double) frame.offset / (frame.range - frame.extent);
    }

    private static final class Pipeline {
        final FollowingThumbMotion motion = new FollowingThumbMotion();
        final FollowingThumbPresentation presentation = new FollowingThumbPresentation();

        TimelineThumbGeometry.Metrics step(int count, int y, float consumed, long t) {
            return step(count, y, consumed, t, -1);
        }

        TimelineThumbGeometry.Metrics step(int count, int y, float consumed, long t, int shiftedRow) {
            int first = y / ROW;
            int limit = (y + VIEWPORT + ROW - 1) / ROW;
            var visible = new ArrayList<FollowingThumbMotion.Row>();
            for (int i = first; i < limit; i++)
                visible.add(new FollowingThumbMotion.Row(i, i, ROW * i - y + (i == shiftedRow ? 5 : 0), ROW));
            int toEnd = count * ROW - VIEWPORT - y;
            var change = motion.read(new Object(),
                    new FollowingThumbMotion.Sample(visible, count, 0, VIEWPORT, first, (double) y / ROW), consumed);
            return presentation.measure(new TimelineThumbGeometry.Metrics(count * ROW, VIEWPORT, y),
                    count, first, VIEWPORT, (double) y / (count * ROW - VIEWPORT), y == 0, toEnd == 0,
                    change, first == 0 ? y : FAR, limit == count ? toEnd : FAR, consumed != 0, t);
        }

        double paint(TimelineThumbGeometry.Metrics frame, long t) {
            presentation.onPaint(frame, t);
            return progress(frame);
        }
    }

    @Test public void carriedPoseDoesNotTeleportOnLastPhysicalScrollStep() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        // This packet really arrives near the new measured edge, but its disjoint rows
        // and missing displacement witness do not justify moving the thumb abruptly.
        double prior = p.paint(p.step(140, 26999, 0, 15), 15);
        assertEquals(23400d / 27000, prior, .000002);
        double atEnd = p.paint(p.step(140, 27000, -1, 30), 30);
        assertTrue("one-frame jump: " + prior + " -> " + atEnd, atEnd - prior < .075);
        double toward = p.paint(p.presentation.frame(90), 90);
        assertTrue(toward > atEnd && toward < 1);
        for (long time = 105; time <= 210; time += 15) p.paint(p.presentation.frame(time), time);
        assertEquals(1, progress(p.presentation.frame(210)), 0);
    }

    @Test public void stationarySameEndRelayoutDoesNotSnapToBottom() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        p.paint(p.step(140, 26999, 0, 15), 15);
        p.paint(p.step(140, 27000, -1, 30), 30);
        double prior = p.paint(p.presentation.frame(69), 69);
        assertTrue(prior > .87 && prior < .90);
        var oldEpoch = p.presentation.frame(84);
        var stationary = p.step(140, 27000, 0, 69, 137);
        assertEquals("stationary relayout jumped to the loaded end", prior, progress(stationary), .000002);
        p.presentation.onPaint(oldEpoch, 69);
        assertEquals("pre-reflow frame must be rejected", prior, progress(p.presentation.frame(69)), .000002);
        p.paint(stationary, 69);
        assertTrue(p.presentation.needsAnimationFrame(69));
        for (long time = 84; time <= 249; time += 15) p.paint(p.presentation.frame(time), time);
        assertEquals(1, progress(p.presentation.frame(249)), 0);
    }

    @Test public void changedTailDoesNotKeepOldApproachAtSameCount() {
        var p = approachingEnd();
        assertEquals(1, progress(p.step(140, 27000, 0, 69, 139)), 0);
    }

    @Test public void hiddenUnfinishedEndLeavesOldPoseOnlyForEligibleForwardScroll() {
        for (int variant = 0; variant < 5; variant++) {
            var p = variant == 4 ? new Pipeline() : approachingEnd();
            int y = variant == 4 ? 26999 : 27000;
            if (variant == 4) p.paint(p.step(140, y, 0, 60), 60);
            p.presentation.onPaint(null, false, 140);
            long resume = variant == 1 ? 330 : 1630;
            p.step(220, y, 0, resume - 30);
            p.presentation.onPaint(null, variant == 2, resume - 15);
            int displacement = variant == 3 ? -50 : 50;
            var frame = p.step(220, y + displacement, -displacement, resume);
            double raw = (y + displacement) / 43000d;
            if (variant == 0) assertEquals("hidden old end shadowed new position", raw, progress(frame), .000002);
            else assertTrue("false reopen, variant=" + variant, progress(frame) - raw > .075);
        }
    }

    private static Pipeline approachingEnd() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        p.paint(p.step(140, 26999, 0, 15), 15);
        p.paint(p.step(140, 27000, -1, 30), 30);
        p.paint(p.presentation.frame(69), 69);
        return p;
    }

    @Test public void firstForwardScrollAfterLongHiddenAppendLeavesOldBottom() {
        var p = new Pipeline();
        p.paint(p.step(60, 11000, 0, 0), 0);
        p.presentation.onPaint(null, 550);
        p.step(120, 11000, 0, 2200);
        p.presentation.onPaint(null, 2220);
        double first = p.paint(p.step(120, 11050, -50, 2300), 2300);
        double next = p.paint(p.step(120, 11100, -50, 2315), 2315);
        assertTrue("old bottom still painted: " + first, first < .98);
        assertTrue("forward scroll should move after append: " + first + " -> " + next, next > first);
    }

    @Test public void appendDuringApproachAnchorsOnlyTheLastPaintedInterior() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        p.paint(p.step(140, 26999, 0, 15), 15);
        var unpaintedEdge = p.step(140, 27000, -1, 30);
        double partial = p.paint(p.presentation.frame(75), 75);
        assertTrue(partial < 1);
        var newPage = p.step(220, 27000, 0, 85);
        assertEquals(partial, progress(newPage), .000002);
        p.presentation.onPaint(unpaintedEdge, 90);
        assertEquals(partial, progress(p.presentation.frame(91)), .000002);
        p.paint(newPage, 92);
        assertTrue(p.presentation.needsAnimationFrame(92));
    }

    @Test public void appendBeforeAndAfterFirstApproachPaintKeepsInterior() {
        double[] displayed = new double[2];
        for (int i = 0; i < displayed.length; i++) {
            var p = new Pipeline();
            p.paint(p.step(140, 23400, 0, 0), 0);
            double prior = p.paint(p.step(140, 26999, 0, 15), 15);
            var firstApproach = p.step(140, 27000, -1, 30);
            assertEquals(prior, progress(firstApproach), .000002);
            if (i == 1) p.paint(firstApproach, 30);
            var append = p.step(220, 27000, 0, 31);
            displayed[i] = progress(append);
            assertTrue("interrupted approach must not borrow an unpainted end: " + displayed[i], displayed[i] < .90);
            p.presentation.onPaint(firstApproach, 32);
            assertEquals(displayed[i], progress(p.presentation.frame(32)), .000002);
        }
        // The prepaint cursor may retain the small witnessed 1px displacement that
        // the first approach frame itself intentionally does not draw yet.
        assertEquals(displayed[0], displayed[1], .0001);
    }

    @Test public void interruptedApproachRetainsGenuineQueuedMotionBeforeTheLastStep() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        double painted = p.paint(p.step(140, 26990, 0, 15), 15);
        var beforeEdge = p.step(140, 26999, -9, 23);
        double queued = progress(beforeEdge);
        assertTrue(queued > painted + .02 && queued < .995);
        assertEquals(painted, progress(p.step(140, 27000, -1, 30)), .000002);
        // Append and a further real 10px arrive in the same packet, still before
        // any of the earlier movement is painted. No forced-edge pose may enter it.
        double appended = progress(p.step(220, 27010, -10, 31));
        assertEquals(queued + 11d / 27000, appended, .000003);
    }

    @Test public void reversalBeforeAndAfterFirstApproachPaintDoesNotJump() {
        for (boolean firstPaint : new boolean[]{false, true}) {
            var p = new Pipeline();
            p.paint(p.step(140, 23400, 0, 0), 0);
            double prior = p.paint(p.step(140, 26999, 0, 15), 15);
            var frameOfOldEnd = p.step(140, 27000, -1, 30);
            if (firstPaint) p.paint(frameOfOldEnd, 30);
            var reversal = p.step(140, 26999, 1, 31);
            assertEquals(prior, progress(reversal), .0001);
            p.presentation.onPaint(frameOfOldEnd, 32);
            assertEquals(progress(reversal), progress(p.presentation.frame(33)), .000002);
        }
    }

    @Test public void normalMoveToChangedLoadedEndDoesNotContinueOldApproach() {
        for (boolean firstPaint : new boolean[]{false, true}) {
            var p = new Pipeline();
            p.paint(p.step(140, 23400, 0, 0), 0);
            p.paint(p.step(140, 26999, 0, 15), 15);
            var frameOfOldEnd = p.step(140, 27000, -1, 30);
            if (firstPaint) p.paint(frameOfOldEnd, 30);
            var newEnd = p.step(145, 28000, -1000, 45);
            assertEquals(1, progress(newEnd), 0);
            p.presentation.onPaint(frameOfOldEnd, 46);
            assertEquals(1, progress(p.presentation.frame(47)), 0);
        }
    }

    @Test public void shortStepToChangedLoadedEndCanSelectANewApproach() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        p.paint(p.step(140, 26999, 0, 15), 15);
        p.paint(p.step(140, 27000, -1, 30), 30);
        double partial = p.paint(p.presentation.frame(76), 76);
        var newEnd = p.step(141, 27200, -200, 91);
        assertEquals(partial, progress(newEnd), .000002);
        p.paint(newEnd, 91);
        for (long t = 106; t <= 301; t += 15) p.paint(p.presentation.frame(t), t);
        assertEquals(1, progress(p.presentation.frame(301)), 0);
    }

    @Test public void nextEligiblePaintCanResumeApproachAfterNoDrawAtSameEnd() {
        var p = new Pipeline();
        p.paint(p.step(140, 23400, 0, 0), 0);
        p.paint(p.step(140, 26999, 0, 15), 15);
        p.paint(p.step(140, 27000, -1, 30), 30);
        double partial = p.paint(p.presentation.frame(60), 60);
        p.presentation.onPaint(null, false, 260);
        assertFalse(p.presentation.needsAnimationFrame(2000));
        // Presentation only: model the first eligible draw after Android wakes the
        // same blocked loaded end. This does not drive or assert the native wake.
        var resumed = p.presentation.frame(2010);
        assertEquals(partial, progress(resumed), 0);
        p.paint(resumed, 2010);
        assertTrue(p.presentation.needsAnimationFrame(2010));
        for (long t = 2025; t <= 2235; t += 15) p.paint(p.presentation.frame(t), t);
        assertEquals(1, progress(p.presentation.frame(2235)), 0);
    }

    @Test public void ordinaryLoadedEndStillPinsImmediately() {
        var p = new Pipeline();
        p.paint(p.step(60, 10999, 0, 0), 0);
        assertEquals(1, progress(p.step(60, 11000, -1, 15)), 0);
    }

    @Test public void partialDrawOrShortGapDoesNotAuthorizeAnInvisibleReopen() {
        for (boolean partial : new boolean[]{false, true}) {
            var p = new Pipeline();
            p.paint(p.step(60, 11000, 0, 0), 0);
            p.presentation.onPaint(null, 550);
            p.step(120, 11000, 0, 900);
            double stationary = progress(p.step(120, 11000, 0, 930));
            assertTrue(stationary > .99999);
            assertFalse(p.presentation.needsAnimationFrame(930));
            if (partial) p.presentation.onPaint(null, true, 950);
            assertTrue(progress(p.step(120, 11050, -50, partial ? 2400 : 1050)) > .99999);
        }
    }

    @Test public void hiddenReverseStillMovesAwayFromOldBottomInsteadOfJumpingToRaw() {
        var p = new Pipeline();
        p.paint(p.step(60, 11000, 0, 0), 0);
        p.presentation.onPaint(null, 550);
        p.step(120, 11000, 0, 2200);
        assertEquals(1 - (50d / 11000), progress(p.step(120, 10950, 50, 2300)), .000002);
    }

}

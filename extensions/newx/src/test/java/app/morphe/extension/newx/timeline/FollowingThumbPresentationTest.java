package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class FollowingThumbPresentationTest {
    private static TimelineThumbGeometry.Metrics raw(int range, int extent, int offset) {
        return new TimelineThumbGeometry.Metrics(range, extent, offset);
    }

    private static double travel(TimelineThumbGeometry.Metrics m) {
        return (double) m.offset / (m.range - m.extent);
    }

    @Test public void mixedHeightOrdinaryScrollHasNoBackstepsOrJumpAtVisibilityChange() {
        int[] sizes = {100, 95, 900, 120, 260, 1400, 98, 100, 710, 180, 500, 130, 900, 110, 350};
        int[] starts = new int[sizes.length + 1];
        for (int n = 0; n < sizes.length; n++) starts[n + 1] = starts[n] + sizes[n];
        int viewport = 600, lastY = starts[sizes.length] - viewport;
        double prior = 0, priorLegacy = 0;
        int legacyBacksteps = 0;
        double[] forward = new double[lastY + 1];
        for (int y = 0; y <= lastY; y++) {
            int first = rowAt(starts, y), last = rowAt(starts, y + viewport - 1);
            forward[y] = TimelineThumbGeometry.loadedProgress(sizes.length, first, starts[first], sizes[first],
                    last, starts[last], sizes[last], y, y + viewport);
            assertTrue(forward[y] >= prior);
            assertTrue(forward[y] - prior < .005);
            prior = forward[y];
            var old = TimelineThumbGeometry.recyclerMetrics(sizes.length, first, last, starts[first],
                    starts[last + 1], y, y + viewport);
            if (old != null) {
                double legacy = (double) old.offset / (old.range - old.extent);
                if (legacy < priorLegacy - .00001) legacyBacksteps++;
                priorLegacy = legacy;
            }
        }
        assertTrue(legacyBacksteps > 0); // regression fixture actually exercises the old jitter
        assertEquals(0, forward[0], 0);
        assertEquals(1, forward[lastY], 0);
        for (int y = lastY; y >= 0; y--) {
            int first = rowAt(starts, y), last = rowAt(starts, y + viewport - 1);
            assertEquals(forward[y], TimelineThumbGeometry.loadedProgress(sizes.length, first,
                    starts[first], sizes[first], last, starts[last], sizes[last], y, y + viewport), 0);
        }
    }

    private static int rowAt(int[] starts, int y) {
        int i = 0;
        while (starts[i + 1] <= y) i++;
        return i;
    }

    @Test public void initialOrUnchangedLeadingAnchorCannotWake() {
        assertFalse(TimelineThumbGeometry.leadingRowMoved(-1, 0, 11, -42));
        assertFalse(TimelineThumbGeometry.leadingRowMoved(11, -42, 11, -42)); // count growth
        assertFalse(TimelineThumbGeometry.leadingRowMoved(11, -42, 11, -42)); // next draw
        assertTrue(TimelineThumbGeometry.leadingRowMoved(11, -42, 11, -43));
        assertTrue(TimelineThumbGeometry.leadingRowMoved(11, -43, 12, -3));
        assertTrue(TimelineThumbGeometry.leadingRowMoved(12, -3, 11, -43));
    }

    @Test public void observedMidFeedReversalDoesNotRescalePositionWithHeader() {
        var sameRows = raw(1000000, 1, 300000);
        int hidden = screenThumbTop(sameRows, 28, 28, 721, 28, 721, 5);
        int shown = screenThumbTop(sameRows, 28, 95, 721, 95, 721, 5);
        assertEquals(233, hidden);
        assertEquals(hidden, shown);
        // The old child may record an intersecting draw before its new bounds are laid out.
        assertEquals(hidden, screenThumbTop(sameRows, 28, 95, 721, 28, 721, 5));
        assertEquals(hidden, screenThumbTop(sameRows, 28, 28, 721, 95, 721, 5));
    }

    @Test public void stableScreenMappingKeepsTopAttachedAndBottomExactlyPinned() {
        assertEquals(28, screenThumbTop(raw(1000000, 1, 0), 28, 28, 721, 28, 721, 5));
        assertEquals(95, screenThumbTop(raw(1000000, 1, 0), 28, 95, 721, 95, 721, 5));
        int early = screenThumbTop(raw(1000000, 1, 35000), 28, 95, 721, 95, 721, 5);
        assertTrue(early > 95); // no dead zone alongside an open header
        assertEquals(711, screenThumbTop(raw(1000000, 1, 999999), 28, 95, 721, 95, 721, 5));
        assertEquals(711, screenThumbTop(raw(1000000, 1, 999999), 28, 28, 721, 28, 721, 5));
        var interior = TimelineThumbGeometry.stableTrackPose(raw(1000000, 1, 999998),
                28, 95, 95, 721, 95, 721, 5);
        assertTrue(interior.offset < interior.range - interior.extent);
    }

    private static int screenThumbTop(TimelineThumbGeometry.Metrics m, int stableTop, int liveTop,
            int liveBottom, int viewTop, int viewBottom, int thickness) {
        int height = viewBottom - viewTop;
        var nativePose = TimelineThumbGeometry.stableTrackPose(m, stableTop, liveTop, liveTop, liveBottom,
                viewTop, viewBottom, thickness);
        int length = nativeLength(nativePose, height, thickness);
        return viewTop + Math.round((float) (height - length) * nativePose.offset / (nativePose.range - nativePose.extent));
    }
    @Test public void proportionalThumbHasIdenticalScreenBoundsThroughHeaderRelayout() {
        var logical = raw(1000000, 250000, 375000); // half travel, large proportional thumb
        var hidden = TimelineThumbGeometry.stableTrackPose(logical, 28, 28, 28, 721, 28, 721, 5);
        var shown = TimelineThumbGeometry.stableTrackPose(logical, 28, 95, 95, 721, 95, 721, 5);
        assertEquals(173, nativeLength(hidden, 693, 5));
        assertEquals(173, nativeLength(shown, 626, 5));
        assertEquals(288, screenThumbTop(logical, 28, 28, 721, 28, 721, 5));
        assertEquals(288, screenThumbTop(logical, 28, 95, 721, 95, 721, 5));
        assertEquals(288, screenThumbTop(logical, 28, 95, 721, 28, 721, 5));
        assertEquals(95, screenThumbTop(raw(1000000, 250000, 0), 28, 95, 721, 95, 721, 5));
        assertEquals(548, screenThumbTop(raw(1000000, 250000, 750000), 28, 95, 721, 95, 721, 5));
    }

    @Test public void chromeGuardHoldsBriefReversalThenReleasesWithoutEnteringLiveClip() {
        var h = new FollowingThumbHeader();
        h.update(114, 0);
        h.update(33, 40);
        assertEquals(114, h.position(175));
        h.update(114, 180);
        assertEquals(114, h.position(185));
        h.update(33, 200);
        assertEquals(114, h.position(360));
        assertTrue(h.position(460) < 114);
        assertTrue(h.position(460) > 33);
        var m = raw(1000000, 1, 0);
        var pose = TimelineThumbGeometry.stableTrackPose(m, 33, 33, h.position(460), 873, 33, 873, 6);
        assertEquals(h.position(460), 33 + Math.round(828f * pose.offset / (pose.range - pose.extent)));
        h.update(114, 461);
        assertEquals(114, h.position(461));
        assertFalse(h.animating(461));
        h.update(33, 462);
        assertEquals(33, h.position(882));
    }

    private static final FollowingThumbMotion.Change STILL = new FollowingThumbMotion.Change(true, 0);
    private static final double FAR = Double.POSITIVE_INFINITY;
    private static TimelineThumbGeometry.Metrics observe(FollowingThumbPresentation p, int count, int first,
            double target, boolean end, double move, double toTop, double toEnd, long at) {
        return p.measure(raw(200 * count, 1000, (int) (target * (200 * count - 1000))), count,
                first, 1000, target, toTop == 0, end,
                move == 0 ? STILL : new FollowingThumbMotion.Change(true, move), toTop, toEnd, false, at);
    }
    private static void paint(FollowingThumbPresentation p, long at) { p.onPaint(p.frame(at), at); }
    private static FollowingThumbPresentation bottom() {
        var p = new FollowingThumbPresentation();
        p.onPaint(observe(p, 60, 55, 1, true, 0, FAR, 0, 0), 0);
        return p;
    }
    private static void paintUntil(FollowingThumbPresentation p, int start, int end) {
        for (int t = start; t <= end; t += 15) paint(p, t);
    }

    @Test public void motionWinsAcrossTimeAndAfterSaturationWithChangingExtent() {
        var p = bottom();
        var control = bottom();
        for (var candidate : new FollowingThumbPresentation[]{p, control}) {
            var append = observe(candidate, 240, 55, .25, false, 0, FAR, FAR, 1);
            assertEquals(.999999, travel(append), .000002);
            assertEquals(83333, append.extent);
            paintUntil(candidate, 1, 451);
        }
        var prior = p.frame(451);
        var forward = observe(p, 240, 55, .251, false, 11, FAR, FAR, 467);
        assertEquals(.001, travel(forward) - travel(prior), .000003);
        assertEquals(prior.extent, forward.extent);
        assertTrue(travel(forward) > travel(control.frame(467)));
        p.onPaint(forward, 467);
        var reverse = observe(p, 240, 55, .249, false, -22, FAR, FAR, 484);
        assertEquals(-.002, travel(reverse) - travel(forward), .000003);
        assertEquals(forward.extent, reverse.extent);
        var saturated = observe(p, 240, 100, .5, false, 12000, FAR, FAR, 515);
        assertEquals(1, travel(saturated), .000003);
        var away = observe(p, 240, 99, .49, false, -110, FAR, FAR, 529);
        assertEquals(.99, travel(away), .000003);
        p.onPaint(away, 529);
        paintUntil(p, 544, 1654);
        assertEquals(.49, travel(p.frame(1654)), .000003);
    }

    @Test public void splitAndBatchedMovementBeforeAppendMatchBeforePaintAndMidSettle() {
        for (boolean paintAppend : new boolean[]{false, true}) {
            var split = bottom();
            var batch = bottom();
            for (var p : new FollowingThumbPresentation[]{split, batch}) {
                observe(p, 225, 55, .25, false, 0, FAR, FAR, 5);
                if (paintAppend) paintUntil(p, 5, 305);
                observe(p, 225, 44, .20, false, -2200, FAR, FAR, 315);
            }
            observe(split, 225, 55, .25, false, 2200, FAR, FAR, 330);
            var divided = observe(split, 445, 55, .125, false, 0, FAR, FAR, 330);
            var coalesced = observe(batch, 445, 55, .125, false, 2200, FAR, FAR, 330);
            assertEquals(travel(divided), travel(coalesced), .000002);
            assertEquals(divided.extent, coalesced.extent);
            assertTrue(travel(coalesced) > .65);
        }
    }

    @Test public void fadedAppendCannotSpendEitherClockAndPreservesHardEndWitness() {
        var p = bottom();
        p.onPaint(null, 10);
        var first = observe(p, 240, 55, .25, false, 0, FAR, FAR, 20);
        p.onPaint(null, 30);
        var second = observe(p, 480, 55, .125, false, 0, FAR, FAR, 40);
        assertEquals(travel(first), travel(second), 0);
        assertEquals(first.extent, second.extent);
        p.onPaint(first, 50); // Stale callback cannot spend either clock.
        assertFalse(p.needsAnimationFrame(60));
        var wake = p.frame(2020); // Pose used by the existing displacement-free wake path.
        assertEquals(travel(second), travel(wake), 0);
        assertEquals(second.extent, wake.extent);
        var moveWithAppend = observe(p, 600, 50, .08, false, -1100, FAR, FAR, 2030);
        assertEquals(.9, travel(moveWithAppend), .000003);
        assertEquals(second.extent, moveWithAppend.extent);
        p.onPaint(moveWithAppend, 2030);
        paintUntil(p, 2045, 3220);
        assertEquals(.08, travel(p.frame(3220)), .000003);

        p = bottom();
        var oldEnd = p.frame(0);
        observe(p, 240, 235, 1, true, 0, FAR, 0, 10);
        p.onPaint(oldEnd, 11);
        var newAppend = observe(p, 480, 235, .5, false, 0, FAR, FAR, 20);
        assertEquals(.5, travel(newAppend), .000003);
    }

    @Test public void pinBothTrueEdgesWithoutEndingLengthBridgeOrSnappingAtCompactThreshold() {
        var p = bottom();
        observe(p, 120, 55, .5, false, 0, FAR, FAR, 1);
        paintUntil(p, 1, 150);
        var pre = observe(p, 120, 113, .995, false, 11000, FAR, 1, 160);
        p.onPaint(pre, 160);
        var end = observe(p, 120, 113, 1, true, 1, FAR, 0, 176);
        assertEquals(pre.extent, end.extent);
        assertEquals(1, travel(end), 0);
        assertEquals(screenThumbTop(pre, 0, 0, 1000, 0, 1000, 6),
                screenThumbTop(end, 0, 0, 1000, 0, 1000, 6), 1);
        p.onPaint(end, 176);
        paintUntil(p, 191, 496);
        assertTrue(p.frame(496).extent < end.extent);
        assertEquals(1, travel(p.frame(496)), 0);

        p = new FollowingThumbPresentation();
        p.onPaint(observe(p, 40, 2, .05, false, 0, FAR, FAR, 0), 0);
        observe(p, 80, 2, .025, false, 0, FAR, FAR, 1);
        paintUntil(p, 1, 91);
        var two = p.frame(91);
        var one = observe(p, 80, 1, .012, false, -100, FAR, FAR, 100);
        assertEquals(two.extent, one.extent);
        p.onPaint(one, 100);
        var topAlmost = observe(p, 80, 0, .00005, false, -99, 1, FAR, 119);
        p.onPaint(topAlmost, 119);
        var top = observe(p, 80, 0, 0, false, -1, 0, FAR, 135);
        assertEquals(topAlmost.extent, top.extent);
        assertEquals(0, travel(top), 0);
        assertEquals(screenThumbTop(topAlmost, 0, 0, 1000, 0, 1000, 6), 0, 1);
        p.onPaint(top, 135);
        paintUntil(p, 150, 690);
        assertEquals(1, p.frame(690).extent);
        assertEquals(0, travel(p.frame(690)), 0);
    }

    @Test public void continuityBreakDropsPendingPoseAndResetsFromFreshMeasurement() {
        var p = bottom();
        p.onPaint(null, 10);
        var old = observe(p, 240, 55, .25, false, 0, FAR, FAR, 20);
        var fresh = p.measure(raw(8000, 1000, 2100), 40, 14, 1000, .3, false, false,
                new FollowingThumbMotion.Change(false, 0), FAR, FAR, false, 30);
        assertEquals(travel(old), travel(fresh), .000003);
        assertEquals(old.extent, fresh.extent);
        p.onPaint(old, 40);
        assertFalse(p.needsAnimationFrame(50));
        assertEquals(travel(fresh), travel(p.frame(60)), .000003);
        paintUntil(p, 60, 1110);
        assertEquals(.3, travel(p.frame(1110)), .000003);
    }

    @Test public void sparseSamplesDoNotSpendIdleCorrectionDuringNativeMotionOrShortLulls() {
        for (boolean nativeActive : new boolean[]{false, true}) {
            var p = bottom();
            p.onPaint(observe(p,240,55,.25,false,0,FAR,FAR,1),1);
            var move = new FollowingThumbMotion.Change(true,-2200);
            var released = p.measure(raw(48000,1000,9000),240,44,1000,.20,false,false,move,FAR,FAR,nativeActive,20);
            p.onPaint(released,20);
            double previous = travel(released);
            for (int t=215; t<=800; t+=195) {
                paintUntil(p,t-180,t-15);
                var step = p.measure(raw(48000,1000,9000),240,44,1000,.20,false,false,
                        new FollowingThumbMotion.Change(true,110),FAR,FAR,nativeActive,t);
                assertEquals(.01, travel(step)-previous, .000003);
                p.onPaint(step,t);
                previous=travel(step);
            }
            if (nativeActive) {
                paintUntil(p,815,1215);
                assertEquals(previous, travel(p.frame(1215)), .000003);
                p.observeScrollActive(false);
            }
            paintUntil(p,1230,2400);
            assertEquals(.20, travel(p.frame(2400)), .000003);
        }
    }

    @Test public void endCertificationRequiresLiveClipAndActuallyLaidOutChild() {
        assertFalse(TimelineThumbGeometry.paintMatchesTrack(2,1,0,1000,0,800,788,800,true));
        assertFalse(TimelineThumbGeometry.paintMatchesTrack(2,2,0,1000,0,800,788,800,true));
        assertFalse(TimelineThumbGeometry.paintMatchesTrack(2,2,0,1000,0,1000,788,800,true));
        assertTrue(TimelineThumbGeometry.paintMatchesTrack(2,2,0,1000,0,1000,988,1000,true));
        assertFalse(TimelineThumbGeometry.paintMatchesTrack(2,2,24,1000,24,1000,-1,20,false));
        for (boolean valid: new boolean[]{false,true}) {
            var p=bottom();
            var current=observe(p,80,75,1,true,0,FAR,0,10);
            p.onPaint(valid ? current : null,20);
            var next=observe(p,160,75,.50,false,0,FAR,FAR,30);
            assertEquals(valid ? 1 : .50,travel(next),.000003);
        }
    }

    private static final class FixturePipeline {
        final FollowingThumbMotion motion = new FollowingThumbMotion();
        final FollowingThumbPresentation p = new FollowingThumbPresentation();
        FollowingThumbMotion.Change observed;

        TimelineThumbGeometry.Metrics nativeMeasure(int count, int y, float consumed, boolean end, long t) {
            int first=y/200;
            var visible=new java.util.ArrayList<FollowingThumbMotion.Row>();
            for (int i=first; i<first+5; i++) visible.add(new FollowingThumbMotion.Row("row-"+i,i,200*i-y,200));
            var measure = new FollowingThumbMotion.Sample(visible,count,0,1000,first,y/200d);
            observed = motion.read(new Object(),measure,consumed);
            int range=200*count;
            return p.measure(raw(range,1000,y),count,first,1000,(double)y/(range-1000),false,end,observed,
                    FAR,end?0:FAR,false,t);
        }
    }

    @Test public void actualMotionPipelineRetainsHandoffThroughDisjointMovementAndBurstGrowth() {
        var split=new FixturePipeline();
        var batch=new FixturePipeline();
        var uncertain=new FixturePipeline();
        TimelineThumbGeometry.Metrics prior=null;
        for (var f : new FixturePipeline[]{split,batch,uncertain}) {
            f.p.onPaint(f.nativeMeasure(60,11000,0,true,0),0);
            f.nativeMeasure(225,11000,0,false,10);
            prior=f.nativeMeasure(225,8800,2200,false,20);
            assertTrue(f.observed.wake());
            assertTrue(f.observed.continuous());
            assertEquals(.8,travel(prior),.000003);
        }
        split.nativeMeasure(225,11000,-2200,false,30);
        var divided=split.nativeMeasure(445,11000,0,false,30);
        var coalesced=batch.nativeMeasure(445,11000,-2200,false,30);
        assertTrue(batch.observed.wake());
        assertTrue(batch.observed.continuous());
        assertEquals(travel(divided),travel(coalesced),.000003);
        assertEquals(1,travel(coalesced),.000003);
        assertEquals(divided.extent,coalesced.extent);
        var handoff=uncertain.nativeMeasure(445,11000,-1300,false,30);
        assertTrue(uncertain.observed.wake());
        assertFalse(uncertain.observed.continuous());
        assertEquals(travel(prior),travel(handoff),.000003);
        assertEquals(prior.extent,handoff.extent);
        uncertain.p.onPaint(handoff,30);
        paintUntil(uncertain.p,45,1335);
        assertEquals(11000d/88000,travel(uncertain.p.frame(1335)),.000003);
    }

    @Test public void witnessedForwardMotionSurvivesUnpaintedEndThenGrowth() {
        for (boolean faded: new boolean[]{false,true}) {
            var f = new FixturePipeline();
            var actual = f.nativeMeasure(61,11000,0,false,0);
            f.p.onPaint(actual,0);
            var endIntent = f.nativeMeasure(61,11200,-200,true,20);
            assertEquals(1,travel(endIntent),0);
            assertTrue(f.observed.wake());
            if (faded) f.p.onPaint(null,21);
            // No eligible paint of endIntent: only the earlier interior and its native
            // movement are facts. The first new count must not go backwards.
            var grown = f.nativeMeasure(65,11300,-100,false,40);
            assertTrue(f.observed.continuous());
            assertEquals(100,f.observed.pixels(),0);
            assertTrue(f.observed.wake());
            assertTrue(travel(grown) >= travel(actual));
            assertEquals(1, travel(grown),.000003);
            assertEquals(actual.extent,grown.extent);
            f.p.onPaint(endIntent,41); // Stale hard-end paint cannot certify count 65.
            assertEquals(travel(grown),travel(f.p.frame(42)),0);
        }
    }

    @Test public void pendingCursorDoesNotNeedAStaleHardEndCertificate() {
        for (boolean faded: new boolean[]{false,true}) {
            for (boolean continuityBreak: new boolean[]{false,true}) {
                var f = new FixturePipeline();
                var actual = f.nativeMeasure(60,11000,0,true,0);
                f.p.onPaint(actual,0);
                f.nativeMeasure(61,11000,0,false,10);
                var requestedEnd = f.nativeMeasure(61,11200,-200,true,20);
                assertEquals(1,travel(requestedEnd),0);
                assertTrue(f.observed.continuous());
                if (faded) f.p.onPaint(null,21);
                TimelineThumbGeometry.Metrics grown;
                if (!continuityBreak) {
                    grown = f.nativeMeasure(65,11300,-100,false,40);
                    assertTrue(f.observed.continuous());
                    assertEquals(100,f.observed.pixels(),0);
                    assertEquals(1,travel(grown),.000003);
                    assertEquals(actual.extent,grown.extent);
                } else {
                    grown = f.p.measure(raw(13000,1000,6000),65,30,1000,.5,false,false,
                            new FollowingThumbMotion.Change(false,0),FAR,FAR,false,40);
                    // A continuity break can start from a clip-safe frame, but no longer
                    // owns the former motion scale or certifies the requested 61-row end.
                    f.p.onPaint(grown,40);
                    paintUntil(f.p,55,1210);
                    assertEquals(.5,travel(f.p.frame(1210)),.000003);
                }
                if (!continuityBreak) {
                    f.p.onPaint(requestedEnd,41);
                    assertEquals(travel(grown),travel(f.p.frame(42)),0);
                    assertEquals(grown.extent,f.p.frame(42).extent);
                }
            }
        }
    }

    @Test public void unpaintedBreakAtHardEndCannotPinNextAppend() {
        for (boolean fade : new boolean[]{false, true}) {
            var f = new FixturePipeline();
            var prior = f.nativeMeasure(60, 10000, 0, false, 0);
            f.p.onPaint(prior, 0);
            assertEquals(834, screenThumbTop(prior, 0, 0, 1000, 0, 1000, 6));
            var preview = f.nativeMeasure(61, 11200, -1100, true, 20);
            assertFalse(f.observed.continuous());
            assertEquals(917, screenThumbTop(preview, 0, 0, 1000, 0, 1000, 6));
            if (fade) f.p.onPaint(null, 21);
            var grown = f.nativeMeasure(65, 11200, 0, false, 40);
            assertFalse(f.observed.wake());
            assertEquals(861, screenThumbTop(grown, 0, 0, 1000, 0, 1000, 6));
        }
    }

    @Test public void disjointGrowthUsesOnlyAnEligiblePaintOrCorroboratedCursor() {
        for (boolean accepted : new boolean[]{false, true}) {
            for (boolean end : new boolean[]{false, true}) {
                for (int paintMode = 0; paintMode < 3; paintMode++) {
                    for (boolean movedOnGrowth : new boolean[]{false, true}) {
                        String cell = "accepted=" + accepted + " end=" + end + " paint=" + paintMode
                                + " movedOnGrowth=" + movedOnGrowth;
                        var f = new FixturePipeline();
                        int previousY = 10000, nextY = end ? 11200 : 11000;
                        var prior = f.nativeMeasure(60, previousY, 0, false, 0);
                        f.p.onPaint(prior, 0);
                        double exactMovement = nextY - previousY;
                        var preview = f.nativeMeasure(61, nextY,
                                (float) -(accepted ? exactMovement : exactMovement + 50), end, 20);
                        assertEquals(cell, accepted, f.observed.continuous());
                        assertTrue(cell, f.observed.wake());
                        if (end) assertEquals(cell, 1, travel(preview), 0);
                        if (paintMode == 1) f.p.onPaint(preview, 21);
                        if (paintMode == 2) f.p.onPaint(null, 21);
                        var duplicate = f.nativeMeasure(61, nextY, 0, end, 22);
                        assertEquals(cell, travel(preview), travel(duplicate), .000003);
                        assertEquals(cell, preview.extent, duplicate.extent);
                        int extra = movedOnGrowth ? -100 : 0;
                        var grown = f.nativeMeasure(65, nextY + extra, -extra, false, 40);
                        assertTrue(cell, f.observed.continuous());
                        assertEquals(cell, extra, f.observed.pixels(), 0);
                        assertEquals(cell, movedOnGrowth, f.observed.wake());
                        if (!accepted && paintMode != 1) {
                            assertEquals(cell, (nextY + extra) / 12000d, travel(grown), .000003);
                            assertEquals(cell, 76923, grown.extent);
                            if (end && extra == 0) assertEquals(cell, 861,
                                    screenThumbTop(grown, 0, 0, 1000, 0, 1000, 6));
                        } else {
                            double expectedStart = paintMode == 1 ? travel(preview)
                                    : Math.min(1, travel(prior) + exactMovement / 11000d);
                            assertEquals(cell, expectedStart + extra / (accepted ? 11000d : 11200d), travel(grown), .000003);
                            assertEquals(cell, prior.extent, grown.extent);
                        }
                        f.p.onPaint(preview, 41); // The stale old count cannot certify this frame.
                        assertEquals(cell, travel(grown), travel(f.p.frame(42)), .000003);
                    }
                }
            }
        }
    }

    @Test public void interruptionRetiresUnpaintedPreviewAndAnyLateCallback() {
        for (boolean reset : new boolean[]{false, true}) {
            for (boolean fade : new boolean[]{false, true}) {
                var f = new FixturePipeline();
                f.p.onPaint(f.nativeMeasure(60, 10000, 0, false, 0), 0);
                var preview = f.nativeMeasure(61, 11200, -1100, true, 20);
                assertFalse(f.observed.continuous());
                assertEquals(1, travel(preview), 0);
                if (fade) f.p.onPaint(null, 21);
                if (reset) f.p.reset(); else f.p.interrupt();
                f.p.onPaint(preview, 23);
                var grown = f.nativeMeasure(65, 11200, 0, false, 40);
                assertEquals(11200d / 12000, travel(grown), .000003);
                assertEquals(76923, grown.extent);
            }
        }
    }

    private static int nativeLength(TimelineThumbGeometry.Metrics pose, int height, int thickness) {
        return Math.max(2 * thickness, Math.round((float) height * pose.extent / pose.range));
    }
}

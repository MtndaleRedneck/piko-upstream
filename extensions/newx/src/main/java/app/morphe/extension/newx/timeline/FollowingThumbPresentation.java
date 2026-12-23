package app.morphe.extension.newx.timeline;

/** Native scrollbar presentation only; list geometry and scroll consumption are read-only. */
final class FollowingThumbPresentation {
    private static final int UNITS = 1_000_000;
    private static final int QUIET_MS = 235, MAX_GAP_MS = 64;
    private static final int MIN_SETTLE_MS = 180, MAX_SETTLE_MS = 950;
    private static final int END_APPROACH_MS = 150, HIDDEN_REOPEN_MS = 1000;
    private static final double LARGE_END_STEP = .075;

    private static final class Easing {
        double from, to;
        int age, duration;
        void set(double start, double end) {
            from = start; to = end; age = 0;
            duration = from == to ? 0 : Math.min(MAX_SETTLE_MS,
                    MIN_SETTLE_MS + (int) Math.round(960 * Math.abs(from - to)));
        }
        double at(int ms) {
            if (ms >= duration) return to;
            double t = (double) ms / duration;
            return from + (to - from) * t * t * (3 - 2 * t);
        }
        int next(int dt) { return Math.min(duration, age + dt); }
        boolean running() { return age < duration; }
    }

    private final Easing position = new Easing(), length = new Easing(), endApproach = new Easing();
    private int rows, largestShape, epoch, paintedCount;
    private double pixelsPerRow, motionScale;
    private boolean compactOrigin, hardTop, hardEnd, carrying, cursorWitness;
    private long quietAfter, lastPaintAt, approachStartAt, noDrawSince = -1;
    private boolean nativeScrollActive, approachingEnd;
    private boolean visiblyPainting, paintedAtLoadedEnd, awaitingNewEndPaint, waitingPositionPaint, waitingLengthPaint;
    private TimelineThumbGeometry.Metrics painted;
    private double pendingPose, pendingLength;

    TimelineThumbGeometry.Metrics measure(TimelineThumbGeometry.Metrics raw, int count, int first,
                                          int viewport, double progress, boolean atTop, boolean atEnd,
                                          FollowingThumbMotion.Change motion, double toTop, double toEnd, boolean scrolling, long now) {
        boolean same = motion.continuous() && rows > 0;
        // A continuity break may end our row-scale ownership without invalidating the
        // already visible thumb. Use it only as a new, clip-constrained visual handoff.
        boolean witnessedCursor = cursorWitness;
        boolean hasVisibleAnchor = painted != null || witnessedCursor;
        double oldPose = witnessedCursor ? pendingPose : painted == null ? 0 : fraction(painted);
        double oldLength = witnessedCursor ? pendingLength : painted == null ? 0 : (double) painted.extent / UNITS;
        boolean freshHandoff = rows > 0 && !same && hasVisibleAnchor;
        boolean grew = same && count > rows;
        boolean moved = same && motion.pixels() != 0;
        boolean newTop = atTop, newEnd = atEnd && !atTop;
        boolean keepApproach = approachingEnd && endApproach.running()
                && hardEnd && newEnd && rows == count
                && motion.stationarySameTail();
        if (!same) {
            // Reset row-scale continuity and invalidate old frames even when the
            // already-running visual approach still has the same witnessed tail.
            interrupt(keepApproach);
            largestShape = 0;
            pixelsPerRow = (double) raw.range / count;
        }
        observeScrollActive(scrolling);
        if (first <= 1) compactOrigin = true;
        largestShape = Math.max(largestShape, count);
        double targetLength = compactOrigin ? 1d / UNITS : Math.max(1d / UNITS,
                Math.min(.98, viewport / (pixelsPerRow * largestShape)));
        double targetPose = newTop ? 0 : newEnd ? 1 : clamp(progress);
        // A recent interior paint can be far behind a newly confirmed native end after
        // a remeasurement. Approach a large gap on the existing drawable, but never
        // wake for it or certify the end before an eligible paint actually reaches it.
        if (!keepApproach && (!newEnd || !hardEnd || rows != count)) {
            // A different loaded end cannot inherit the previous approach. It can
            // select its own only from a fresh, eligible paint and short real step.
            approachingEnd = false;
            if (newEnd && moved && motion.pixels() > 0 && motion.pixels() <= viewport / 4d
                    && visiblyPainting && painted != null
                    && now - lastPaintAt <= MAX_GAP_MS && 1 - fraction(painted) > LARGE_END_STEP) {
                double from = fraction(painted);
                endApproach.set(from, 1);
                endApproach.duration = END_APPROACH_MS + (int) Math.round(100 * (1 - from));
                approachStartAt = now;
                approachingEnd = true;
            }
        }
        // Use a last visible frame only once. Until a new frame paints, accumulate motion
        // against the preceding pending pose; never add the same native delta twice.
        double startPose = witnessedCursor || painted == null ? pendingPose : fraction(painted);
        double startLength = witnessedCursor || painted == null ? pendingLength : (double) painted.extent / UNITS;
        // An unpainted new end cannot borrow a hard-end stamp from a prior count.
        // It is not a reason to erase a real interior paint or motion cursor.
        boolean validPaint = painted != null && (!grew || !awaitingNewEndPaint
                || paintedCount == rows || painted.offset < painted.range - painted.extent);
        boolean canAnchor = same && (validPaint || witnessedCursor);
        // Long-hidden paging waits need no visible bridge from the obsolete end. Only
        // fresh, corroborated forward motion may expose the new interior pose. A partial
        // draw or a count-only/stationary packet cannot take this path or wake Android.
        boolean reopenPastOldEnd = !newTop && !newEnd && moved && motion.pixels() > 0
                && noDrawSince >= 0 && now - noDrawSince >= HIDDEN_REOPEN_MS
                && painted != null && paintedCount < count && paintedAtLoadedEnd
                && targetPose < 1 - LARGE_END_STEP;
        if (reopenPastOldEnd) {
            interrupt();
            observeScrollActive(scrolling);
            pendingPose = targetPose;
            pendingLength = targetLength;
            position.set(targetPose, targetPose);
            length.set(targetLength, targetLength);
        } else if (freshHandoff) {
            // The old epoch provides a first-frame visual bridge, not a cursor for the
            // new epoch. In particular, a forced edge pin must not seed pendingPose.
            position.set(newTop || newEnd ? targetPose : oldPose, targetPose);
            length.set(oldLength, targetLength);
            motionScale = Math.max(viewport, pixelsPerRow * count - viewport);
            carrying = waitingPositionPaint = waitingLengthPaint = true;
            if (motion.wake()) quietAfter = now + QUIET_MS;
        } else if (!canAnchor) {
            // A duplicate stationary read may keep the same first-frame bridge. A new
            // geometry or consumed step must not take its start from an unpainted bridge.
            boolean samePreview = same && !grew && !moved && carrying && painted == null
                    && hardTop == newTop && hardEnd == newEnd
                    && position.to == targetPose && length.to == targetLength;
            if (!samePreview) {
                if (position.from != targetPose || position.to != targetPose
                        || length.from != targetLength || length.to != targetLength) epoch++;
                pendingPose = targetPose;
                pendingLength = targetLength;
                position.set(targetPose, targetPose);
                length.set(targetLength, targetLength);
                painted = null;
                carrying = waitingPositionPaint = waitingLengthPaint = cursorWitness = false;
            }
        } else {
            if (!carrying && grew) {
                // One physical scale for the whole append/motion sequence, including a
                // previously non-scrolling first page. Count changes cannot change this scale.
                motionScale = Math.max(viewport, pixelsPerRow * rows - viewport);
                carrying = true;
            }
            if (moved && carrying) {
                double delta = motion.pixels() / motionScale;
                double next = clamp(startPose + delta);
                // The motion wins on this frame. Approach the true edge without a hidden
                // overflow debt or dropping the full carry on the final content pixel.
                double pixels = Math.abs(motion.pixels());
                if (delta < 0 && toTop < viewport / 2d) {
                    next = Math.min(next, startPose * toTop / (toTop + pixels));
                } else if (delta > 0 && toEnd < viewport / 2d && !approachingEnd) {
                    // If presentation is still visibly approaching a newly measured end,
                    // keep the real consumed step in the cursor, not a synthetic pin.
                    // A page may arrive before the first eligible paint of that approach.
                    next = Math.max(next, 1 - (1 - startPose) * toEnd / (toEnd + pixels));
                }
                pendingPose = next;
                pendingLength = startLength;
                cursorWitness = true;
                quietAfter = now + QUIET_MS;
                position.set(next, targetPose);
                waitingPositionPaint = true;
                epoch++;
            } else if (grew || (carrying && !moved && position.to != targetPose && !position.running())) {
                pendingPose = startPose;
                position.set(startPose, targetPose);
                waitingPositionPaint = true;
                epoch++;
            } else if (!carrying) {
                if (moved) {
                    // Keep applied, corroborated motion separate from the immediate edge
                    // draw: another count can arrive before that forced edge ever paints.
                    double scale = Math.max(viewport, pixelsPerRow * rows - viewport);
                    pendingPose = clamp(startPose + motion.pixels() / scale);
                    pendingLength = startLength;
                    cursorWitness = true;
                } else if (!cursorWitness) {
                    pendingPose = targetPose;
                }
                if (position.to != targetPose) epoch++;
                position.set(targetPose, targetPose);
            }
            if (length.to != targetLength) {
                pendingLength = startLength;
                length.set(startLength, targetLength);
                waitingLengthPaint = true;
                epoch++;
            }
            if (newTop || newEnd) {
                // Pin position independently. The other end of the thumb may still ease.
                position.set(targetPose, targetPose);
                waitingPositionPaint = false;
            }
        }
        if (rows != count || hardTop != newTop || hardEnd != newEnd) epoch++;
        if (!keepApproach && newEnd && (rows != count || !hardEnd)) awaitingNewEndPaint = true;
        if (!newEnd) awaitingNewEndPaint = false;
        rows = count;
        hardTop = newTop;
        hardEnd = newEnd;
        return frame(now);
    }

    TimelineThumbGeometry.Metrics frame(long now) {
        int dt = visiblyPainting && !nativeScrollActive && now >= quietAfter && now - lastPaintAt <= MAX_GAP_MS
                ? (int) Math.max(0, now - Math.max(lastPaintAt, quietAfter)) : 0;
        int endDt = visiblyPainting && now - lastPaintAt <= MAX_GAP_MS
                ? (int) Math.max(0, now - Math.max(lastPaintAt, approachStartAt)) : 0;
        int pa = approachingEnd ? endApproach.next(endDt) : position.next(waitingPositionPaint ? 0 : dt);
        int ea = length.next(waitingLengthPaint ? 0 : dt);
        int extent = Math.max(1, (int) Math.round(length.at(ea) * UNITS));
        int travel = UNITS - extent;
        boolean exactEnd = hardEnd && (!approachingEnd || pa >= endApproach.duration);
        double pose = approachingEnd ? endApproach.at(pa) : position.at(pa);
        int offset = hardTop ? 0 : exactEnd ? travel : Math.min(travel - 1, (int) Math.round(pose * travel));
        return new TimelineThumbGeometry.Metrics(UNITS, extent, offset, epoch, pa, ea);
    }

    void onPaint(TimelineThumbGeometry.Metrics metrics, long now) {
        onPaint(metrics, metrics != null, now);
    }

    void onPaint(TimelineThumbGeometry.Metrics metrics, boolean drawn, long now) {
        if (metrics == null) {
            if (drawn) noDrawSince = -1;
            else if (noDrawSince < 0) noDrawSince = now;
            visiblyPainting = false;
            return; // Fading or clipped is not a new pose, length or end witness.
        }
        var displayedPosition = approachingEnd ? endApproach : position;
        if (metrics.presentationEpoch != epoch || metrics.positionAge < displayedPosition.age || metrics.extentAge < length.age) return;
        displayedPosition.age = metrics.positionAge;
        noDrawSince = -1;
        length.age = metrics.extentAge;
        painted = metrics;
        paintedCount = rows;
        // Stamp the model state on eligible paint, never on measurement/append.
        paintedAtLoadedEnd = hardEnd;
        pendingPose = fraction(metrics);
        pendingLength = (double) metrics.extent / UNITS;
        cursorWitness = false;
        lastPaintAt = now;
        visiblyPainting = true;
        waitingPositionPaint = waitingLengthPaint = false;
        if (hardEnd && metrics.offset == metrics.range - metrics.extent) awaitingNewEndPaint = false;
        if (!displayedPosition.running() && !length.running() && now >= quietAfter) carrying = false;
    }

    void observeScrollActive(boolean active) {
        nativeScrollActive = active;
    }

    boolean needsAnimationFrame(long now) {
        return visiblyPainting && ((approachingEnd ? endApproach : position).running() || length.running());
    }

    void interrupt() { interrupt(false); }

    private void interrupt(boolean keepApproach) {
        rows = 0;
        motionScale = pendingPose = pendingLength = 0;
        if (!keepApproach) {
            painted = null;
            paintedCount = 0;
            visiblyPainting = paintedAtLoadedEnd = awaitingNewEndPaint = approachingEnd = false;
            lastPaintAt = approachStartAt = 0;
            noDrawSince = -1;
        }
        carrying = hardTop = hardEnd = false;
        waitingPositionPaint = waitingLengthPaint = cursorWitness = false;
        quietAfter = 0;
        nativeScrollActive = false;
        position.set(0, 0);
        length.set(1d / UNITS, 1d / UNITS);
        epoch++;
    }

    void reset() {
        interrupt();
        compactOrigin = false;
        largestShape = 0;
        pixelsPerRow = 0;
    }

    private static double fraction(TimelineThumbGeometry.Metrics metrics) {
        return (double) metrics.offset / (metrics.range - metrics.extent);
    }

    private static double clamp(double value) { return Math.max(0, Math.min(1, value)); }
}

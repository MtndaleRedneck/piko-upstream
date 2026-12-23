package app.morphe.extension.newx.timeline;

import java.util.List;
import java.util.Objects;

/** Compares bounded, ephemeral snapshots of the same native lazy list. Keys are never logged. */
final class FollowingThumbMotion {
    static final int LIMIT = 32;
    record Row(Object key, int index, int start, int size) {}
    record Sample(List<Row> rows, int count, int start, int end, int first, double head) {}
    record Change(boolean continuous, double pixels, boolean wake, boolean stationarySameTail) {
        Change(boolean continuous, double pixels, boolean wake) { this(continuous, pixels, wake, false); }
        Change(boolean continuous, double pixels) { this(continuous, pixels, pixels != 0); }
    }
    private static final Change BROKEN = new Change(false, 0);
    private static final Change STATIONARY_TAIL = new Change(false, 0, false, true);
    private static final Change STILL = new Change(true, 0);

    private Sample previous;
    private Object previousMeasure;

    Change read(Object measure, Sample current, float nativeConsumed) {
        if (previousMeasure == measure) return STILL;
        Change change = compare(previous, current, nativeConsumed);
        previous = current;
        previousMeasure = measure;
        return change;
    }

    void reset() { previous = null; previousMeasure = null; }

    static Change compare(Sample before, Sample after, float consumed) {
        if (before == null || before.start != after.start || before.end != after.end
                || after.count < before.count || !valid(before.rows) || !valid(after.rows)) return BROKEN;
        // The lazy measure uses the inverse of motion down the timeline.
        double witnessed = Float.isFinite(consumed) ? -consumed : 0;
        Long displacement = null;
        for (Row prior : before.rows) for (Row current : after.rows) {
            if (!Objects.equals(prior.key, current.key)) continue;
            if (prior.index != current.index || prior.size != current.size)
                return brokenRelayout(before, after, consumed);
            long pixels = (long) prior.start - current.start;
            if (displacement != null && displacement != pixels) return brokenRelayout(before, after, consumed);
            displacement = pixels;
        }
        if (displacement != null) {
            if (displacement == 0) return STILL;
            if (Math.abs(displacement - witnessed) <= 2 && Math.signum(displacement) == Math.signum(witnessed))
                return new Change(true, displacement);
            // Changed keys may expose a cumulative displacement, whereas this native
            // result certifies only its own consumed step. Wake on a corroborated step,
            // never translate the carry by unverified extra pixels.
            if (consumed == 0) return brokenRelayout(before, after, consumed);
            return new Change(false, 0, Math.signum(displacement) == Math.signum(witnessed)
                    && Math.abs(witnessed) <= Math.abs(displacement) + 2);
        }
        // A disjoint packet can still have two independently observed uniform stride
        // windows. Require exact agreement with actual native consumption across them.
        double beforeStride = stride(before.rows), afterStride = stride(after.rows);
        double inferred = (after.head - before.head) * beforeStride;
        boolean acrossViewport = Math.abs(witnessed) >= (long) after.end - after.start;
        if (beforeStride > 0 && beforeStride == afterStride && acrossViewport
                && Math.signum(inferred) == Math.signum(witnessed) && Math.abs(inferred - witnessed) <= 2)
            return new Change(true, witnessed);
        // Native consumption is still usable to wake for a disjoint movement that agrees
        // with measured direction. It is not permission to carry a former row-scale delta.
        return new Change(false, 0, acrossViewport && Math.signum(witnessed) == Math.signum(after.head - before.head));
    }

    private static Change brokenRelayout(Sample before, Sample after, float consumed) {
        // A fixed tail proves only a stationary end boundary, not row continuity,
        // scroll displacement, or permission to wake the native view.
        if (consumed != 0 || before.count != after.count) return BROKEN;
        Row oldTail = tail(before), newTail = tail(after);
        return oldTail != null && oldTail.equals(newTail) ? STATIONARY_TAIL : BROKEN;
    }

    private static Row tail(Sample sample) {
        for (Row row : sample.rows) if (row.index == sample.count - 1) return row;
        return null;
    }

    private static double stride(List<Row> rows) {
        if (rows.size() < 2) return 0;
        Row first = rows.get(0);
        double size = first.size;
        for (int j = 1; j < rows.size(); j++) {
            Row other = rows.get(j);
            if (other.size != size || other.index == first.index
                    || ((long) other.index - first.index) * size != (long) other.start - first.start) return 0;
        }
        return size;
    }

    private static boolean valid(List<Row> rows) {
        if (rows.isEmpty() || rows.size() > LIMIT) return false;
        for (int i = 0; i < rows.size(); i++) {
            Row a = rows.get(i);
            if (a.key == null) return false;
            for (int j = 0; j < i; j++) if (Objects.equals(rows.get(j).key, a.key)) return false;
        }
        return true;
    }
}

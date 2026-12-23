package app.morphe.extension.newx.timeline;

/** Geometry only. Fractions describe the currently loaded timeline, not a feed's end. */
public final class TimelineThumbGeometry {
    private TimelineThumbGeometry() {}

    public static final class Bounds {
        public final double top;
        public final double bottom;

        private Bounds(double top, double bottom) {
            this.top = top;
            this.bottom = bottom;
        }
    }

    public static final class Metrics {
        public final int range, extent, offset;
        final int presentationEpoch, positionAge, extentAge;
        Metrics(int range, int extent, int offset) { this(range, extent, offset, 0); }
        Metrics(int range, int extent, int offset, int presentationEpoch) {
            this(range, extent, offset, presentationEpoch, 0, 0);
        }
        Metrics(int range, int extent, int offset, int presentationEpoch, int positionAge, int extentAge) {
            this.range = range; this.extent = extent; this.offset = offset;
            this.presentationEpoch = presentationEpoch;
            this.positionAge = positionAge; this.extentAge = extentAge;
        }
    }

    /** Stock 11.20.0 LinearLayoutManager / ScrollbarHelper, in non-reversed smooth mode. */
    static Metrics recyclerMetrics(int items, int firstRow, int lastRow, long firstStart,
                                  long lastEnd, int viewportStart, int viewportEnd) {
        if (items <= 0 || firstRow < 0 || lastRow < firstRow || lastRow >= items
                || viewportEnd <= viewportStart || lastEnd <= firstStart) return null;
        long laidOut = lastEnd - firstStart;
        long extent = Math.min(laidOut, (long) viewportEnd - viewportStart);
        float average = (float) laidOut / (lastRow - firstRow + 1);
        int range = (int) (average * items);
        if (range <= extent) return null;
        int offset = Math.round(firstRow * average + (viewportStart - firstStart));
        return new Metrics(range, (int) extent, offset);
    }

    /** Adapt one measured list to a native View without retaining any paging-session state. */
    static Metrics forLoadedViewport(Metrics raw, boolean canScrollForward) {
        int end = raw.range - raw.extent;
        // RecyclerView estimates total height with the mean of the visible rows. Compose
        // padding/spacing and rounding need not give that estimate exactly at its hard end.
        // Trust the same measure that laid out those rows, not the paging indicator or a pivot.
        int offset = canScrollForward ? Math.max(0, Math.min(end, raw.offset)) : end;
        return offset == raw.offset ? raw : new Metrics(raw.range, raw.extent, offset);
    }

    /** A real fit has both native edges and every loaded row inside this exact viewport. */
    static boolean isExactFit(int total, int first, int last, long firstStart, long lastEnd,
                              int viewportStart, int viewportEnd, boolean canScrollForward) {
        return !canScrollForward && total > 0 && first == 0 && last == total - 1
                && viewportEnd > viewportStart && firstStart >= viewportStart && lastEnd <= viewportEnd
                && lastEnd > firstStart;
    }

    static boolean leadingRowMoved(int previousRow, long previousStart, int row, long start) {
        return previousRow >= 0 && (previousRow != row || previousStart != start);
    }

    /** Fractional row endpoints avoid recomputing progress from the mean of the visible cards. */
    static double loadedProgress(int rows, int first, long firstStart, long firstSize,
                                 int last, long lastStart, long lastSize, int start, int end) {
        double head = first + fraction(start - firstStart, firstSize);
        double tail = last + fraction(end - lastStart, lastSize);
        double remaining = Math.max(0, rows - tail);
        return head <= 0 ? 0 : head / (head + remaining);
    }

    private static double fraction(long overlap, long size) {
        return Math.max(0, Math.min(1, (double) overlap / size));
    }

    static boolean thumbIntersectsClip(int left, int top, int right, int bottom,
                                       int clipLeft, int clipTop, int clipRight, int clipBottom) {
        return Math.max(left, clipLeft) < Math.min(right, clipRight)
                && Math.max(top, clipTop) < Math.min(bottom, clipBottom);
    }

    /** Bind the recorded drawable to the current clip and actually placed child. */
    static boolean paintMatchesTrack(long clipGeneration, long layoutGeneration, int clipTop,
            int clipBottom, int viewTop, int viewBottom, int localThumbTop, int localThumbBottom,
            boolean hardEnd) {
        if (clipGeneration != layoutGeneration || viewTop != clipTop || viewBottom != clipBottom
                || localThumbBottom <= localThumbTop) return false;
        long top = (long) viewTop + localThumbTop;
        long bottom = (long) viewTop + localThumbBottom;
        return top >= clipTop && bottom <= clipBottom && (!hardEnd || bottom == clipBottom);
    }

    /** Keep the interior position and physical length independent of a showing/hiding header. */
    static Metrics stableTrackPose(Metrics logical, int referenceTop, int clipTop, int headerGuard, int clipBottom,
                                   int viewTop, int viewBottom, int thickness) {
        int logicalTravel = logical.range - logical.extent;
        int viewHeight = viewBottom - viewTop;
        int origin = Math.min(referenceTop, clipTop);
        int clipHeight = clipBottom - clipTop;
        int minLength = 2 * thickness;
        if (logicalTravel <= 0 || Math.min(viewHeight, clipHeight) <= minLength) return logical;
        int stableLength = Math.max(minLength,
                Math.round((float) (clipBottom - origin) * logical.extent / logical.range));
        int fitLength = Math.min(stableLength, Math.min(viewHeight, clipHeight) - 1);
        // Remap the extent along with the offset. Otherwise Android's own proportional thumb
        // length changes with the shorter child even if the logical metrics did not change.
        int extent = fitLength == minLength ? 1 : (int) Math.round((double) logical.range * fitLength / viewHeight);
        extent = Math.max(1, Math.min(logical.range - 1, extent));
        int length = Math.max(minLength, Math.round((float) viewHeight * extent / logical.range));
        int viewTravel = viewHeight - length;
        int nativeTravel = logical.range - extent;
        int end = clipBottom - length;
        if (viewTravel <= 0 || end <= clipTop) return logical;
        double travel = end - origin;
        double distance = travel * logical.offset / logicalTravel;
        int headerGap = Math.max(clipTop, Math.min(headerGuard, end - 1)) - origin;
        // Blend only in the space next to the header. Hard top follows the guarded bound, then the thumb
        // has real initial travel rather than sticking until the stable pose clears the header.
        double join = Math.min(travel, 2d * headerGap);
        double headerShift = join > 0 ? headerGap * Math.max(0, 1 - distance / join) : 0;
        double y = origin + distance + headerShift;
        int mapped = (int) Math.round((y - viewTop) * nativeTravel / viewTravel);
        int lastUnit = logical.offset == logicalTravel ? nativeTravel : nativeTravel - 1;
        return new Metrics(logical.range, extent, Math.max(0, Math.min(lastUnit, mapped)), logical.presentationEpoch);
    }

    static int clipTrackBottom(int listBottom, int regularTop, int glassTop) {
        return Math.min(listBottom, Math.min(regularTop, glassTop));
    }

    /** Geometry reference for tests. Android now computes the pixels itself in production. */
    public static Bounds measureRecyclerView(int loadedItems, int firstRow, int lastRow,
                                             long firstStart, long lastEnd, int viewportStart,
                                             int viewportEnd, int trackPixels, int thicknessPixels) {
        if (trackPixels <= 0 || thicknessPixels <= 0 || thicknessPixels > trackPixels / 2) return null;
        Metrics metrics = recyclerMetrics(loadedItems, firstRow, lastRow, firstStart, lastEnd, viewportStart, viewportEnd);
        if (metrics == null) return null;
        int range = metrics.range, extent = metrics.extent, offset = metrics.offset;
        int length = Math.max(thicknessPixels * 2, Math.round((float) trackPixels * extent / range));
        int travel = trackPixels - length;
        int top = Math.round((float) travel * offset / (range - extent));
        top = Math.max(0, Math.min(travel, top));
        return new Bounds(top, top + length);
    }

}

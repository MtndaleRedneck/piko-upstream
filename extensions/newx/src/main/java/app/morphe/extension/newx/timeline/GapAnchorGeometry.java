package app.morphe.extension.newx.timeline;

/** Accept a spinner-only height change, never motion of the surrounding timeline. */
final class GapAnchorGeometry {
    private GapAnchorGeometry() {}

    static boolean unchangedOutsideGap(int gapTop, int gapHeight, int newGapTop, int newGapHeight,
                                       int lowerTop, int newLowerTop) {
        return gapHeight > 0 && newGapHeight > 0 && gapTop == newGapTop
                && (long) newLowerTop - lowerTop == (long) newGapHeight - gapHeight;
    }
}

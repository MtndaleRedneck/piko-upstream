package app.morphe.extension.newx.timeline;

/** Accept a spinner-only height change, never motion of the surrounding timeline. */
final class GapAnchorGeometry {
    private GapAnchorGeometry() {}

    static boolean unchangedOutsideGap(int gapTop, int gapHeight, int newGapTop, int newGapHeight,
                                       int lowerTop, int newLowerTop) {
        return gapHeight > 0 && newGapHeight > 0 && gapTop == newGapTop
                && (long) newLowerTop - lowerTop == (long) newGapHeight - gapHeight;
    }
    /**
     * Compose applies scroll distance in whole pixels and keeps the fraction, up to half a pixel,
     * for next time. A list that has been scrolled at all normally rests with such a remainder.
     */
    static boolean atRest(boolean scrolling, float pendingScroll) {
        return !scrolling && Math.abs(pendingScroll) <= 0.5f;
    }
}

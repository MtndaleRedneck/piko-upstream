package app.morphe.extension.newx.timeline;

/** Accept a spinner-only height change, never motion of the surrounding timeline. */
final class GapAnchorGeometry {
    private GapAnchorGeometry() {}

    enum LoadStep { WAIT, APPLY, OFF_SCREEN, NOTHING_NEW }

    /** What one measure pass does with a saved spot; {@code away} means it can't be applied right now. */
    static LoadStep loadStep(boolean away, boolean newPost, boolean stillHasGap) {
        if (newPost) return away ? LoadStep.OFF_SCREEN : LoadStep.APPLY;
        return stillHasGap ? LoadStep.WAIT : LoadStep.NOTHING_NEW;
    }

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

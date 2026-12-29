package app.morphe.extension.newx.misc;

/** Paint geometry for the glass selection indicator. */
final class GlassComposeGeometry {
    static final float COMPOSE_DIAMETER_DP = 54f;
    private static final float ROUND_LIMIT_DP = 44f;
    private static final float CLEARANCE_DP = 2f;

    private GlassComposeGeometry() {}

    /** Same logical coordinate space in LTR and RTL. The caller only takes symmetric insets. */
    static float[] inset(float index, int action, int count, float width, float height,
                         float[] left, float[] slotWidth, float padding, float extra, float density) {
        if (!Float.isFinite(index) || !positive(width) || !positive(height) || !positive(density) ||
                !Float.isFinite(padding) || !Float.isFinite(extra) || action < 1 || action >= count-1 || action*2 != count-1 ||
                left == null || slotWidth == null || count > left.length || count > slotWidth.length) return null;
        // A three-slot centered row has only the two stock endpoints as its neighbors.
        // Leave those endpoints, and any other non-adjacent tab, entirely native.
        int neighbor = index < action ? action - 1 : action + 1;
        if (neighbor <= 0 || neighbor >= count - 1) return null;
        float weight = 1f - Math.abs(index - neighbor);
        if (weight <= 0f || !positive(slotWidth[action]) || !positive(slotWidth[neighbor])) return null;
        // Native f1 gives the item an exact round(slot width) x height box, and Icon honors the
        // square intrinsic painter within it. Center using the same rounded placement as f1/e1.
        float blue = Math.min(COMPOSE_DIAMETER_DP * density, Math.min(Math.round(slotWidth[action]), height));
        if (!positive(blue)) return null;
        float actionCenter = Math.round(padding + left[action]) + Math.round(slotWidth[action]) / 2f;
        float neighborCenter = indicatorCenter(neighbor, count, left, slotWidth, padding, extra,
                Math.round(slotWidth[neighbor] + extra));
        float roundLimit = Math.min(Math.min(width, height), Math.min(ROUND_LIMIT_DP * density,
                clearWidth(actionCenter, neighborCenter, blue, density)));
        if (!positive(roundLimit)) return null;
        float paintedWidth = width + (roundLimit - width) * weight;
        float paintedHeight = height + (roundLimit - height) * weight;
        // Use the current stock center on the approach from away from Compose, including
        // spring overshoot. A crossing toward Compose keeps the native sweep behind the blue
        // button instead of crushing the highlight to a dot or changing the spring.
        boolean awaySide = neighbor < action ? index <= neighbor : index >= neighbor;
        if (awaySide) {
            float movingCenter = indicatorCenter(index, count, left, slotWidth, padding, extra, width);
            float cap = clearWidth(actionCenter, movingCenter, blue, density);
            if (positive(cap)) paintedWidth = Math.min(paintedWidth, cap);
        }
        return new float[]{(width - paintedWidth) / 2f, (height - paintedHeight) / 2f};
    }

    private static float indicatorCenter(float index, int count, float[] left, float[] width,
                                         float padding, float extra, float drawnWidth) {
        float clamped = Math.max(0f, Math.min(count - 1, index));
        int lo = (int) Math.floor(clamped), hi = (int) Math.ceil(clamped);
        return Math.round(padding + left[lo] + (left[hi] - left[lo]) * (clamped - lo) - extra / 2f)
                + drawnWidth / 2f;
    }

    private static float clearWidth(float actionCenter, float indicatorCenter, float blue, float density) {
        return 2f * (Math.abs(actionCenter - indicatorCenter) - CLEARANCE_DP * density - .5f) - blue;
    }

    private static boolean positive(float value) { return Float.isFinite(value) && value > 0f; }
}

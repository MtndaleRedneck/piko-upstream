package app.morphe.extension.newx.timeline;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import java.util.function.Consumer;

import app.morphe.extension.newx.theme.TwitterTheme;

/** Android draws and fades the thumb in the currently placed rail. */
final class NativeFollowingScrollbar extends View {
    private TimelineThumbGeometry.Metrics metrics;
    record BottomWitness(int generation, long railRevision) {}

    private Consumer<BottomWitness> frameRaster;
    private long railRevision;
    private boolean buildingLayer, drewLayer;
    private BottomWitness rasterWitness;
    private int rasterAlpha;
    private Bitmap alphaReference;
    private Canvas alphaCanvas;
    private int deliveredWitness = -1;
    private final GradientDrawable thumb = new GradientDrawable() {
        @Override public void draw(Canvas canvas) {
            super.draw(canvas);
            Rect bounds = getBounds();
            var frame = metrics;
            FollowingJumpDiagnostics.drawn(getTop() + bounds.top, getTop() + bounds.bottom,
                    getLeft() + bounds.left, getLeft() + bounds.right, getTop(), getBottom(), getAlpha());
            // The drawable only records the candidate. The View checks its
            // completed isolated software layer before notifying the hold.
            if (buildingLayer && drewLayer && !canvas.isHardwareAccelerated()
                    && frame != null && frame.presentationEpoch != deliveredWitness && getAlpha() > 0
                    && atBottom(frame) && bounds.left == 0 && bounds.right == getWidth()
                    && bounds.bottom == getHeight() && bounds.top > 0 && bounds.top < bounds.bottom) {
                rasterAlpha = fullyCoveredAlpha(bounds);
                if (rasterAlpha > 0) rasterWitness = new BottomWitness(frame.presentationEpoch, railRevision);
            }
        }

        private int fullyCoveredAlpha(Rect bounds) {
            if (alphaReference == null) {
                alphaReference = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                alphaCanvas = new Canvas(alphaReference);
            }
            alphaReference.eraseColor(0);
            int save = alphaCanvas.save();
            try {
                // Draw only our own native drawable, with the last row's
                // first pixel fully covered. Android may modulate fill alpha,
                // so the output byte is not necessarily Drawable.getAlpha().
                alphaCanvas.translate(-bounds.left, 1 - bounds.bottom);
                super.draw(alphaCanvas);
            } finally {
                alphaCanvas.restoreToCount(save);
            }
            return alphaReference.getPixel(0, 0) >>> 24;
        }
    };
    private boolean suppressed;

    static NativeFollowingScrollbar create(ViewGroup host, Context timelineContext, TwitterTheme mode) {
        return new NativeFollowingScrollbar(timelineContext, host.getLayoutDirection(), mode.isDark());
    }

    private NativeFollowingScrollbar(Context context, int layoutDirection, boolean dark) {
        super(context);
        int thickness = thickness(context.getResources());
        thumb.setSize(thickness, 1);
        setDarkThumb(dark);
        setBackground(null);
        setHorizontalScrollBarEnabled(false);
        // Enable before attach, so View itself owns initial visible-window awakening and fade.
        setVerticalScrollBarEnabled(true);
        setVerticalScrollbarTrackDrawable(null);
        setVerticalScrollbarThumbDrawable(thumb);
        setScrollBarSize(thickness);
        setScrollbarFadingEnabled(true);
        // Legacy Material View timing. Android still owns the 4x initial hold,
        // the 750 ms minimum when waking from OFF, and the subsequent fade.
        setScrollBarDefaultDelayBeforeFade(400);
        setScrollBarFadeDuration(250);
        setScrollBarStyle(SCROLLBARS_INSIDE_OVERLAY);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
        setClickable(false);
        setWillNotDraw(false);
        // This is just the narrow scrollbar View, not the feed. Android's HWUI
        // recording canvas keeps only conservative bounds for a complex clip.
        // A software layer rasterizes the native drawable against an actual clip
        // while Android still owns the scrollbar's draw and fade lifecycle.
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        useHostDirection(layoutDirection);
    }

    void setFrameRasterListener(Consumer<BottomWitness> listener) { frameRaster = listener; }
    void markBottomDelivered(BottomWitness witness) { deliveredWitness = witness.generation(); }

    void setDarkThumb(boolean dark) {
        thumb.setColor(dark ? 0xFF88939E : 0xFF7C8791);
    }

    static int thickness(Resources resources) {
        return Math.max(1, Math.round(4f * resources.getDisplayMetrics().density));
    }

    private void useHostDirection(int direction) {
        if (getLayoutDirection() != direction) setLayoutDirection(direction);
        setVerticalScrollbarPosition(direction == LAYOUT_DIRECTION_RTL
                ? SCROLLBAR_POSITION_LEFT : SCROLLBAR_POSITION_RIGHT);
    }

    private int trackLeft(ViewGroup host, Rect bounds, int width) {
        return host.getLayoutDirection() == LAYOUT_DIRECTION_RTL ? bounds.left : bounds.right - width;
    }

    void suppressPaint() {
        if (suppressed) return;
        suppressed = true;
        FollowingJumpDiagnostics.hidden();
        invalidateBottomWitness();
        // Hide stale cached geometry without resetting Android's fade clock.
        setAlpha(0f);
        invalidate();
    }

    /** Resizes only the overlay, without restarting the platform fade. */
    void place(ViewGroup host, Rect bounds, TimelineThumbGeometry.Metrics next) {
        useHostDirection(host.getLayoutDirection());
        int width = getVerticalScrollbarWidth();
        int left = trackLeft(host, bounds, width);
        int right = left + width;
        if (left != getLeft() || getTop() != bounds.top || right != getRight() || getBottom() != bounds.bottom) {
            invalidateBottomWitness();
            int height = bounds.bottom - bounds.top;
            if (getMeasuredWidth() != width || getMeasuredHeight() != height) {
                measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
            layout(left, bounds.top, right, bounds.bottom);
        }
        if (metrics != next && (metrics == null || next == null || metrics.range != next.range
                || metrics.extent != next.extent || metrics.offset != next.offset
                || metrics.presentationEpoch != next.presentationEpoch)) {
            metrics = next;
            invalidateBottomWitness();
            invalidate();
        }
        if (suppressed) {
            invalidateBottomWitness();
            suppressed = false;
            setAlpha(1f);
        }
    }

    void onHostWindowBecameVisible() {
        if (isAttachedToWindow()) {
            // Overlay children do not receive every later window visibility dispatch.
            // The base View owns the initial-style (4x) delay and native fade policy.
            super.onWindowVisibilityChanged(VISIBLE);
        }
    }

    void show(ViewGroup host, Rect bounds, TimelineThumbGeometry.Metrics next, boolean wake) {
        place(host, bounds, next);
        PatchPathDiagnostics.sample(33, getWidth(), getHeight(), isAttachedToWindow() ? 1 : 0);
        if (wake && isAttachedToWindow()) {
            PatchPathDiagnostics.hit(awakenScrollBars() ? 34 : 35);
        } else {
            // An append or layout change repaints without restarting the native fade.
            invalidate();
        }
        host.postInvalidateOnAnimation();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        PatchPathDiagnostics.hit(32);
    }

    @Override public void buildDrawingCache(boolean autoScale) {
        if (!autoScale || buildingLayer || !Looper.getMainLooper().isCurrentThread()) {
            super.buildDrawingCache(autoScale);
            return;
        }
        buildingLayer = true;
        drewLayer = false;
        rasterWitness = null;
        try {
            super.buildDrawingCache(true);
            if (!drewLayer || frameRaster == null) return; // Cached playback is not a fresh raster.
            Bitmap layer = rasterWitness == null ? null : super.getDrawingCache(true);
            // This is the existing transparent bitmap of this 4dp View alone,
            // not a copy of the app window, feed, or any other View. Each
            // final-row pixel must have the native drawable's exact alpha.
            // A partially covered cell cannot qualify by merely intersecting.
            frameRaster.accept(layer != null && layer.getWidth() == getWidth()
                    && layer.getHeight() == getHeight() && fullBottomAlpha(layer, rasterAlpha)
                    ? rasterWitness : null);
        } finally {
            buildingLayer = false;
            drewLayer = false;
            rasterWitness = null;
        }
    }

    @Override public void onDrawForeground(Canvas canvas) {
        if (buildingLayer) {
            drewLayer = true;
            rasterWitness = null;
        }
        if (suppressed) return;
        super.onDrawForeground(canvas);
        if (!PatchPathDiagnostics.isRecording()) return;
        PatchPathDiagnostics.sample(36, isShown() ? 1 : 0, getWindowVisibility(), Math.round(getAlpha() * 100));
        PatchPathDiagnostics.sample(37, isVerticalScrollBarEnabled() ? 1 : 0,
                getVerticalScrollbarWidth(), thumb.getAlpha());
    }

    static boolean fullBottomAlpha(Bitmap layer, int expected) {
        if (expected <= 0 || !layer.hasAlpha() || layer.getConfig() != Bitmap.Config.ARGB_8888) return false;
        int lastRow = layer.getHeight() - 1;
        for (int x = 0; x < layer.getWidth(); x++) {
            if ((layer.getPixel(x, lastRow) >>> 24) != expected) return false;
        }
        return true;
    }

    private static boolean atBottom(TimelineThumbGeometry.Metrics frame) {
        return frame.offset == frame.range - frame.extent;
    }

    void invalidateBottomWitness() { railRevision++; }

    boolean isCurrentWitness(BottomWitness witness) {
        var frame = metrics;
        return isAttachedToWindow() && !suppressed && getWindowVisibility() == VISIBLE
                && witness.railRevision() == railRevision && frame != null
                && witness.generation() == frame.presentationEpoch && atBottom(frame);
    }

    @Override protected void onDetachedFromWindow() {
        invalidateBottomWitness();
        super.onDetachedFromWindow();
    }

    @Override protected int computeVerticalScrollRange() { return metrics == null ? 0 : metrics.range; }
    @Override protected int computeVerticalScrollExtent() { return metrics == null ? 0 : metrics.extent; }
    @Override protected int computeVerticalScrollOffset() { return metrics == null ? 0 : metrics.offset; }
}

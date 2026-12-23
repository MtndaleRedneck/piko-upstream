package app.morphe.extension.newx.timeline;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import app.morphe.extension.newx.theme.TwitterTheme;

/** A real, attached View. Android draws, positions within the View, and fades its own scrollbar. */
final class NativeFollowingScrollbar extends View {
    interface PaintObserver {
        void onPaint(NativeFollowingScrollbar child, TimelineThumbGeometry.Metrics painted, boolean drawn);
    }

    private static final class PaintedThumb extends GradientDrawable {
        boolean painted, drawn;
        final Rect viewClip = new Rect();
        final Rect drawClip = new Rect();
        final Rect actual = new Rect();
        @Override public void draw(Canvas canvas) {
            super.draw(canvas);
            Rect b = getBounds();
            if (getAlpha() > 0 && canvas.getClipBounds(drawClip) && drawClip.intersect(viewClip)
                    && TimelineThumbGeometry.thumbIntersectsClip(b.left, b.top, b.right, b.bottom,
                            drawClip.left, drawClip.top, drawClip.right, drawClip.bottom)) {
                drawn = true;
                if (drawClip.contains(b)) {
                    actual.set(b);
                    painted = true;
                }
            }
        }
    }

    private TimelineThumbGeometry.Metrics metrics;
    private TimelineThumbGeometry.Metrics drawMetrics;
    private final PaintObserver paintObserver;
    private final PaintedThumb thumb = new PaintedThumb();
    private boolean suppressed;
    private final Rect temporaryClip = new Rect();
    private final Rect requiredClip = new Rect();
    private long clipGeneration, layoutGeneration = -1;

    static NativeFollowingScrollbar create(ViewGroup host, Context timelineContext, TwitterTheme mode,
                                             PaintObserver observer) {
        return new NativeFollowingScrollbar(timelineContext, host.getLayoutDirection(), mode.isDark(), observer);
    }

    private NativeFollowingScrollbar(Context context, int layoutDirection, boolean dark, PaintObserver observer) {
        super(context);
        paintObserver = observer;
        int thickness = thickness(context.getResources());
        // The pinned host strips the old Twitter.* styles. Supply a thumb explicitly so the
        // Compose host or OEM theme cannot leave Android's native scrollbar drawable unset.
        thumb.setSize(thickness, 1);
        setDarkThumb(dark);
        setBackground(null);
        // A visible overlay attach can dispatch View's initialAwakenScrollBars. Keep both
        // bars disabled through attachment so Android cannot start a fade before real motion.
        setHorizontalScrollBarEnabled(false);
        setVerticalScrollBarEnabled(false);
        setVerticalScrollbarTrackDrawable(null);
        setVerticalScrollbarThumbDrawable(thumb);
        setScrollBarSize(thickness);
        setScrollbarFadingEnabled(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
        setClickable(false);
        setWillNotDraw(false);
        useHostDirection(layoutDirection);
    }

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

    boolean updateForDraw(ViewGroup host, Rect bounds, int referenceTop, int headerGuard, TimelineThumbGeometry.Metrics next) {
        int width = getVerticalScrollbarWidth();
        int left = trackLeft(host, bounds, width);
        if (!isAttachedToWindow() || getLayoutDirection() != host.getLayoutDirection()
                || left != getLeft() || left + width != getRight()) return false;
        int first = Math.max(getTop(), bounds.top);
        int last = Math.min(getBottom(), bounds.bottom);
        if (last <= first) return false;
        // Do not lay out the overlay during traversal. Its current display list is safe
        // inside this intersection until show() installs the newly positioned track.
        if (first > getTop() || last < getBottom()) {
            temporaryClip.set(0, first - getTop(), width, last - getTop());
            setClipBounds(temporaryClip);
        } else {
            setClipBounds(null);
        }
        usePose(next, referenceTop, headerGuard, bounds);
        invalidate();
        return true;
    }

    void suppressPaint() {
        if (suppressed) return;
        suppressed = true;
        paintObserver.onPaint(this, null, false);
        // Alpha also hides a cached hardware display list before the next child recording.
        // Do not disable the scrollbar: Android must retain its original fade state.
        setAlpha(0f);
        invalidate();
    }

    void show(ViewGroup host, Rect bounds, int referenceTop, int headerGuard, TimelineThumbGeometry.Metrics next, boolean wake) {
        // The root overlay is purely visual (Android does not dispatch input to overlay children).
        // Match the original physical edge even if the new Compose list has horizontal insets.
        int direction = host.getLayoutDirection();
        useHostDirection(direction);
        int width = getVerticalScrollbarWidth();
        int left = trackLeft(host, bounds, width);
        int right = left + width;
        if (left != getLeft() || getTop() != bounds.top || right != getRight() || getBottom() != bounds.bottom) {
            int height = bounds.bottom - bounds.top;
            // ViewGroupOverlay does not size its children. Measure the real widget before placing it.
            if (getMeasuredWidth() != width || getMeasuredHeight() != height) {
                measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
            layout(left, bounds.top, right, bounds.bottom);
        }
        // Android still sizes and paints the thumb. Only its native offset is mapped from
        // the stable window-origin track into the actual clipped View's physical span.
        usePose(next, referenceTop, headerGuard, bounds);
        // A reused child may have drawn inside an intersection earlier in this traversal.
        // Its paint cannot certify the requested geometry until real layout has arrived.
        if (getTop() == bounds.top && getBottom() == bounds.bottom && getLeft() == left && getRight() == right)
            layoutGeneration = clipGeneration;
        setClipBounds(null);
        if (suppressed) {
            suppressed = false;
            setAlpha(1f);
            invalidate();
        }
        PatchPathDiagnostics.sample(33, getWidth(), getHeight(), isAttachedToWindow() ? 1 : 0);
        if (wake && isAttachedToWindow()) {
            if (!isVerticalScrollBarEnabled()) setVerticalScrollBarEnabled(true);
            // A geometry change on the same frame as a wake must also invalidate the root's
            // overlay; relying only on the child animation queue misses some hardware draws.
            PatchPathDiagnostics.hit(awakenScrollBars() ? 34 : 35);
            host.postInvalidateOnAnimation();
        } else {
            // An append repaints an already-visible thumb without restarting its fade.
            invalidate();
            host.postInvalidateOnAnimation();
        }
    }

    private void usePose(TimelineThumbGeometry.Metrics next, int referenceTop, int headerGuard, Rect bounds) {
        if (!requiredClip.equals(bounds)) {
            requiredClip.set(bounds);
            clipGeneration++;
        }
        metrics = next; // Commit logical pose only when its physical drawable has been checked.
        drawMetrics = TimelineThumbGeometry.stableTrackPose(next, referenceTop, bounds.top, headerGuard, bounds.bottom,
                getTop(), getBottom(), getVerticalScrollbarWidth());
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        PatchPathDiagnostics.hit(32);
    }

    @Override public void onDrawForeground(Canvas canvas) {
        if (suppressed) return;
        thumb.painted = thumb.drawn = false;
        // A RenderNode View clip need not be visible in the recording canvas. Check both.
        if (!getClipBounds(thumb.viewClip)) thumb.viewClip.set(0, 0, getWidth(), getHeight());
        super.onDrawForeground(canvas);
        boolean eligible = thumb.painted && metrics != null && TimelineThumbGeometry.paintMatchesTrack(
                clipGeneration, layoutGeneration, requiredClip.top, requiredClip.bottom,
                getTop(), getBottom(), thumb.actual.top, thumb.actual.bottom,
                metrics.offset == metrics.range - metrics.extent);
        paintObserver.onPaint(this, eligible ? metrics : null, thumb.drawn);
        if (!PatchPathDiagnostics.isRecording()) return;
        PatchPathDiagnostics.sample(36, isShown() ? 1 : 0, getWindowVisibility(), Math.round(getAlpha() * 100));
        PatchPathDiagnostics.sample(37, isVerticalScrollBarEnabled() ? 1 : 0,
                getVerticalScrollbarWidth(), thumb.getAlpha());
    }

    @Override protected int computeVerticalScrollRange() { return drawMetrics == null ? 0 : drawMetrics.range; }
    @Override protected int computeVerticalScrollExtent() { return drawMetrics == null ? 0 : drawMetrics.extent; }
    @Override protected int computeVerticalScrollOffset() { return drawMetrics == null ? 0 : drawMetrics.offset; }
}

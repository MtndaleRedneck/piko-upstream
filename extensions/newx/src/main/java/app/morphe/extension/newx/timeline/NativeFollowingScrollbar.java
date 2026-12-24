package app.morphe.extension.newx.timeline;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import app.morphe.extension.newx.theme.TwitterTheme;

/** Android draws and fades the raw committed list metrics in the currently placed rail. */
final class NativeFollowingScrollbar extends View {
    private TimelineThumbGeometry.Metrics metrics;
    private final GradientDrawable thumb = new GradientDrawable();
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

    void suppressPaint() {
        if (suppressed) return;
        suppressed = true;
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
            int height = bounds.bottom - bounds.top;
            if (getMeasuredWidth() != width || getMeasuredHeight() != height) {
                measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
            layout(left, bounds.top, right, bounds.bottom);
        }
        if (metrics != next) {
            metrics = next;
            invalidate();
        }
        if (suppressed) {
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

    @Override public void onDrawForeground(Canvas canvas) {
        if (suppressed) return;
        super.onDrawForeground(canvas);
        if (!PatchPathDiagnostics.isRecording()) return;
        PatchPathDiagnostics.sample(36, isShown() ? 1 : 0, getWindowVisibility(), Math.round(getAlpha() * 100));
        PatchPathDiagnostics.sample(37, isVerticalScrollBarEnabled() ? 1 : 0,
                getVerticalScrollbarWidth(), thumb.getAlpha());
    }

    @Override protected int computeVerticalScrollRange() { return metrics == null ? 0 : metrics.range; }
    @Override protected int computeVerticalScrollExtent() { return metrics == null ? 0 : metrics.extent; }
    @Override protected int computeVerticalScrollOffset() { return metrics == null ? 0 : metrics.offset; }
}

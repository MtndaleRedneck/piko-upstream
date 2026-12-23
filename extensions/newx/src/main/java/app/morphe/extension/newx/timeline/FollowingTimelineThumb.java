package app.morphe.extension.newx.timeline;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.newx.theme.TwitterTheme;
import kotlin.jvm.functions.Function1;

/** Bridges Following's real list viewport and scroll metrics to an attached Android View scrollbar. */
public final class FollowingTimelineThumb implements Function1<Object, Object>, InvocationHandler {
    private static final int GROUP = 0x1F5F10CA;
    private static final String ENABLED = "newx.experimental.following_scroll_indicator";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Access access;
    private static HeaderAccess headerAccess;
    private static final WeakHashMap<View, HeaderBinding> HOME_HEADER = new WeakHashMap<>();
    private static final WeakHashMap<View, BottomChrome> BOTTOM_CHROME = new WeakHashMap<>();
    private static final WeakHashMap<View, BottomPlacements> PLACEMENT_WRAPPERS = new WeakHashMap<>();
    private static final WeakHashMap<Object, WeakReference<FollowingTimelineThumb>> LIVE_LISTS = new WeakHashMap<>();
    private final Object state;
    private final WeakReference<View> localView;
    private final Access a;
    private final Function1<Object, Object> placement = this::onPlacement;
    private final Rect visible = new Rect();
    private int unclippedByChromeBottom, fallbackChromeBottom, referenceTop, listClipTop, headerGuard;
    private final Rect windowFrame = new Rect();
    private final int[] windowOffset = new int[2], screenOffset = new int[2];
    private Object coords;
    private NativeFollowingScrollbar scrollbar;
    private ViewGroup overlayOwner;
    private TwitterTheme mode;
    private final FollowingThumbMotion motion = new FollowingThumbMotion();
    private boolean alive, enqueued, pendingWake, pendingEdgeWake, loadedEnd, failed;
    private TimelineThumbGeometry.Metrics pending;
    private final FollowingThumbPresentation presentation = new FollowingThumbPresentation();
    private final FollowingThumbHeader header = new FollowingThumbHeader();
    private boolean rebaseFrameQueued;
    private final Runnable rebaseFrame = this::advanceRebase;
    private final Runnable updateOnMain = this::applyViewUpdate;
    private final ViewTreeObserver.OnPreDrawListener chromePreDraw = () -> {
        if (overlayOwner != null) {
            refreshTopChrome(overlayOwner);
            refreshBottomChrome(overlayOwner);
        }
        return true;
    };
    private final View.OnAttachStateChangeListener hostAttachment = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) { PatchPathDiagnostics.hit(40); clearNativeState(); }
    };

    private FollowingTimelineThumb(Object state, View view, Access a) {
        this.state = state; this.localView = new WeakReference<>(view); this.a = a;
    }

    public static Function1<?, ?> forTimeline(Object state, Object timelineKind, Object composer) {
        PatchPathDiagnostics.hit(9);
        if (state == null || composer == null || !(timelineKind instanceof Enum<?>)) return null;
        String kind = ((Enum<?>) timelineKind).name();
        if (!"FOLLOWING".equals(kind) && !"RANKED_FOLLOWING".equals(kind)) return null;
        try {
            Access a = access;
            if (a == null) access = a = new Access(composer.getClass(), state.getClass());
            Object local = a.consume.invoke(composer, a.viewLocal);
            PatchPathDiagnostics.hit(10);
            if (!(local instanceof View)) { PatchPathDiagnostics.hit(11); return null; }
            a.start.invoke(composer, GROUP);
            try {
                Object retained = a.get.invoke(composer);
                if (retained != null && Proxy.isProxyClass(retained.getClass())) {
                    InvocationHandler previous = Proxy.getInvocationHandler(retained);
                    if (previous instanceof FollowingTimelineThumb) {
                        FollowingTimelineThumb thumb = (FollowingTimelineThumb) previous;
                        if (thumb.state == state && thumb.localView.get() == local) { PatchPathDiagnostics.hit(13); return thumb; }
                    }
                }
                FollowingTimelineThumb thumb = new FollowingTimelineThumb(state, (View) local, a);
                Object observer = Proxy.newProxyInstance(a.observer.getClassLoader(), new Class<?>[]{a.observer}, thumb);
                a.update.invoke(composer, observer);
                PatchPathDiagnostics.hit(12);
                return thumb;
            } finally {
                a.end.invoke(composer, false);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            PatchPathDiagnostics.hit(14); return null;
        }
    }

    /** Attach to the actual full-width Home X header, not an estimated chrome height. */
    public static Function1<?, ?> headerPlacement(Object composer) {
        try {
            HeaderAccess helper = headerAccess;
            if (helper == null) headerAccess = helper = new HeaderAccess(composer.getClass());
            Object local = helper.consume.invoke(composer, helper.viewLocal);
            if (!(local instanceof View)) return null;
            View view = (View) local;
            HeaderBinding value = HOME_HEADER.get(view);
            if (value == null) {
                value = new HeaderBinding(view);
                HOME_HEADER.put(view, value);
                view.addOnAttachStateChangeListener(value);
            }
            return value;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    public static Function1<?, ?> regularBottomPlacement(Function1<?, ?> original, Object composer) {
        return bottomPlacement(original, composer, false);
    }

    public static Function1<?, ?> glassBottomPlacement(Function1<?, ?> original, Object composer) {
        return bottomPlacement(original, composer, true);
    }

    /** Wrap a stock navigation placement observer; stock must still get each coordinate event. */
    @SuppressWarnings("unchecked")
    private static Function1<?, ?> bottomPlacement(Function1<?, ?> original, Object composer, boolean glass) {
        if (original == null) return null;
        try {
            // Disabled or absent: stock receives its exact original callback, without
            // resolving the Compose view or installing any placement observer.
            if (!SettingsRegistry.getBooleanOrDefault(ENABLED)) return original;
            HeaderAccess helper = headerAccess;
            if (helper == null) headerAccess = helper = new HeaderAccess(composer.getClass());
            Object local = helper.consume.invoke(composer, helper.viewLocal);
            if (!(local instanceof View view)) return original;
            // The actual onPlaced node retains its installed wrapper. Reuse that identity
            // for the same view, mode and stock delegate on subsequent recompositions.
            BottomPlacements choices = PLACEMENT_WRAPPERS.computeIfAbsent(view, ignored -> new BottomPlacements());
            var cache = glass ? choices.glass : choices.regular;
            BottomBinding current = cache.get(original);
            if (current != null) return current;
            BottomBinding next = new BottomBinding((Function1<Object, Object>) original, view, glass);
            cache.put(original, next);
            return next;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return original;
        }
    }

    private static final class BottomPlacements {
        final BottomPlacementCache<Function1<?, ?>, BottomBinding> regular = new BottomPlacementCache<>();
        final BottomPlacementCache<Function1<?, ?>, BottomBinding> glass = new BottomPlacementCache<>();
    }

    private static final class BottomChrome {
        WeakReference<BottomBinding> regular, glass;
        boolean witnessedPlacement;
        final WeakHashMap<FollowingTimelineThumb, Boolean> observers = new WeakHashMap<>();
    }

    private static final class BottomBinding implements Function1<Object, Object> {
        final Function1<Object, Object> original;
        final WeakReference<View> view;
        final boolean glass;
        Object coordinates;

        BottomBinding(Function1<Object, Object> original, View view, boolean glass) {
            this.original = original;
            this.view = new WeakReference<>(view);
            this.glass = glass;
        }

        @Override public Object invoke(Object placed) {
            Object result = original.invoke(placed);
            try {
                View local = view.get();
                if (local == null) return result;
                View root = local.getRootView();
                coordinates = placed;
                BottomChrome chrome = BOTTOM_CHROME.computeIfAbsent(root, ignored -> new BottomChrome());
                chrome.witnessedPlacement = true;
                WeakReference<BottomBinding> previous = glass ? chrome.glass : chrome.regular;
                if (previous == null || previous.get() != this) {
                    WeakReference<BottomBinding> current = new WeakReference<>(this);
                    if (glass) chrome.glass = current;
                    else chrome.regular = current;
                }
                if (root instanceof ViewGroup host) {
                    for (FollowingTimelineThumb observer : chrome.observers.keySet()) observer.refreshBottomChrome(host);
                }
            } catch (RuntimeException | LinkageError ignored) {
                // This observer must not alter the outcome of stock navigation placement.
            }
            return result;
        }
    }

    private int actualBottomTop(View root, int origin) throws ReflectiveOperationException {
        BottomChrome chrome = BOTTOM_CHROME.get(root);
        if (chrome == null || !chrome.witnessedPlacement) return fallbackChromeBottom;
        int fallback = unclippedByChromeBottom;
        // Both can briefly coexist during mode changes. Neither detached nor clipped-out
        // navigation is a clip boundary. Use the more restrictive visible bound.
        return TimelineThumbGeometry.clipTrackBottom(fallback,
                chromeTop(chrome.regular, origin, fallback), chromeTop(chrome.glass, origin, fallback));
    }

    private int chromeTop(WeakReference<BottomBinding> ref, int origin, int fallback) throws ReflectiveOperationException {
        BottomBinding binding = ref == null ? null : ref.get();
        Object coords = binding == null ? null : binding.coordinates;
        if (coords == null || !Boolean.TRUE.equals(a.isAttached.invoke(coords))) return fallback;
        Object bounds = a.inWindow.invoke(null, coords, true);
        float top = a.top.getFloat(bounds), bottom = a.bottom.getFloat(bounds);
        return Float.isFinite(top) && Float.isFinite(bottom) && bottom > top
                ? Math.round(top) - origin : fallback;
    }

    private void refreshBottomChrome(ViewGroup host) {
        if (!alive || pending == null || overlayOwner != host || scrollbar == null) return;
        try {
            host.getLocationInWindow(windowOffset);
            int bottom = actualBottomTop(host, windowOffset[1]);
            if (bottom == visible.bottom) return;
            visible.bottom = bottom;
            if (bottom <= visible.top || !scrollbar.updateForDraw(host, visible, referenceTop, headerGuard, pending)) scrollbar.suppressPaint();
            queueViewUpdate();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            suspend();
        }
    }

    private void refreshTopChrome(ViewGroup host) {
        View local = localView.get();
        if (local == null || !alive || pending == null || scrollbar == null || overlayOwner != host) return;
        host.getLocationInWindow(windowOffset);
        int top = actualHeaderBottom(local, windowOffset[1], listClipTop);
        if (top == visible.top) return;
        long now = SystemClock.uptimeMillis();
        header.update(top, now);
        headerGuard = header.position(now);
        visible.top = top;
        if (visible.bottom <= top || !scrollbar.updateForDraw(host, visible, referenceTop, headerGuard, pending)) {
            scrollbar.suppressPaint();
        }
        if (header.animating(now)) requestRebaseFrame(local);
        queueViewUpdate();
    }

    private int actualHeaderBottom(View local, int origin, int fallback) {
        HeaderBinding binding = HOME_HEADER.get(local);
        Object header = binding == null ? null : binding.coordinates;
        if (header == null) return fallback;
        try {
            if (!Boolean.TRUE.equals(a.isAttached.invoke(header))) return fallback;
            Object bounds = a.inWindow.invoke(null, header, true);
            float top = a.top.getFloat(bounds), bottom = a.bottom.getFloat(bounds);
            return Float.isFinite(top) && Float.isFinite(bottom) && bottom > top
                    ? Math.max(fallback, Math.round(bottom) - origin) : fallback;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return fallback;
        }
    }

    private static final class HeaderBinding implements Function1<Object, Object>, View.OnAttachStateChangeListener {
        private final WeakReference<View> view;
        private Object coordinates;

        HeaderBinding(View view) { this.view = new WeakReference<>(view); }
        @Override public Object invoke(Object placed) { coordinates = placed; return null; }
        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) {
            coordinates = null;
            // Keep the same callback registered: Compose may reuse the node on reattach.
            if (this.view.get() != view) view.removeOnAttachStateChangeListener(this);
        }
    }

    private static final class HeaderAccess {
        final Method consume;
        final Object viewLocal;

        HeaderAccess(Class<?> composer) throws ReflectiveOperationException {
            ClassLoader loader = composer.getClassLoader();
            consume = composer.getMethod("m", Class.forName("androidx.compose.runtime.k2", false, loader));
            viewLocal = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt", false, loader)
                    .getField("f").get(null);
        }
    }

    /** Only called by the pinned native forward-delta arm that is about to consume zero. */
    public static void onBlockedForwardScroll(Object state) {
        if (!Looper.getMainLooper().isCurrentThread()) return;
        try {
            WeakReference<FollowingTimelineThumb> ref = LIVE_LISTS.get(state);
            FollowingTimelineThumb current = ref == null ? null : ref.get();
            if (current == null || !current.alive || current.failed || !current.loadedEnd || current.pending == null
                    || !SettingsRegistry.getBooleanOrDefault(ENABLED)) return;
            View local = current.localView.get();
            if (local == null || !local.isAttachedToWindow() || !local.isShown() || current.coords == null
                    || !Boolean.TRUE.equals(current.a.isAttached.invoke(current.coords))) return;
            current.pendingEdgeWake = true;
            current.queueViewUpdate();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Observation must not change the native scroll result.
        }
    }

    public static Function1<?, ?> placement(Function1<?, ?> draw) {
        return draw instanceof FollowingTimelineThumb ? ((FollowingTimelineThumb) draw).placement : null;
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) {
        switch (method.getName()) {
            case "f":
                PatchPathDiagnostics.hit(15);
                alive = true;
                LIVE_LISTS.put(state, new WeakReference<>(this));
                View mounted = localView.get();
                if (mounted != null) mounted.addOnAttachStateChangeListener(hostAttachment);
                return null;
            case "g":
            case "c":
                PatchPathDiagnostics.hit(16);
                alive = false;
                WeakReference<FollowingTimelineThumb> ref = LIVE_LISTS.get(state);
                if (ref != null && ref.get() == this) LIVE_LISTS.remove(state);
                View disposed = localView.get();
                if (disposed != null) disposed.removeOnAttachStateChangeListener(hostAttachment);
                clearNativeState();
                return null;
            case "equals": return args != null && args.length == 1 && proxy == args[0];
            case "hashCode": return System.identityHashCode(proxy);
            case "toString": return "Native Following scrollbar lifetime";
            default: throw new IllegalStateException("Unexpected Compose lifetime callback");
        }
    }

    private Object onPlacement(Object coordinates) {
        // Compose owns this node for the active scope. Keep it until a replacement or detach;
        // a weak coordinate handle may disappear without a new placement callback.
        PatchPathDiagnostics.hit(17);
        coords = coordinates;
        if (alive && scrollbar != null && pending != null) queueViewUpdate();
        return null; // The stock placement node ignores the Kotlin function result.
    }

    @Override public Object invoke(Object scope) {
        // Keep the host draw pass intact. The scrollbar itself is NEVER drawn on the Compose canvas.
        try {
            a.drawContent.invoke(scope);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException(cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Missing native timeline draw continuation", e);
        }
        PatchPathDiagnostics.hit(18);
        if (!alive || failed) return null;
        try {
            readMetrics();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            failed = true;
            PatchPathDiagnostics.hit(39);
            suspend();
        }
        return null;
    }

    private void readMetrics() throws ReflectiveOperationException {
        View local = localView.get();
        Object coordinates = coords;
        Object measure = a.measure.invoke(state);
        if (local == null || coordinates == null || measure == null) { PatchPathDiagnostics.sample(19, local == null ? 0 : 1, coordinates == null ? 0 : 1, measure == null ? 0 : 1); suspend(); return; }
        if (a.reversed.getBoolean(measure) || !isVertical(a.orientation.get(measure))) { PatchPathDiagnostics.hit(20); suspend(); return; }
        View root = local.getRootView();
        boolean coordinateAttached = Boolean.TRUE.equals(a.isAttached.invoke(coordinates));
        if (!(root instanceof ViewGroup) || !root.isAttachedToWindow() || !local.isAttachedToWindow()
                || !local.isShown() || !coordinateAttached) {
            if (PatchPathDiagnostics.isRecording()) {
                int hostFlags = (root instanceof ViewGroup ? 1 : 0) | (root.isAttachedToWindow() ? 2 : 0);
                int localFlags = (local.isAttachedToWindow() ? 1 : 0) | (local.isShown() ? 2 : 0);
                PatchPathDiagnostics.sample(21, hostFlags, localFlags, coordinateAttached ? 1 : 0);
            }
            suspend(); return;
        }
        Object clipped = a.inWindow.invoke(null, coordinates, true);
        float clipTop = a.top.getFloat(clipped), clipBottom = a.bottom.getFloat(clipped);
        if (!Float.isFinite(clipTop) || !Float.isFinite(clipBottom) || clipBottom <= clipTop) {
            PatchPathDiagnostics.hit(22); suspend(); return;
        }
        int start = a.viewportStart.getInt(measure), end = a.viewportEnd.getInt(measure);
        int before = Math.max(0, -start), after = Math.max(0, a.afterPadding.getInt(measure));
        root.getLocationInWindow(windowOffset);
        root.getLocationOnScreen(screenOffset);
        // Window and screen origins can differ. Use the actual list/window clip for the track;
        // padding affects scroll metrics, not the visible rectangle available for the thumb.
        root.getWindowVisibleDisplayFrame(windowFrame);
        int trackOrigin = Math.max(0, windowFrame.top - screenOffset[1]);
        listClipTop = Math.max(trackOrigin, Math.round(clipTop) - windowOffset[1]);
        int top = actualHeaderBottom(local, windowOffset[1], listClipTop);
        int listBottom = Math.min(Math.min(root.getHeight(), windowFrame.bottom - screenOffset[1]),
                Math.round(clipBottom) - windowOffset[1]);
        unclippedByChromeBottom = listBottom;
        // Before either real bottom placement has been seen, keep the old conservative
        // content-reservation boundary rather than exposing a potentially covered edge.
        Object raw = a.inWindow.invoke(null, coordinates, false);
        float rawBottom = a.bottom.getFloat(raw);
        fallbackChromeBottom = Float.isFinite(rawBottom)
                ? Math.min(listBottom, Math.round(rawBottom) - windowOffset[1] - after) : listBottom;
        int bottom = actualBottomTop(root, windowOffset[1]);
        if (bottom <= top) { PatchPathDiagnostics.sample(23, top, bottom, root.getHeight()); suspend(); return; }
        // Chrome can change the clip independently from scroll position. For metrics, use
        // the lazy list's own padded viewport, not the screen clip moving over it.
        int effectiveStart = start + before;
        int effectiveEnd = end - after;
        if (effectiveEnd <= effectiveStart) { PatchPathDiagnostics.sample(23, effectiveStart, effectiveEnd, bottom - top); suspend(); return; }

        List<?> rows = (List<?>) a.visibleItems.get(measure);
        int total = a.total.getInt(measure);
        int first = Integer.MAX_VALUE, last = -1;
        long from = 0, to = 0, firstSize = 0, lastStart = 0, lastSize = 0;
        ArrayList<FollowingThumbMotion.Row> anchors = new ArrayList<>(Math.min(rows.size(), FollowingThumbMotion.LIMIT + 1));
        for (Object item : rows) {
            if (!a.itemType.isInstance(item)) continue;
            int row = (Integer) a.index.invoke(item), offset = a.itemOffset.getInt(item), size = (Integer) a.extent.invoke(item);
            long rowBottom = (long) offset + size;
            if (row < 0 || row >= total || size <= 0 || rowBottom <= effectiveStart || offset >= effectiveEnd) continue;
            if (anchors.size() <= FollowingThumbMotion.LIMIT)
                anchors.add(new FollowingThumbMotion.Row(a.key.invoke(item), row, offset, size));
            if (row < first) { first = row; from = offset; firstSize = size; }
            if (row > last) { last = row; to = rowBottom; lastStart = offset; lastSize = size; }
        }
        if (last < 0) { PatchPathDiagnostics.hit(24); suspend(); return; }
        double head = first + Math.min(1d, Math.max(0d, (double) (effectiveStart - from) / firstSize));
        FollowingThumbMotion.Change delta = motion.read(measure,
                new FollowingThumbMotion.Sample(anchors, total, effectiveStart, effectiveEnd, first, head),
                a.consumed.getFloat(measure));
        // This flag belongs to the same snapshot as count, row bounds, and viewport.
        boolean canScrollForward = a.canScrollForward.getBoolean(measure);
        TimelineThumbGeometry.Metrics rawMetrics = TimelineThumbGeometry.recyclerMetrics(total, first, last,
                from, to, effectiveStart, effectiveEnd);
        if (rawMetrics == null) {
            PatchPathDiagnostics.hit(25);
            if (TimelineThumbGeometry.isExactFit(total, first, last, from, to,
                    effectiveStart, effectiveEnd, canScrollForward)) parkExactFit();
            else suspend();
            return;
        }
        PatchPathDiagnostics.sample(26, rawMetrics.range, rawMetrics.extent, rawMetrics.offset);
        boolean wake = delta.wake();
        if (wake) PatchPathDiagnostics.hit(27);
        loadedEnd = !canScrollForward;
        if (!loadedEnd) pendingEdgeWake = false;
        // Keep raw stock-style diagnostics comparable to earlier releases. Only the native
        // View's presentation is stabilized; the real list state and motion stay untouched.
        TimelineThumbGeometry.Metrics measured = TimelineThumbGeometry.forLoadedViewport(rawMetrics, canScrollForward);
        PatchPathDiagnostics.sample(74, total, measured.extent, measured.offset);
        long now = SystemClock.uptimeMillis();
        double measuredProgress = TimelineThumbGeometry.loadedProgress(total, first, from, firstSize,
                last, lastStart, lastSize, effectiveStart, effectiveEnd);
        TimelineThumbGeometry.Metrics metrics = presentation.measure(rawMetrics, total, first,
                effectiveEnd - effectiveStart, measuredProgress, first == 0 && from >= effectiveStart,
                !canScrollForward, delta,
                first == 0 ? Math.max(0, effectiveStart - from) : Double.POSITIVE_INFINITY,
                last == total - 1 ? Math.max(0, to - effectiveEnd) : Double.POSITIVE_INFINITY, readNativeScrollActive(), now);
        if (!wake && scrollbar == null && !pendingWake && !loadedEnd) return;
        header.update(top, now);
        int newGuard = header.position(now);
        if (presentation.needsAnimationFrame(now) || header.animating(now)) requestRebaseFrame(local);
        ViewGroup host = (ViewGroup) root;
        int right = host.getWidth();
        if (right <= 0) { suspend(); return; }
        if (!wake && pending != null && pending.range == metrics.range && pending.extent == metrics.extent
                && pending.offset == metrics.offset && pending.presentationEpoch == metrics.presentationEpoch
                && pending.positionAge == metrics.positionAge && pending.extentAge == metrics.extentAge
                && visible.top == top && headerGuard == newGuard && visible.bottom == bottom
                && visible.right == right && referenceTop == trackOrigin && overlayOwner == host) return;
        referenceTop = trackOrigin;
        headerGuard = newGuard;
        visible.set(0, top, right, bottom);
        // Paint the damped first append frame immediately when old/new geometry intersects.
        // Hide a cached pose only if the old View cannot safely paint the current bounds.
        if (scrollbar != null) {
            if (overlayOwner != host || !scrollbar.updateForDraw(host, visible, referenceTop, headerGuard, metrics)) {
                scrollbar.suppressPaint();
            }
        }
        pending = metrics;
        pendingWake |= wake;
        // Seed an exhausted measurement for a later real blocked attempt, without mounting a
        // visible thumb or waking Android merely because the end was measured.
        if (scrollbar != null || pendingWake || pendingEdgeWake) queueViewUpdate();
    }

    private void onThumbPaint(NativeFollowingScrollbar child, TimelineThumbGeometry.Metrics painted, boolean drawn) {
        if (scrollbar != child) return;
        long now = SystemClock.uptimeMillis();
        presentation.onPaint(painted, drawn, now);
        View local = localView.get();
        if (local != null && presentation.needsAnimationFrame(now)) requestRebaseFrame(local);
    }

    private void requestRebaseFrame(View local) {
        if (rebaseFrameQueued || scrollbar == null || !local.isAttachedToWindow()) return;
        rebaseFrameQueued = true;
        local.postOnAnimation(rebaseFrame);
    }

    private void advanceRebase() {
        rebaseFrameQueued = false;
        View local = localView.get();
        if (!alive || pending == null || local == null || !local.isAttachedToWindow()
                || scrollbar == null || overlayOwner == null) return;
        long now = SystemClock.uptimeMillis();
        presentation.observeScrollActive(readNativeScrollActive());
        TimelineThumbGeometry.Metrics next = presentation.frame(now);
        int newGuard = header.position(now);
        if (next.offset != pending.offset || next.extent != pending.extent || headerGuard != newGuard
                || next.positionAge != pending.positionAge || next.extentAge != pending.extentAge) {
            pending = next;
            headerGuard = newGuard;
            if (scrollbar.updateForDraw(overlayOwner, visible, referenceTop, headerGuard, next)) {
                overlayOwner.postInvalidateOnAnimation();
            } else {
                scrollbar.suppressPaint();
                queueViewUpdate();
            }
        }
        // Keep a visible-paint heartbeat during the quiet hold, even when rounding means
        // the requested pixels do not change. A faded draw turns the heartbeat off.
        else if (presentation.needsAnimationFrame(now)) {
            scrollbar.invalidate();
            overlayOwner.postInvalidateOnAnimation();
        }
        // Repaint the existing Android fade; no awakenScrollBars call for count alone.
        if (presentation.needsAnimationFrame(now) || header.animating(now)) requestRebaseFrame(local);
    }

    private boolean readNativeScrollActive() {
        try { return Boolean.TRUE.equals(a.isScrollInProgress.invoke(state)); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { return false; }
    }

    private void cancelRebaseFrame() {
        View local = localView.get();
        if (local != null) local.removeCallbacks(rebaseFrame);
        rebaseFrameQueued = false;
    }

    private void suspend() {
        motion.reset();
        parkExactFit();
    }

    /** Hide the exact-fit bar, retaining only the native observer's row history. */
    private void parkExactFit() {
        cancelRebaseFrame();
        presentation.interrupt();
        header.reset();
        pending = null;
        pendingWake = pendingEdgeWake = loadedEnd = false;
        if (scrollbar != null) {
            scrollbar.suppressPaint();
            queueViewUpdate();
        }
    }

    private void queueViewUpdate() {
        if (localView.get() == null || enqueued) return;
        PatchPathDiagnostics.hit(28);
        enqueued = true;
        // A looper post does not sit in a detached View's run queue until it reattaches.
        if (!MAIN.post(updateOnMain)) enqueued = false;
    }

    private void applyViewUpdate() {
        enqueued = false;
        View view = localView.get();
        View root = view == null ? null : view.getRootView();
        if (!alive || failed || pending == null || !(root instanceof ViewGroup) || !root.isAttachedToWindow()
                || !view.isAttachedToWindow() || !view.isShown()) {
            PatchPathDiagnostics.hit(29); removeView(); return;
        }
        ViewGroup host = (ViewGroup) root;
        TwitterTheme theme = TwitterTheme.fromContext(view.getContext());
        try {
            if (visible.bottom <= visible.top) {
                if (scrollbar != null) scrollbar.suppressPaint();
                pendingWake = pendingEdgeWake = false;
                return;
            }
            if (scrollbar != null && overlayOwner != root) removeView();
            if (scrollbar != null && mode != theme) {
                // Recolor in place. Replacing the View would discard Android's current fade.
                scrollbar.setDarkThumb(theme.isDark());
                mode = theme;
            }
            if (scrollbar == null) {
                scrollbar = NativeFollowingScrollbar.create(host, view.getContext(), theme, this::onThumbPaint);
                PatchPathDiagnostics.hit(30);
                overlayOwner = host;
                mode = theme;
                host.getOverlay().add(scrollbar);
                BOTTOM_CHROME.computeIfAbsent(host, ignored -> new BottomChrome()).observers.put(this, true);
                host.getViewTreeObserver().addOnPreDrawListener(chromePreDraw);
                PatchPathDiagnostics.hit(31);
            }
            long now = SystemClock.uptimeMillis();
            // A root remount canceled the old View's loop. Apply the current pose to the
            // replacement and restart the loop here even if Compose never draws the list again.
            presentation.observeScrollActive(readNativeScrollActive());
            pending = presentation.frame(now);
            scrollbar.show(host, visible, referenceTop, headerGuard, pending, pendingWake || (loadedEnd && pendingEdgeWake));
            pendingWake = pendingEdgeWake = false;
            if (presentation.needsAnimationFrame(now) || header.animating(now)) requestRebaseFrame(view);
        } catch (RuntimeException | LinkageError ignored) {
            PatchPathDiagnostics.hit(38); failed = true;
            removeView();
        }
    }

    private void clearNativeState() {
        cancelRebaseFrame();
        presentation.reset();
        header.reset();
        coords = null;
        pending = null;
        pendingWake = pendingEdgeWake = loadedEnd = false;
        motion.reset();
        MAIN.removeCallbacks(updateOnMain);
        enqueued = false;
        // Capture only the old View. Reattachment may mount a new one before this runs.
        NativeFollowingScrollbar stale = scrollbar;
        ViewGroup oldRoot = overlayOwner;
        scrollbar = null;
        overlayOwner = null;
        mode = null;
        if (stale != null && oldRoot != null) {
            stopObservingChrome(oldRoot);
            stale.suppressPaint();
            MAIN.post(() -> removeOverlay(oldRoot, stale));
        }
    }

    private void stopObservingChrome(ViewGroup root) {
        BottomChrome chrome = BOTTOM_CHROME.get(root);
        if (chrome != null) chrome.observers.remove(this);
        var observer = root.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(chromePreDraw);
    }

    private void removeView() {
        cancelRebaseFrame();
        if (scrollbar != null && overlayOwner != null) {
            stopObservingChrome(overlayOwner);
            removeOverlay(overlayOwner, scrollbar);
        }
        scrollbar = null;
        overlayOwner = null;
        mode = null;
    }

    private static void removeOverlay(ViewGroup root, NativeFollowingScrollbar child) {
        try { root.getOverlay().remove(child); }
        catch (RuntimeException | LinkageError ignored) { /* The old root may already be disposed. */ }
    }

    private static boolean isVertical(Object orientation) {
        return orientation instanceof Enum<?> && "Vertical".equals(((Enum<?>) orientation).name());
    }

    private static final class Access {
        final Class<?> observer, itemType;
        final Method start, end, get, update, consume, drawContent, measure, index, key, extent, isAttached, inWindow, isScrollInProgress;
        final Field visibleItems, viewportStart, viewportEnd, total, reversed, orientation, itemOffset, afterPadding, canScrollForward, consumed, top, bottom;
        final Object viewLocal;

        Access(Class<?> composer, Class<?> state) throws ReflectiveOperationException {
            ClassLoader loader = composer.getClassLoader();
            observer = Class.forName("androidx.compose.runtime.y2", false, loader);
            observer.getMethod("c"); observer.getMethod("f"); observer.getMethod("g");
            start = composer.getMethod("n0", int.class);
            end = composer.getMethod("u", boolean.class);
            get = composer.getMethod("Y");
            update = composer.getMethod("y0", Object.class);
            consume = composer.getMethod("m", Class.forName("androidx.compose.runtime.k2", false, loader));
            viewLocal = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt", false, loader).getField("f").get(null);
            drawContent = Class.forName("androidx.compose.ui.node.k0", false, loader).getMethod("a");
            Class<?> coords = Class.forName("androidx.compose.ui.layout.h0", false, loader);
            // Pinned LayoutCoordinates.K() checks the attached modifier node. d() is an
            // unrelated layout flag; the framework itself uses K() to validate bounds reads.
            isAttached = coords.getMethod("K");
            inWindow = Class.forName("androidx.compose.ui.layout.n", false, loader).getMethod("g", coords, boolean.class);
            top = inWindow.getReturnType().getField("b");
            bottom = inWindow.getReturnType().getField("d");
            measure = state.getMethod("h");
            isScrollInProgress = state.getMethod("a");
            Class<?> metrics = measure.getReturnType();
            visibleItems = metrics.getField("n");
            viewportStart = metrics.getField("o");
            viewportEnd = metrics.getField("p");
            total = metrics.getField("q");
            reversed = metrics.getField("r");
            orientation = metrics.getField("s");
            afterPadding = metrics.getField("t");
            canScrollForward = metrics.getField("c");
            // Native LazyListState.g subtracts this exact snapshot's consumption from scrollToBeConsumed.
            consumed = metrics.getField("d");
            itemType = Class.forName("androidx.compose.foundation.lazy.y", false, loader);
            index = itemType.getMethod("getIndex");
            key = itemType.getMethod("getKey");
            itemOffset = itemType.getField("p");
            extent = itemType.getMethod("a");
        }
    }
}

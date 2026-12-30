package app.morphe.extension.newx.timeline;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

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
    // Chrome may fully cover a still-valid list; retain its committed geometry and metrics.
    private final Rect listBounds = new Rect();
    private final Rect measuredListBounds = new Rect();
    private int railBottom, measuredRailBottom;
    private final FollowingThumbPaging paging = new FollowingThumbPaging();
    private int anchorFirst = -1, anchorLast = -1;
    private Object anchorFirstKey, anchorLastKey;
    private WeakReference<ViewGroup> pagingHost;
    private final FollowingThumbHeader headerGuard = new FollowingThumbHeader();
    private final Rect windowFrame = new Rect();
    private final int[] windowOffset = new int[2], screenOffset = new int[2];
    private Object coords;
    // Only a real Following measurement can commit geometry for these exact owners.
    private Object snapshotCoords;
    private ViewGroup snapshotHost;
    private NativeFollowingScrollbar scrollbar;
    private BottomHold bottomHold = new FollowingThumbBottomHold();
    private NativeFollowingScrollbar.BottomWitness attemptedBottom;
    private long lastNativeInteraction = Long.MIN_VALUE / 2;
    private boolean rootUncovered, rootClipRefresh, rasterTraversalOpen;
    private record ClipWake(ViewGroup host, Object coordinates) {}
    private ClipWake clipWake;
    private Rect observedRootClip;
    private long rasterTraversal;
    private final Runnable closeRasterTraversal = () -> rasterTraversalOpen = false;

    interface BottomHold {
        boolean start(NativeFollowingScrollbar source, View root, NativeFollowingScrollbar.BottomWitness witness,
                      java.util.function.BooleanSupplier eligible, Runnable accepted);
        void noteDraw(NativeFollowingScrollbar source, NativeFollowingScrollbar.BottomWitness witness, long traversal);
        void cancel();
    }

    private ViewGroup overlayOwner;
    private TwitterTheme mode;
    private boolean alive, enqueued, pendingWake, failed;
    private TimelineThumbGeometry.Metrics pending;
    private final Runnable updateOnMain = this::applyViewUpdate;
    private int lastWindowVisibility = View.GONE;
    private final Consumer<ViewGroup> lateChromePlacement = this::applyChromePlacement;
    private final ViewTreeObserver.OnPreDrawListener chromePreDraw = this::beforeRootDraw;

    private boolean beforeRootDraw() {
        ViewGroup host = overlayOwner;
        if (host == null || scrollbar == null) return true;
        Rect clip = host.getClipBounds();
        if (rootClipRefresh || !java.util.Objects.equals(observedRootClip, clip)) {
            ClipWake input = pendingClipWake(host);
            rootClipRefresh = false;
            observedRootClip = clip;
            // A property-only root clip change can invalidate viewport geometry
            // without causing a new Compose draw. Discard the old generation's
            // paint evidence and place using a fresh registered list measurement.
            invalidateSnapshot();
            try {
                readMetrics();
                if (input != null && input.host() == snapshotHost && input.coordinates() == snapshotCoords
                        && visible.bottom > visible.top && attachedSnapshot(localView.get(), host)
                        && visibleInHost(localView.get(), host) && SettingsRegistry.getBooleanOrDefault(ENABLED)) {
                    // Preserve the actual queued stock input for the same owner.
                    // The property change itself never awakens the scrollbar.
                    pendingWake = true;
                    queueViewUpdate();
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                invalidateSnapshot();
            }
        }
        applyChromePlacement(host);
        NativeFollowingScrollbar source = scrollbar;
        boolean uncovered = source != null && rootAllowsBottom(host, source);
        if (!uncovered && rootUncovered) bottomHold.cancel();
        if (uncovered && !rootUncovered) {
            // The overlay may have reused its cache while masked. Request a
            // fresh raster on this traversal without awakening platform fade.
            attemptedBottom = null;
            source.invalidate();
        }
        rootUncovered = uncovered;
        rasterTraversalOpen = uncovered;
        if (uncovered) {
            rasterTraversal++;
            MAIN.removeCallbacks(closeRasterTraversal);
            MAIN.postAtFrontOfQueue(closeRasterTraversal);
        }
        return true;
    }
    private Runnable stopWindowVisibility;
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
            Object local = viewFrom(composer, a.consume, a.viewLocal);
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
            Object local = viewFrom(composer, helper.consume, helper.viewLocal);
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
            Object local = viewFrom(composer, helper.consume, helper.viewLocal);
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
        final ChromePlacementObservers observers = new ChromePlacementObservers();
    }

    static final class ChromePlacementObservers {
        private final WeakHashMap<Consumer<ViewGroup>, Boolean> observers = new WeakHashMap<>();
        void add(Consumer<ViewGroup> observer) { observers.put(observer, true); }
        void remove(Consumer<ViewGroup> observer) { observers.remove(observer); }
        void placed(ViewGroup host) {
            for (Consumer<ViewGroup> observer : observers.keySet()) observer.accept(host);
        }
    }

    private static void notifyChromePlacement(View root, BottomChrome chrome) {
        if (root instanceof ViewGroup host && chrome != null) chrome.observers.placed(host);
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
                WeakReference<BottomBinding> previous = glass ? chrome.glass : chrome.regular;
                if (previous == null || previous.get() != this) {
                    var next = new WeakReference<>(this);
                    if (glass) chrome.glass = next;
                    else chrome.regular = next;
                }
                notifyChromePlacement(root, chrome);
            } catch (RuntimeException | LinkageError ignored) {
                // This observer must not alter the outcome of stock navigation placement.
            }
            return result;
        }
    }

    static boolean visibleInHost(View local, ViewGroup host) {
        return local != null && host != null && local.getRootView() == host && host.isAttachedToWindow()
                && local.isAttachedToWindow() && local.isShown() && local.getWindowVisibility() == View.VISIBLE;
    }

    private boolean registered() {
        var current = LIVE_LISTS.get(state);
        return alive && !failed && current != null && current.get() == this;
    }

    private boolean attachedSnapshot(View local, ViewGroup host) throws ReflectiveOperationException {
        return host != null && snapshotCoords != null && snapshotCoords == coords && snapshotHost == host
                && local != null && local.isAttachedToWindow() && host.isAttachedToWindow()
                && local.getRootView() == host && registered()
                && Boolean.TRUE.equals(a.isAttached.invoke(snapshotCoords));
    }

    private ClipWake pendingClipWake(ViewGroup host) {
        if (pendingWake && snapshotHost == host && snapshotCoords == coords && coords != null) {
            return new ClipWake(host, coords);
        }
        return clipWake;
    }

    private boolean readySnapshot(View local, ViewGroup host) throws ReflectiveOperationException {
        if (!attachedSnapshot(local, host)) {
            invalidateSnapshot();
        } else if (!visibleInHost(local, host)) {
            hidePaint();
        } else if (!readListGeometry(host, snapshotCoords, local)
                || !listBounds.equals(measuredListBounds) || railBottom != measuredRailBottom) {
            // Compose can move an attached coordinator in place. The old list measurement
            // must not be used to paint over a different viewport, even if its identity matches.
            // Retain a root-property refresh even if the clip changes again before pre-draw.
            if (host == overlayOwner && !java.util.Objects.equals(observedRootClip, host.getClipBounds())) {
                clipWake = pendingClipWake(host);
                rootClipRefresh = true;
            }
            invalidateSnapshot();
        } else {
            return true;
        }
        return false;
    }

    private void applyChromePlacement(ViewGroup host) {
        if (host == null || host != overlayOwner || scrollbar == null) return;
        View local = localView.get();
        try {
            if (!readySnapshot(local, host)) return;
            updateChromeIntersection(local, host, windowOffset[1]);
            if (visible.bottom <= visible.top) {
                scrollbar.suppressPaint();
            } else {
                // The root paints its ViewGroupOverlay after drawing ordinary children.
                // Updating the already attached overlay here also catches placement
                // that happened during those children, after root pre-draw ran.
                scrollbar.place(host, visible, visibleMetrics(local));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            invalidateSnapshot();
        }
    }

    private void updateChromeIntersection(View local, ViewGroup host, int origin) throws ReflectiveOperationException {
        long now = SystemClock.uptimeMillis();
        int header = actualHeaderBottom(local, origin, listBounds.top);
        headerGuard.update(header, now);
        int top = Math.max(header, headerGuard.position(now));
        int width = NativeFollowingScrollbar.thickness(local.getResources());
        int left = host.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? listBounds.left : listBounds.right - width;
        int bottom = railBottom;
        BottomChrome chrome = BOTTOM_CHROME.get(host);
        if (chrome != null) {
            bottom = Math.min(occludedBottom(chrome.regular, origin, left, width),
                    occludedBottom(chrome.glass, origin, left, width));
        }
        // A floating navigation pill away from this strip must not shorten it. If
        // actual chrome intersects this strip or the system reserves pixels, clip there.
        visible.set(listBounds.left, top, listBounds.right,
                top >= listBounds.bottom || bottom - top <= 2 * width ? top : bottom);
        if (headerGuard.animating(now)) host.postInvalidateOnAnimation();
    }

    private int occludedBottom(WeakReference<BottomBinding> ref, int origin, int railLeft, int width)
            throws ReflectiveOperationException {
        BottomBinding binding = ref == null ? null : ref.get();
        Object coords = binding == null ? null : binding.coordinates;
        if (coords == null || !Boolean.TRUE.equals(a.isAttached.invoke(coords))) return railBottom;
        Object bounds = a.inWindow.invoke(null, coords, true);
        float top = a.top.getFloat(bounds), bottom = a.bottom.getFloat(bounds);
        float left = a.left.getFloat(bounds) - windowOffset[0], right = a.right.getFloat(bounds) - windowOffset[0];
        if (!Float.isFinite(top) || !Float.isFinite(bottom) || !Float.isFinite(left) || !Float.isFinite(right)
                || bottom <= top || right <= left || left >= railLeft + width || right <= railLeft
                || bottom - origin <= listBounds.top) return railBottom;
        return Math.min(railBottom, (int) Math.floor(top) - origin);
    }

    private TimelineThumbGeometry.Metrics visibleMetrics(View local) {
        if (pending == null) return null;
        return TimelineThumbGeometry.stableTrackPose(pending, Math.max(0, windowFrame.top - screenOffset[1]),
                visible.top, visible.top, visible.bottom, visible.top, visible.bottom,
                NativeFollowingScrollbar.thickness(local.getResources()));
    }

    private void onHostWindowVisibility(int visibility) {
        int previous = lastWindowVisibility;
        lastWindowVisibility = visibility;
        if (visibility != View.VISIBLE) {
            pendingWake = false;
            clipWake = null;
            if (scrollbar != null) scrollbar.invalidateBottomWitness();
            return;
        }
        View local = localView.get();
        if (previous == View.VISIBLE || !alive || failed || scrollbar == null || overlayOwner == null
                || local == null || local.getRootView() != overlayOwner || !local.isAttachedToWindow()
                || !local.isShown()) return;
        try {
            // This is the real window event, not permission to paint saved geometry.
            if (registered() && SettingsRegistry.getBooleanOrDefault(ENABLED)) scrollbar.onHostWindowBecameVisible();
        } catch (RuntimeException | LinkageError ignored) {
            // An overlay must not interfere with normal window visibility dispatch.
        }
    }

    private void observeHostWindow(ViewGroup host, ViewTreeObserver observer) {
        if (Build.VERSION.SDK_INT >= 34) {
            stopWindowVisibility = WindowVisibilityApi34.observe(observer, this::onHostWindowVisibility);
        } else if (host instanceof FrameLayout) {
            // Older Android has no public window-visibility listener. DecorView is a
            // FrameLayout. A zero-size ordinary child receives the real window signal
            // without being an overlay, drawing, taking focus, or receiving input.
            WindowVisibilityWitness witness = new WindowVisibilityWitness(host.getContext(), this::onHostWindowVisibility);
            host.addView(witness, new FrameLayout.LayoutParams(0, 0));
            stopWindowVisibility = () -> {
                witness.stop();
                MAIN.post(() -> {
                    if (witness.getParent() == host) host.removeView(witness);
                });
            };
        }
    }

    @RequiresApi(34)
    private static final class WindowVisibilityApi34 {
        static Runnable observe(ViewTreeObserver observer, IntConsumer callback) {
            ViewTreeObserver.OnWindowVisibilityChangeListener listener = callback::accept;
            observer.addOnWindowVisibilityChangeListener(listener);
            return () -> {
                if (observer.isAlive()) observer.removeOnWindowVisibilityChangeListener(listener);
            };
        }
    }

    static final class WindowVisibilityWitness extends View {
        private IntConsumer callback;

        WindowVisibilityWitness(Context context, IntConsumer callback) {
            super(context);
            this.callback = callback;
            setFocusable(false);
            setClickable(false);
            setWillNotDraw(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (callback != null) callback.accept(visibility);
        }

        void stop() { callback = null; }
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
        @Override public Object invoke(Object placed) {
            coordinates = placed;
            View local = view.get();
            if (local != null) {
                View root = local.getRootView();
                notifyChromePlacement(root, BOTTOM_CHROME.get(root));
            }
            return null;
        }
        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) {
            coordinates = null;
            // Keep the same callback registered: Compose may reuse the node on reattach.
            if (this.view.get() != view) view.removeOnAttachStateChangeListener(this);
        }
    }

    /**
     * "isAttached|measured row class|observer class|remembered|forgotten|abandoned|read|write|
     * bounds left|top|right|bottom|
     * start group|end group|CompositionLocal read|
     * drawContent|LayoutCoordinates class|bounds-in-window class|its method|
     * visible rows|viewport start|end|item count|reversed|orientation|end padding",
     * set by the patch because X renames them per build.
     */
    private static String hostNames() {
        return "K|androidx.compose.foundation.lazy.y|androidx.compose.runtime.y2|f|g|c|Y|y0|a|b|c|d|n0|u|m|a"
                + "|androidx.compose.ui.layout.h0|androidx.compose.ui.layout.n|g|n|o|p|q|r|s|t";
    }

    private static volatile Object foundViewLocal;

    /** The Android View local is lettered differently between builds, so it is told by its value. */
    private static Object viewFrom(Object composer, Method consume, Object guess)
            throws ReflectiveOperationException {
        Object known = foundViewLocal;
        Object value = consume.invoke(composer, known != null ? known : guess);
        if (known != null || value instanceof View) return value;
        Class<?> holder = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt",
                false, composer.getClass().getClassLoader());
        for (Field field : holder.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType() != guess.getClass()) continue;
            field.setAccessible(true);
            Object local = field.get(null);
            Object candidate = consume.invoke(composer, local);
            if (candidate instanceof View) {
                foundViewLocal = local;
                return candidate;
            }
        }
        return value;
    }

    /** CompositionLocal reads; the local's base class is renamed per build. */
    private static Method contextRead(Class<?> composer, Object local) throws NoSuchMethodException {
        Method read = null;
        for (Method method : composer.getMethods()) {
            if (method.getName().equals(hostNames().split("\\|")[14]) && method.getParameterTypes().length == 1
                    && method.getParameterTypes()[0].isInstance(local)) {
                if (read != null) throw new NoSuchMethodException("Composer CompositionLocal read is ambiguous");
                read = method;
            }
        }
        if (read == null) throw new NoSuchMethodException("Composer CompositionLocal read");
        return read;
    }

    private static final class HeaderAccess {
        final Method consume;
        final Object viewLocal;

        HeaderAccess(Class<?> composer) throws ReflectiveOperationException {
            ClassLoader loader = composer.getClassLoader();
            viewLocal = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt", false, loader)
                    .getField("f").get(null);
            consume = contextRead(composer, viewLocal);
        }
    }

    /** Actual native attempt, including a fractional or blocked delta. No list mutation. */
    public static void onScrollAttempt(Object state, float delta) {
        // The stock LazyList callback uses positive internal deltas for backward
        // movement. Invalidate before coalescing, even if the request is blocked:
        // a retreat and return can otherwise share one measurement and one draw.
        if (delta != 0 && Float.isFinite(delta)) noteScroll(state, false, delta > 0, delta);
    }

    /** Also called by the verified requestScrollToItem method on the pinned host. */
    public static void onProgrammaticScroll(Object state) { noteScroll(state, true, false, 0); }

    private static void noteScroll(Object state, boolean seek, boolean backward, float delta) {
        if (!Looper.getMainLooper().isCurrentThread()) return;
        try {
            WeakReference<FollowingTimelineThumb> ref = LIVE_LISTS.get(state);
            FollowingTimelineThumb current = ref == null ? null : ref.get();
            if (current == null || !current.registered() || !SettingsRegistry.getBooleanOrDefault(ENABLED)) return;
            View local = current.localView.get();
            if (local == null || !local.isAttachedToWindow() || !local.getRootView().isAttachedToWindow()) return;
            FollowingJumpDiagnostics.input(seek, delta);
            // Stock input revokes completed or pending bottom evidence even
            // between a root clip invalidating paint and the next live snapshot.
            if (seek) current.resetPaging();
            if (backward) current.paging.retreat();
            if (seek || backward) {
                if (current.scrollbar != null) current.scrollbar.invalidateBottomWitness();
                current.bottomHold.cancel();
                current.attemptedBottom = null;
            }
            // Painting and waking still need a valid, visible snapshot.
            ViewGroup host = current.snapshotHost;
            if (host == null) return;
            if (!current.attachedSnapshot(local, host)) { current.invalidateSnapshot(); return; }
            if (!visibleInHost(local, host)) { current.hidePaint(); return; }
            // After an idle gap, a new stock interaction can retry a missed
            // hold even if the held frontier quantizes both poses to the end.
            // Continuous fling deltas do not replenish the hold budget.
            long now = SystemClock.uptimeMillis();
            if (now - current.lastNativeInteraction >= 300) current.attemptedBottom = null;
            current.lastNativeInteraction = now;
            // The deduped queued update verifies live geometry before both paint and wake.
            current.pendingWake = true;
            PatchPathDiagnostics.hit(27);
            current.queueViewUpdate();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Observation must not change the native scroll result.
        }
    }

    public static Function1<?, ?> placement(Function1<?, ?> draw) {
        return draw instanceof FollowingTimelineThumb ? ((FollowingTimelineThumb) draw).placement : null;
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) {
        String[] names = hostNames().split("\\|");
        String name = method.getName();
        String callback = args != null ? name : name.equals(names[3]) ? "remembered"
                : name.equals(names[4]) || name.equals(names[5]) ? "released" : name;
        switch (callback) {
            case "remembered":
                PatchPathDiagnostics.hit(15);
                alive = true;
                var previous = LIVE_LISTS.put(state, new WeakReference<>(this));
                FollowingTimelineThumb displaced = previous == null ? null : previous.get();
                // Registration can change after root pre-draw, before Overlay draws cached pixels.
                if (displaced != null && displaced != this) displaced.invalidateSnapshot();
                View mounted = localView.get();
                if (mounted != null) mounted.addOnAttachStateChangeListener(hostAttachment);
                return null;
            case "released":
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
        if (coords != coordinates) {
            // Neither an active nor a held scroll wake crosses a placement
            // replacement. A -> B -> A is still a different ownership history.
            clipWake = null;
            pendingWake = false;
            if (coords != null) resetPaging();
        }
        coords = coordinates;
        if (snapshotHost == null) return null;
        try {
            if (readySnapshot(localView.get(), snapshotHost) && scrollbar != null) queueViewUpdate();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            invalidateSnapshot();
        }
        return null; // The stock placement node ignores the Kotlin function result.
    }

    @Override public Object invoke(Object scope) {
        // Keep the host draw pass intact. The scrollbar itself is NEVER drawn on the Compose canvas.
        try {
            drawContent(scope);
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
            invalidateSnapshot();
        }
        return null;
    }

    private boolean readListGeometry(ViewGroup host, Object coordinates, View local)
            throws ReflectiveOperationException {
        Object clipped = a.inWindow.invoke(null, coordinates, true);
        float clipTop = a.top.getFloat(clipped), clipBottom = a.bottom.getFloat(clipped);
        float clipLeft = a.left.getFloat(clipped), clipRight = a.right.getFloat(clipped);
        if (!Float.isFinite(clipTop) || !Float.isFinite(clipBottom) || clipBottom <= clipTop
                || !Float.isFinite(clipLeft) || !Float.isFinite(clipRight) || clipRight <= clipLeft) {
            PatchPathDiagnostics.hit(22); return false;
        }
        host.getLocationInWindow(windowOffset);
        host.getLocationOnScreen(screenOffset);
        // Use the actual list/window clip, before the independently moving chrome clamp.
        host.getWindowVisibleDisplayFrame(windowFrame);
        // The root's rectangular compositor clip is separate from the overlay layer.
        Rect rootClip = host.getClipBounds();
        int rootTop = rootClip == null ? 0 : Math.max(0, rootClip.top);
        int rootBottom = rootClip == null ? host.getHeight() : Math.min(host.getHeight(), rootClip.bottom);
        int rootLeft = rootClip == null ? 0 : Math.max(0, rootClip.left);
        int rootRight = rootClip == null ? host.getWidth() : Math.min(host.getWidth(), rootClip.right);
        int top = Math.max(Math.max(rootTop, windowFrame.top - screenOffset[1]), Math.round(clipTop) - windowOffset[1]);
        int bottom = Math.min(Math.min(rootBottom, windowFrame.bottom - screenOffset[1]),
                Math.round(clipBottom) - windowOffset[1]);
        if (bottom <= top) { PatchPathDiagnostics.sample(23, top, bottom, host.getHeight()); return false; }
        // The display frame can change on X independently of both Compose and root bounds.
        int left = Math.max(Math.max(rootLeft, windowFrame.left - screenOffset[0]),
                Math.round(clipLeft) - windowOffset[0]);
        int right = Math.min(Math.min(rootRight, windowFrame.right - screenOffset[0]),
                Math.round(clipRight) - windowOffset[0]);
        if (right - left < NativeFollowingScrollbar.thickness(local.getResources())) return false;
        measuredRailBottom = Math.min(rootBottom, windowFrame.bottom - screenOffset[1]);
        measuredListBounds.set(left, top, right, bottom);
        return true;
    }

    private static long excludedPrefix(long coordinate, long start, int span) {
        return Math.max(0, Math.min(span, coordinate - start));
    }

    private void readMetrics() throws ReflectiveOperationException {
        View local = localView.get();
        Object coordinates = coords;
        if (!registered()) { invalidateSnapshot(); return; }
        if (local == null || coordinates == null) { PatchPathDiagnostics.sample(19, local == null ? 0 : 1, coordinates == null ? 0 : 1, 0); invalidateSnapshot(); return; }
        View root = local.getRootView();
        boolean coordinateAttached = Boolean.TRUE.equals(a.isAttached.invoke(coordinates));
        if (!(root instanceof ViewGroup host) || !root.isAttachedToWindow() || !local.isAttachedToWindow()
                || !coordinateAttached) {
            if (PatchPathDiagnostics.isRecording()) {
                int hostFlags = (root instanceof ViewGroup ? 1 : 0) | (root.isAttachedToWindow() ? 2 : 0);
                int localFlags = (local.isAttachedToWindow() ? 1 : 0) | (local.isShown() ? 2 : 0);
                PatchPathDiagnostics.sample(21, hostFlags, localFlags, coordinateAttached ? 1 : 0);
            }
            invalidateSnapshot(); return;
        }
        if (!visibleInHost(local, host)) {
            // Android can still draw a hidden child during an animation. This is paint-only.
            if (snapshotCoords != null && !attachedSnapshot(local, host)) invalidateSnapshot();
            else hidePaint();
            return;
        }
        Object measure = a.measure.invoke(state);
        if (measure == null) { PatchPathDiagnostics.sample(19, 1, 1, 0); invalidateSnapshot(); return; }
        if (a.reversed.getBoolean(measure) || !isVertical(a.orientation.get(measure))) { PatchPathDiagnostics.hit(20); invalidateSnapshot(); return; }
        int start = a.viewportStart.getInt(measure), end = a.viewportEnd.getInt(measure);
        int before = Math.max(0, -start), after = Math.max(0, a.afterPadding.getInt(measure));
        if (!readListGeometry(host, coordinates, local)) { invalidateSnapshot(); return; }
        // Chrome can move independently. Scroll metrics use the lazy list's own padded viewport.
        int effectiveStart = start + before;
        int effectiveEnd = end - after;
        if (effectiveEnd <= effectiveStart) {
            PatchPathDiagnostics.sample(23, effectiveStart, effectiveEnd, measuredListBounds.height());
            invalidateSnapshot(); return;
        }

        if (pagingHost == null || pagingHost.get() != host) {
            resetPaging();
            pagingHost = new WeakReference<>(host);
        }
        List<?> rows = (List<?>) a.visibleItems.get(measure);
        int total = a.total.getInt(measure);
        var exclusions = FollowingScrollbarRows.forMeasure(a.firstMeasured.get(measure), total);
        int contentTotal = exclusions == null ? total : exclusions.contentCount();
        int first = Integer.MAX_VALUE, last = -1;
        int lastStock = -1, firstSpan = 1, lastSpan = 1;
        long from = 0, to = 0;
        Object firstItem = null, lastItem = null;
        boolean replaced = false;
        for (Object item : rows) {
            if (!a.itemType.isInstance(item)) continue;
            int row = (Integer) a.index.invoke(item), offset = a.itemOffset.getInt(item), size = (Integer) a.extent.invoke(item);
            long rowBottom = (long) offset + size;
            if (row < 0 || row >= total || size <= 0 || rowBottom <= effectiveStart || offset >= effectiveEnd) continue;
            int contentRow = exclusions == null ? row : exclusions.contentIndex(row);
            if (contentRow < 0) continue;
            if (contentRow == anchorFirst || contentRow == anchorLast) {
                Object key = a.key.invoke(item);
                if ((contentRow == anchorFirst && !Objects.equals(key, anchorFirstKey))
                        || (contentRow == anchorLast && !Objects.equals(key, anchorLastKey))) replaced = true;
            }
            if (contentRow < first) { first = contentRow; from = offset; firstSpan = size; firstItem = item; }
            if (contentRow > last) { last = contentRow; lastStock = row; to = rowBottom; lastSpan = size; lastItem = item; }
        }
        // Project retained endpoints and viewport into the same content coordinate.
        // A leading spinner still occupies physical space after the header drops out.
        // Tail decorations have no retained row after them and don't shorten the viewport.
        long removedFrom = 0, removedTo = 0, removedStart = 0, removedEnd = 0;
        if (exclusions != null && lastStock >= 0) {
            for (int slot = 0; slot < exclusions.size(); slot++) {
                int ignored = exclusions.discarded(slot);
                if (ignored >= lastStock) break;
                for (Object item : rows) {
                    if (!a.itemType.isInstance(item) || (Integer) a.index.invoke(item) != ignored) continue;
                    long startOfRow = a.itemOffset.getInt(item);
                    int span = Math.max(0, (Integer) a.extentWithSpacing.invoke(item));
                    removedFrom += excludedPrefix(from, startOfRow, span);
                    removedTo += excludedPrefix(to, startOfRow, span);
                    removedStart += excludedPrefix(effectiveStart, startOfRow, span);
                    removedEnd += excludedPrefix(effectiveEnd, startOfRow, span);
                    break;
                }
            }
        }
        // Keep the viewport start as the origin after projection. Retain raw estimates
        // in diagnostics; they no longer drive the painted position.
        long contentFirst = from - removedFrom + removedStart;
        long contentLast = to - removedTo + removedStart;
        int contentEnd = effectiveEnd - (int) (removedEnd - removedStart);
        TimelineThumbGeometry.Metrics raw = TimelineThumbGeometry.recyclerMetrics(contentTotal, first, last,
                contentFirst, contentLast, effectiveStart, contentEnd);
        if (last < 0) PatchPathDiagnostics.hit(24);
        else if (raw == null) PatchPathDiagnostics.hit(25);
        else {
            PatchPathDiagnostics.sample(26, raw.range, raw.extent, raw.offset);
            PatchPathDiagnostics.sample(74, contentTotal, raw.extent, raw.offset);
        }
        TimelineThumbGeometry.Metrics metrics = null;
        if (replaced || contentTotal <= 0) resetPaging();
        if (last >= 0 && contentEnd > effectiveStart) {
            anchorFirst = first;
            anchorLast = last;
            anchorFirstKey = a.key.invoke(firstItem);
            anchorLastKey = firstItem == lastItem ? anchorFirstKey : a.key.invoke(lastItem);
            double head = first + rowFraction(effectiveStart - contentFirst, firstSpan);
            double tail = last + rowFraction(contentEnd - (contentLast - lastSpan), lastSpan);
            metrics = paging.measure(contentTotal, head, tail);
            FollowingJumpDiagnostics.frame(first, (int) (from - effectiveStart), anchorFirstKey, last, anchorLastKey,
                    total, contentTotal, effectiveStart, effectiveEnd, raw, metrics);
        }
        int oldLeft = visible.left, oldTop = visible.top, oldRight = visible.right, oldBottom = visible.bottom;
        listBounds.set(measuredListBounds);
        railBottom = measuredRailBottom;
        updateChromeIntersection(local, host, windowOffset[1]);
        if (!pendingWake && snapshotCoords == coordinates && snapshotHost == host && sameMetrics(metrics, pending)
                && visible.left == oldLeft && visible.top == oldTop && visible.right == oldRight
                && visible.bottom == oldBottom && overlayOwner == host && scrollbar != null
                && (visible.bottom <= visible.top || scrollbar.getAlpha() == 1f)) return;
        snapshotCoords = coordinates;
        snapshotHost = host;
        pending = metrics;
        if (scrollbar != null) {
            if (overlayOwner == host && visibleInHost(local, host) && visible.bottom > visible.top) {
                scrollbar.place(host, visible, visibleMetrics(local));
            } else {
                scrollbar.suppressPaint();
            }
        }
        // Mount even for a fitting/empty list. Native visibility can start its clock once,
        // but absence of scrollable metrics keeps it invisible. Loading data does not wake it.
        queueViewUpdate();
    }

    private static double rowFraction(long pixels, int span) {
        return Math.max(0, Math.min(1, (double) pixels / span));
    }

    private static boolean sameMetrics(TimelineThumbGeometry.Metrics a, TimelineThumbGeometry.Metrics b) {
        return a == b || (a != null && b != null && a.range == b.range && a.extent == b.extent && a.offset == b.offset
                && a.presentationEpoch == b.presentationEpoch);
    }

    private void invalidateSnapshot() {
        snapshotCoords = null;
        snapshotHost = null;
        pending = null;
        bottomHold.cancel();
        attemptedBottom = null;
        rasterTraversalOpen = rootUncovered = false;
        if (!rootClipRefresh) clipWake = null;
        pendingWake = false;
        if (scrollbar != null) scrollbar.suppressPaint();
    }

    private void hidePaint() {
        pendingWake = false;
        clipWake = null;
        if (scrollbar != null) scrollbar.suppressPaint();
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
        if (!alive || failed || !(root instanceof ViewGroup) || !root.isAttachedToWindow()
                || !view.isAttachedToWindow()) {
            PatchPathDiagnostics.hit(29); invalidateSnapshot(); removeView(); return;
        }
        ViewGroup host = (ViewGroup) root;
        try {
            if (!readySnapshot(view, host)) return;
            updateChromeIntersection(view, host, windowOffset[1]);
            TwitterTheme theme = TwitterTheme.fromContext(view.getContext());
            if (scrollbar != null && overlayOwner != root) removeView();
            if (scrollbar != null && mode != theme) {
                // Recolor in place. Replacing the View would discard Android's current fade.
                scrollbar.setDarkThumb(theme.isDark());
                mode = theme;
            }
            if (scrollbar == null) {
                scrollbar = NativeFollowingScrollbar.create(host, view.getContext(), theme);
                NativeFollowingScrollbar target = scrollbar;
                target.setFrameRasterListener(witness -> recordBottomRaster(target, witness));
                PatchPathDiagnostics.hit(30);
                overlayOwner = host;
                observedRootClip = host.getClipBounds();
                mode = theme;
                if (visible.bottom <= visible.top) scrollbar.suppressPaint();
                host.getOverlay().add(scrollbar);
                BOTTOM_CHROME.computeIfAbsent(host, ignored -> new BottomChrome()).observers.add(lateChromePlacement);
                lastWindowVisibility = host.getWindowVisibility();
                ViewTreeObserver observer = host.getViewTreeObserver();
                observer.addOnPreDrawListener(chromePreDraw);
                observeHostWindow(host, observer);
                PatchPathDiagnostics.hit(31);
            }
            if (visible.bottom > visible.top) scrollbar.show(host, visible, visibleMetrics(view), pendingWake);
            else scrollbar.suppressPaint();
            pendingWake = false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            PatchPathDiagnostics.hit(38); failed = true;
            invalidateSnapshot();
            removeView();
        }
    }

    private void recordBottomRaster(NativeFollowingScrollbar source, NativeFollowingScrollbar.BottomWitness witness) {
        if (!rasterTraversalOpen || source != scrollbar || !registered()) return;
        if (witness != null && !witness.equals(attemptedBottom) && source.isCurrentWitness(witness)
                && rootAllowsBottom(overlayOwner, source)) {
            // A newer revision must not lose its first fresh raster while an
            // older ticket is delayed. No list state is read or changed here.
            bottomHold.cancel();
            if (bottomHold.start(source, overlayOwner, witness,
                    () -> source == scrollbar && registered() && source.isCurrentWitness(witness)
                            && rootAllowsBottom(overlayOwner, source),
                    () -> { if (rebaseAfterPaint(source, witness)) source.markBottomDelivered(witness); })) {
                attemptedBottom = witness;
            }
        }
        // The very first fresh layer on a reopening traversal can start and
        // count immediately. A cached bitmap never invokes this observer.
        bottomHold.noteDraw(source, witness, rasterTraversal);
    }

    private boolean rebaseAfterPaint(NativeFollowingScrollbar source, NativeFollowingScrollbar.BottomWitness witness) {
        if (!Looper.getMainLooper().isCurrentThread() || source != scrollbar || !registered()) return false;
        try {
            if (!readySnapshot(localView.get(), overlayOwner)) return false;
            // A root compositor outline may clip the completed raster layer. It
            // is not represented by the child's raster clip. Do not certify an
            // arbitrary mask from its bounds or hide the live scrollbar for it.
            if (!rootAllowsBottom(overlayOwner, source)) return false;
            // An animation callback may be ahead of the next traversal. Refresh the
            // live viewport/rail first; any different committed paint pose rejects the token.
            readMetrics();
            if (!source.isCurrentWitness(witness) || !paging.paintedBottom(witness.generation())) return false;
            if (paging.needsRebase()) readMetrics();
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            invalidateSnapshot();
            return false;
        }
    }

    private static boolean rootAllowsBottom(View root, NativeFollowingScrollbar source) {
        // Scope: the steady platform DecorView of the pinned X app. Shell/OEM
        // composition and arbitrary hidden RenderNode masks are not attestable.
        if (root == null || !root.isAttachedToWindow() || !root.isShown() || !root.hasWindowFocus()
                || root.getAlpha() != 1f || !root.getMatrix().isIdentity() || source.getAlpha() != 1f
                || !root.getClass().getName().equals("com.android.internal.policy.DecorView")) return false;
        var animation = root.getAnimation();
        if (animation != null && !animation.hasEnded()) return false;
        Rect strip = new Rect(source.getLeft(), source.getBottom() - 1, source.getRight(), source.getBottom());
        if (strip.isEmpty() || strip.left < 0 || strip.top < 0 || strip.right > root.getWidth() || strip.bottom > root.getHeight()) return false;
        Rect bounds = root.getClipBounds();
        if (bounds != null && !bounds.contains(strip)) return false;
        if (!root.getClipToOutline()) return true;
        var provider = root.getOutlineProvider();
        if (provider == null) return true;
        var outline = new android.graphics.Outline();
        try {
            provider.getOutline(root, outline);
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
        if (outline.isEmpty()) return true;
        var clip = new Rect();
        // Complex or rounded outlines do not supply a true rectangular proof.
        return outline.getRadius() == 0 && outline.getRect(clip) && clip.contains(strip);
    }

    private void resetPaging() {
        paging.reset();
        anchorFirst = anchorLast = -1;
        anchorFirstKey = anchorLastKey = null;
    }

    private void clearNativeState() {
        coords = null;
        resetPaging();
        pagingHost = null;
        headerGuard.reset();
        invalidateSnapshot();
        MAIN.removeCallbacks(updateOnMain);
        enqueued = false;
        // Capture only the old View. Reattachment may mount a new one before this runs.
        NativeFollowingScrollbar stale = scrollbar;
        ViewGroup oldRoot = overlayOwner;
        scrollbar = null;
        overlayOwner = null;
        mode = null;
        if (stale != null && oldRoot != null) {
            stopObservingHost(oldRoot);
            MAIN.post(() -> removeOverlay(oldRoot, stale));
        }
    }

    private void stopObservingHost(ViewGroup root) {
        bottomHold.cancel();
        attemptedBottom = null;
        observedRootClip = null;
        clipWake = null;
        rasterTraversalOpen = rootUncovered = rootClipRefresh = false;
        MAIN.removeCallbacks(closeRasterTraversal);
        BottomChrome chrome = BOTTOM_CHROME.get(root);
        if (chrome != null) chrome.observers.remove(lateChromePlacement);
        ViewTreeObserver observer = root.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(chromePreDraw);
        if (stopWindowVisibility != null) {
            stopWindowVisibility.run();
            stopWindowVisibility = null;
        }
        lastWindowVisibility = View.GONE;
    }

    private void removeView() {
        if (scrollbar != null && overlayOwner != null) {
            stopObservingHost(overlayOwner);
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

    private static Method drawContentMethod;

    private static void drawContent(Object scope) throws ReflectiveOperationException {
        Method method = drawContentMethod;
        if (method == null || !method.getDeclaringClass().isInstance(scope)) {
            drawContentMethod = method = scope.getClass().getMethod(hostNames().split("\\|")[15]);
        }
        method.invoke(scope);
    }

    private static final class Access {
        final Class<?> observer, itemType;
        final Method start, end, get, update, consume, measure, index, key, extent, extentWithSpacing, isAttached, inWindow;
        final Field firstMeasured, visibleItems, viewportStart, viewportEnd, total, reversed, orientation, itemOffset, afterPadding, left, top, right, bottom;
        final Object viewLocal;

        Access(Class<?> composer, Class<?> state) throws ReflectiveOperationException {
            ClassLoader loader = composer.getClassLoader();
            String[] names = hostNames().split("\\|");
            observer = Class.forName(names[2], false, loader);
            observer.getMethod(names[3]); observer.getMethod(names[4]); observer.getMethod(names[5]);
            start = composer.getMethod(names[12], int.class);
            end = composer.getMethod(names[13], boolean.class);
            get = composer.getMethod(names[6]);
            update = composer.getMethod(names[7], Object.class);
            viewLocal = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt", false, loader).getField("f").get(null);
            consume = contextRead(composer, viewLocal);
            Class<?> coords = Class.forName(names[16], false, loader);
            // The patch resolves the method that checks the attached modifier node. d() is an
            // unrelated layout flag.
            isAttached = coords.getMethod(names[0]);
            inWindow = Class.forName(names[17], false, loader).getMethod(names[18], coords, boolean.class);
            left = inWindow.getReturnType().getField(names[8]);
            right = inWindow.getReturnType().getField(names[10]);
            top = inWindow.getReturnType().getField(names[9]);
            bottom = inWindow.getReturnType().getField(names[11]);
            measure = state.getMethod("h");
            Class<?> metrics = measure.getReturnType();
            firstMeasured = metrics.getField("a");
            visibleItems = metrics.getField(names[19]);
            viewportStart = metrics.getField(names[20]);
            viewportEnd = metrics.getField(names[21]);
            total = metrics.getField(names[22]);
            reversed = metrics.getField(names[23]);
            orientation = metrics.getField(names[24]);
            afterPadding = metrics.getField(names[25]);
            itemType = Class.forName(names[1], false, loader);
            index = itemType.getMethod("getIndex");
            key = itemType.getMethod("getKey");
            itemOffset = itemType.getField("p");
            extent = itemType.getMethod("a");
            extentWithSpacing = itemType.getMethod("m");
        }
    }
}

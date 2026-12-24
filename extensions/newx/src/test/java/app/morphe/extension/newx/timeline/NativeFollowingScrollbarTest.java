package app.morphe.extension.newx.timeline;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.widget.FrameLayout;

import app.morphe.extension.newx.theme.TwitterTheme;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "mdpi")
public final class NativeFollowingScrollbarTest {
    private static final Rect RAIL = new Rect(0, 100, 300, 600);
    private static final TimelineThumbGeometry.Metrics METRICS = new TimelineThumbGeometry.Metrics(2000, 500, 500);

    @Test public void motionlessPlacementAndLoadingDoNotRestartNativeFade() {
        withOverlay((host, bar) -> {
            bar.show(host, RAIL, null, true);
            long deadline = fadeStart(bar);
            ShadowSystemClock.advanceBy(Duration.ofMillis(100));
            bar.place(host, new Rect(0, 125, 300, 590), METRICS);
            assertEquals(125, bar.getTop());
            assertEquals(590, bar.getBottom());
            assertEquals(2000, bar.computeVerticalScrollRange());
            assertEquals(500, bar.computeVerticalScrollOffset());
            assertEquals(deadline, fadeStart(bar));
            assertEquals(1f, bar.getAlpha(), 0);
        });
    }

    @Test public void lateChromePlacementMovesBothEdgesWithoutAListDrawOrNewFade() {
        withOverlay((host, bar) -> {
            var top = new TimelineThumbGeometry.Metrics(50000, 500, 0);
            var bottom = new TimelineThumbGeometry.Metrics(50000, 500, 49500);
            Rect bounds = new Rect(RAIL);
            TimelineThumbGeometry.Metrics[] metrics = {top};
            var placements = new FollowingTimelineThumb.ChromePlacementObservers();
            java.util.function.Consumer<android.view.ViewGroup> route = root -> bar.place(root, bounds, metrics[0]);
            placements.add(route);
            bar.show(host, RAIL, top, true);
            long deadline = fadeStart(bar);

            // Dispatch only the chrome observer. No scrollbar show(), list draw or looper run.
            bounds.top = 120;
            placements.placed(host);
            assertEquals(120, bar.getTop());
            assertEquals(600, bar.getBottom());
            assertEquals(0, bar.computeVerticalScrollOffset());
            assertEquals(1f, bar.getAlpha(), 0);
            assertEquals(deadline, fadeStart(bar));

            metrics[0] = bottom;
            bounds.bottom = 575;
            placements.placed(host);
            assertEquals(120, bar.getTop());
            assertEquals(575, bar.getBottom());
            assertEquals(49500, bar.computeVerticalScrollOffset());
            assertEquals(1f, bar.getAlpha(), 0);
            assertEquals(deadline, fadeStart(bar));
            placements.remove(route);
            bounds.bottom = 550;
            placements.placed(host);
            assertEquals(575, bar.getBottom());
        });
    }

    @Test public void committedDrawSurvivesCollapseAndLateHeaderReopen() {
        exerciseChromeCollapse(true, Change.NONE);
    }

    @Test public void committedDrawSurvivesCollapseAndLateBottomReopen() {
        exerciseChromeCollapse(false, Change.NONE);
    }

    @Test public void replacementRejectsStaleCacheBeforeLateHeaderAndQueuedUpdate() {
        exerciseChromeCollapse(true, Change.REPLACEMENT);
    }

    @Test public void detachedCoordinatesRejectQueuedUpdateAndLateBottom() {
        exerciseChromeCollapse(false, Change.REPLACEMENT);
    }

    @Test public void sameCoordinateMovesBeforeLateHeaderWithoutPlacementCallback() {
        exerciseChromeCollapse(true, Change.MOVE);
    }

    @Test public void sameCoordinateMovesBeforeLateBottomWithoutPlacementCallback() {
        exerciseChromeCollapse(false, Change.MOVE);
    }

    @Test public void sameCoordinateMovesBeforeQueuedUpdate() {
        exerciseChromeCollapse(false, Change.MOVE_AND_UPDATE);
    }

    @Test public void sameCoordinateMovesThroughProductionListPlacementCallback() {
        exerciseChromeCollapse(true, Change.MOVE_AND_PLACE);
    }

    @Test public void laterRegistrationImmediatelySuppressesDisplacedOverlay() {
        exerciseChromeCollapse(true, Change.REGISTRATION);
    }

    @Test public void animatedHiddenFollowingDrawDoesNotDeleteTheSnapshot() {
        exerciseChromeCollapse(true, Change.HIDDEN);
    }

    @Test
    public void ltrRightInsetOnlyInvalidatesQueuedUseAndClipsNewCommit() {
        exerciseChromeCollapse(false, Change.INSET_RIGHT);
    }

    @Test
    public void rtlLeftInsetOnlyInvalidatesLateChromeAndClipsNewCommit() {
        exerciseChromeCollapse(true, Change.INSET_LEFT);
    }

    /** Test root supplies independent window insets; Robolectric's default frame omits them. */
    private static final class InsetFixtureRoot extends FrameLayout {
        final Rect excluded = new Rect();
        InsetFixtureRoot(Activity activity) { super(activity); }

        @Override public void getWindowVisibleDisplayFrame(Rect out) {
            super.getWindowVisibleDisplayFrame(out);
            out.left += excluded.left;
            out.top += excluded.top;
            out.right -= excluded.right;
            out.bottom -= excluded.bottom;
        }
    }

    private enum Change { NONE, REPLACEMENT, MOVE, MOVE_AND_UPDATE, MOVE_AND_PLACE, REGISTRATION, HIDDEN, INSET_LEFT, INSET_RIGHT }

    @SuppressWarnings("unchecked")
    private static void exerciseChromeCollapse(boolean reopenHeader, Change change) {
        try (var ctl = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = ctl.get();
            FrameLayout local = new FrameLayout(activity);
            boolean insetsCase = change == Change.INSET_LEFT || change == Change.INSET_RIGHT;
            InsetFixtureRoot insetRoot = insetsCase ? new InsetFixtureRoot(activity) : null;
            android.view.WindowManager windows = activity.getSystemService(android.view.WindowManager.class);
            if (insetsCase) {
                var params = new android.view.WindowManager.LayoutParams(300, 800,
                        android.view.WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                        android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT);
                params.token = activity.getWindow().getDecorView().getWindowToken();
                insetRoot.addView(local);
                windows.addView(insetRoot, params);
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            } else {
                activity.setContentView(local);
            }
            var root = (android.view.ViewGroup) local.getRootView();
            if (insetsCase) assertSame(insetRoot, root);
            root.layout(0, 0, 300, 800);
            boolean leftInset = change == Change.INSET_LEFT;
            if (leftInset) {
                activity.getApplicationInfo().flags |= android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL;
                root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                assertEquals(View.LAYOUT_DIRECTION_RTL, root.getLayoutDirection());
            }
            int[] origin = new int[2];
            root.getLocationInWindow(origin);
            Object attachInfo = ReflectionHelpers.getField(local, "mAttachInfo");
            ReflectionHelpers.setField(attachInfo, "mWindowVisibility", View.VISIBLE);
            if (leftInset || change == Change.INSET_RIGHT) {
                Rect probeFrame = new Rect();
                root.getWindowVisibleDisplayFrame(probeFrame);
                assertTrue(probeFrame.toString(), probeFrame.width() >= 300 && probeFrame.height() > 350);
            }
            var composer = new FixtureComposer(local);
            var state = new FixtureState();
            var draw = (FollowingTimelineThumb) FollowingTimelineThumb.forTimeline(state, Feed.FOLLOWING, composer);
            assertNotNull(draw);
            composer.observer.f();
            try {
                var placement = (kotlin.jvm.functions.Function1<Object, Object>) FollowingTimelineThumb.placement(draw);
                var list = new androidx.compose.ui.layout.h0(origin[1] + 100, origin[1] + 600);
                placement.invoke(list);
                var header = (kotlin.jvm.functions.Function1<Object, Object>) FollowingTimelineThumb.headerPlacement(composer);
                var binding = Class.forName(FollowingTimelineThumb.class.getName() + "$BottomBinding");
                var newBinding = binding.getDeclaredConstructor(kotlin.jvm.functions.Function1.class, View.class, boolean.class);
                newBinding.setAccessible(true);
                kotlin.jvm.functions.Function1<Object, Object> stockBottom = ignored -> null;
                var bottom = (kotlin.jvm.functions.Function1<Object, Object>) newBinding.newInstance(stockBottom, local, false);
                header.invoke(new androidx.compose.ui.layout.h0(origin[1] + 70, origin[1] + 120));
                bottom.invoke(new androidx.compose.ui.layout.h0(origin[1] + 350, origin[1] + 450));
                var canvas = new androidx.compose.ui.node.k0();
                draw.invoke(canvas);
                ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                NativeFollowingScrollbar bar = ReflectionHelpers.getField(draw, "scrollbar");
                assertNotNull(bar);
                assertEquals(120, bar.getTop());
                assertEquals(350, bar.getBottom());
                assertEquals(2000, bar.computeVerticalScrollRange());
                bar.show(root, new Rect(0, 120, 300, 350), ReflectionHelpers.getField(draw, "pending"), true);
                long deadline = fadeStart(bar);
                if (leftInset || change == Change.INSET_RIGHT) {
                    int[] screenOrigin = new int[2];
                    root.getLocationOnScreen(screenOrigin);
                    Rect originalFrame = new Rect();
                    root.getWindowVisibleDisplayFrame(originalFrame);
                    int width = bar.getVerticalScrollbarWidth();
                    assertEquals(leftInset ? 0 : 300 - width, bar.getLeft());
                    Rect insets = insetRoot.excluded;
                    if (leftInset) insets.left += screenOrigin[0] + 20 - originalFrame.left;
                    else insets.right += originalFrame.right - screenOrigin[0] - 280;
                    Rect frameWithInset = new Rect();
                    root.getWindowVisibleDisplayFrame(frameWithInset);
                    assertEquals(originalFrame.top, frameWithInset.top);
                    assertEquals(originalFrame.bottom, frameWithInset.bottom);
                    assertEquals(leftInset ? 20 : 280,
                            (leftInset ? frameWithInset.left : frameWithInset.right) - screenOrigin[0]);
                    assertEquals(300, root.getWidth());
                    assertSame(list, ReflectionHelpers.getField(draw, "coords"));
                    if (leftInset) header.invoke(new androidx.compose.ui.layout.h0(origin[1] + 70, origin[1] + 120));
                    else ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                    assertEquals(1, canvas.draws);
                    assertEquals(0f, bar.getAlpha(), 0);
                    assertNull(ReflectionHelpers.getField(draw, "snapshotCoords"));
                    assertEquals(deadline, fadeStart(bar));
                    draw.invoke(canvas);
                    ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                    assertEquals(leftInset ? 20 : 280 - width, bar.getLeft());
                    assertEquals(leftInset ? 20 + width : 280, bar.getRight());
                    assertEquals(120, bar.getTop());
                    assertEquals(350, bar.getBottom());
                    assertEquals(1f, bar.getAlpha(), 0);
                    assertEquals(deadline, fadeStart(bar));
                    return;
                }
                if (change == Change.REGISTRATION) {
                    // A just passed root pre-draw. B registers before any other callback.
                    ((android.view.ViewTreeObserver.OnPreDrawListener) ReflectionHelpers.getField(draw, "chromePreDraw")).onPreDraw();
                    assertEquals(1f, bar.getAlpha(), 0);
                    var second = new FixtureComposer(local);
                    var newDraw = (FollowingTimelineThumb) FollowingTimelineThumb.forTimeline(state, Feed.FOLLOWING, second);
                    assertNotNull(newDraw);
                    assertNotSame(draw, newDraw);
                    second.observer.f();
                    try {
                        assertEquals(0f, bar.getAlpha(), 0);
                        assertNull(ReflectionHelpers.getField(draw, "snapshotCoords"));
                        assertNull(ReflectionHelpers.getField(draw, "pending"));
                        assertEquals(deadline, fadeStart(bar));
                        composer.observer.g(); // A forgetting must not clear the B registration.
                        var newPlacement = (kotlin.jvm.functions.Function1<Object, Object>) FollowingTimelineThumb.placement(newDraw);
                        newPlacement.invoke(new androidx.compose.ui.layout.h0(origin[1] + 100, origin[1] + 600));
                        newDraw.invoke(canvas);
                        ReflectionHelpers.callInstanceMethod(newDraw, "applyViewUpdate");
                        NativeFollowingScrollbar newBar = ReflectionHelpers.getField(newDraw, "scrollbar");
                        assertNotNull(newBar);
                        assertNotSame(bar, newBar);
                        assertEquals(120, newBar.getTop());
                        assertEquals(1f, newBar.getAlpha(), 0);
                        return;
                    } finally { second.observer.g(); }
                }
                if (change == Change.HIDDEN) {
                    local.setVisibility(View.INVISIBLE);
                    assertTrue(local.isAttachedToWindow());
                    draw.invoke(canvas); // AOSP may draw this child during an active animation.
                    assertEquals(0f, bar.getAlpha(), 0);
                    assertSame(list, ReflectionHelpers.getField(draw, "snapshotCoords"));
                    assertEquals(deadline, fadeStart(bar));
                    local.setVisibility(View.VISIBLE);
                    header.invoke(new androidx.compose.ui.layout.h0(origin[1] + 70, origin[1] + 130));
                    assertEquals(2, canvas.draws);
                    assertEquals(130, bar.getTop());
                    assertEquals(1f, bar.getAlpha(), 0);
                    assertEquals(deadline, fadeStart(bar));
                    return;
                }

                header.invoke(new androidx.compose.ui.layout.h0(origin[1] + 70, origin[1] + 355));
                assertEquals(0f, bar.getAlpha(), 0);
                // Change the committed measurement before the real Following draw through the collapse.
                state.measure.n = java.util.List.of(new androidx.compose.foundation.lazy.y(7, 0),
                        new androidx.compose.foundation.lazy.y(8, 100));
                draw.invoke(canvas);
                assertEquals(2, canvas.draws);
                assertEquals(0f, bar.getAlpha(), 0);
                ShadowSystemClock.advanceBy(Duration.ofMillis(100));
                if (change == Change.REPLACEMENT) {
                    list.attached = false;
                    assertTrue(local.isAttachedToWindow());
                    if (!reopenHeader) {
                        // Dispatch the already queued production update while the old coordinates are detached.
                        ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                        assertNull(ReflectionHelpers.getField(draw, "snapshotCoords"));
                        assertEquals(0f, bar.getAlpha(), 0);
                    }
                    placement.invoke(new androidx.compose.ui.layout.h0(origin[1] + 450, origin[1] + 600));
                } else if (change != Change.NONE) {
                    list.top = origin[1] + 450;
                    assertSame(list, ReflectionHelpers.getField(draw, "coords"));
                    if (change == Change.MOVE_AND_UPDATE) {
                        ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                        assertNull(ReflectionHelpers.getField(draw, "snapshotCoords"));
                    } else if (change == Change.MOVE_AND_PLACE) {
                        placement.invoke(list);
                        assertNull(ReflectionHelpers.getField(draw, "snapshotCoords"));
                    }
                }
                if (reopenHeader) header.invoke(new androidx.compose.ui.layout.h0(origin[1] + 70, origin[1] + 120));
                else bottom.invoke(new androidx.compose.ui.layout.h0(origin[1] + 450, origin[1] + 550));
                if (change != Change.NONE) {
                    assertEquals(2, canvas.draws);
                    assertEquals(0f, bar.getAlpha(), 0);
                    assertNull(ReflectionHelpers.getField(draw, "snapshotCoords"));
                    // The shared root pre-draw route and a queued update must also reject it.
                    ((android.view.ViewTreeObserver.OnPreDrawListener) ReflectionHelpers.getField(draw, "chromePreDraw")).onPreDraw();
                    ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                    assertEquals(0f, bar.getAlpha(), 0);
                    assertEquals(deadline, fadeStart(bar));
                    // A fresh commit still cannot paint while the *new* list is fully covered.
                    draw.invoke(canvas);
                    ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
                    assertEquals(0f, bar.getAlpha(), 0);
                    bottom.invoke(new androidx.compose.ui.layout.h0(origin[1] + 465, origin[1] + 550));
                    assertEquals(3, canvas.draws);
                    assertEquals(450, bar.getTop());
                    assertEquals(465, bar.getBottom());
                    assertEquals(700, bar.computeVerticalScrollOffset());
                    assertEquals(1f, bar.getAlpha(), 0);
                    assertEquals(deadline, fadeStart(bar));
                    return;
                }
                assertEquals(2, canvas.draws);
                assertEquals(reopenHeader ? 120 : 355, bar.getTop());
                assertEquals(reopenHeader ? 350 : 450, bar.getBottom());
                assertEquals(700, bar.computeVerticalScrollOffset());
                assertEquals(1f, bar.getAlpha(), 0);
                assertEquals(deadline, fadeStart(bar));
            } finally {
                composer.observer.g();
                if (insetsCase) windows.removeViewImmediate(insetRoot);
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    public enum Feed { FOLLOWING }
    public enum Axis { Vertical }
    public static final class FixtureComposer {
        final View local;
        androidx.compose.runtime.y2 observer;
        FixtureComposer(View local) { this.local = local; }
        public void n0(int key) {}
        public void u(boolean ignored) {}
        public Object Y() { return observer; }
        public void y0(Object value) { observer = (androidx.compose.runtime.y2) value; }
        public View m(androidx.compose.runtime.k2 key) { return local; }
    }
    public static final class FixtureState {
        final FixtureMeasure measure = new FixtureMeasure();
        public FixtureMeasure h() { return measure; }
    }
    public static final class FixtureMeasure {
        public androidx.compose.foundation.lazy.y a;
        public java.util.List<androidx.compose.foundation.lazy.y> n = java.util.List.of(
                new androidx.compose.foundation.lazy.y(1, 0), new androidx.compose.foundation.lazy.y(2, 100));
        public int o = 0, p = 200, q = 20, t = 0;
        public boolean r;
        public Axis s = Axis.Vertical;
    }

    @Test public void invisibleAncestorIsNotACurrentOverlayOwnerWithoutDetachment() {
        withOverlay((host, bar) -> {
            FrameLayout parent = new FrameLayout(host.getContext());
            View timeline = new View(host.getContext());
            host.addView(parent);
            parent.addView(timeline);
            android.view.ViewGroup root = (android.view.ViewGroup) host.getRootView();
            // Robolectric attaches Views before its simulated window is marked visible.
            Object attachInfo = ReflectionHelpers.getField(timeline, "mAttachInfo");
            assertNotNull(attachInfo);
            ReflectionHelpers.setField(attachInfo, "mWindowVisibility", View.VISIBLE);
            assertTrue(FollowingTimelineThumb.visibleInHost(timeline, root));
            parent.setVisibility(View.INVISIBLE);
            assertTrue(timeline.isAttachedToWindow());
            assertFalse(FollowingTimelineThumb.visibleInHost(timeline, root));
            parent.setVisibility(View.VISIBLE);
            assertFalse(FollowingTimelineThumb.visibleInHost(timeline, host));
            assertTrue(FollowingTimelineThumb.visibleInHost(timeline, root));
        });
    }

    @Test public void windowVisibilityBridgeUsesNativeInitialFadeDelay() {
        withOverlay((host, bar) -> {
            bar.show(host, RAIL, METRICS, true);
            long ordinaryFade = fadeStart(bar);
            ShadowSystemClock.advanceBy(Duration.ofMillis(100));
            bar.onHostWindowBecameVisible();
            assertTrue(fadeStart(bar) > ordinaryFade + 100);
        });
    }

    @Test public void appliesLegacyInitialAndOrdinaryNativeFadeTiming() {
        withOverlay((host, bar) -> {
            assertEquals(400, bar.getScrollBarDefaultDelayBeforeFade());
            assertEquals(250, bar.getScrollBarFadeDuration());
            long entered = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
            bar.onHostWindowBecameVisible();
            assertEquals(1600, fadeStart(bar) - entered);
            ShadowSystemClock.advanceBy(Duration.ofMillis(100));
            long scrolled = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
            bar.show(host, RAIL, METRICS, true);
            assertEquals(400, fadeStart(bar) - scrolled);
        });
    }

    @Test public void followingDrawIgnoresVisibleTailSpinnerAndFooterWithoutIgnoringAppend() {
        withFollowingDraw((state, draw, canvas) -> {
            var rows = state.measure;
            rows.p = 500;
            var posts = java.util.List.of(new androidx.compose.foundation.lazy.y(15, -25),
                    new androidx.compose.foundation.lazy.y(16, 75), new androidx.compose.foundation.lazy.y(17, 175),
                    new androidx.compose.foundation.lazy.y(18, 275), new androidx.compose.foundation.lazy.y(19, 375));
            bindMeasure(rows, new Object(), 20, posts);
            draw.invoke(canvas);
            ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
            NativeFollowingScrollbar bar = ReflectionHelpers.getField(draw, "scrollbar");
            assertNotNull(bar);
            assertEquals(2000, bar.computeVerticalScrollRange());
            assertEquals(500, bar.computeVerticalScrollExtent());
            assertEquals(1525, bar.computeVerticalScrollOffset());
            long deadline = fadeStart(bar);

            Object decorated = new Object();
            FollowingScrollbarRows.excludeLastAddedRow(decorated, 21);
            FollowingScrollbarRows.excludeLastAddedRow(decorated, 22);
            var shown = new java.util.ArrayList<>(posts);
            shown.add(new androidx.compose.foundation.lazy.y(20, 475, 10));
            shown.add(new androidx.compose.foundation.lazy.y(21, 485, 20));
            bindMeasure(rows, decorated, 22, shown);
            ShadowSystemClock.advanceBy(Duration.ofMillis(100));
            draw.invoke(canvas);
            ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
            assertEquals(2000, bar.computeVerticalScrollRange());
            assertEquals(500, bar.computeVerticalScrollExtent());
            assertEquals(1525, bar.computeVerticalScrollOffset());
            assertEquals(deadline, fadeStart(bar));

            Object appended = new Object();
            FollowingScrollbarRows.excludeLastAddedRow(appended, 41);
            bindMeasure(rows, appended, 41, posts);
            draw.invoke(canvas);
            ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
            assertEquals(4000, bar.computeVerticalScrollRange());
            assertEquals(500, bar.computeVerticalScrollExtent());
            assertEquals(1525, bar.computeVerticalScrollOffset());
            assertEquals(deadline, fadeStart(bar));
            assertEquals(3, canvas.draws);
        });
    }

    @Test public void followingDrawRemovesTopSpinnerRankAndItsSpanBehindRetainedHeader() {
        withFollowingDraw((state, draw, canvas) -> {
            var rows = state.measure;
            rows.p = 240;
            Object decorated = new Object();
            FollowingScrollbarRows.excludeLastAddedRow(decorated, 2);
            var shown = java.util.List.of(new androidx.compose.foundation.lazy.y(0, 0, 100),
                    new androidx.compose.foundation.lazy.y(1, 100, 40), new androidx.compose.foundation.lazy.y(2, 140, 100));
            bindMeasure(rows, decorated, 21, shown);
            draw.invoke(canvas);
            ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
            NativeFollowingScrollbar bar = ReflectionHelpers.getField(draw, "scrollbar");
            assertNotNull(bar);
            assertEquals(2000, bar.computeVerticalScrollRange());
            assertEquals(200, bar.computeVerticalScrollExtent());
            assertEquals(0, bar.computeVerticalScrollOffset());

            // A different scope with the same raw count and offsets must not borrow exclusions.
            bindMeasure(rows, new Object(), 21, java.util.List.of(new androidx.compose.foundation.lazy.y(0, 0, 100),
                    new androidx.compose.foundation.lazy.y(1, 100, 40), new androidx.compose.foundation.lazy.y(2, 140, 100)));
            draw.invoke(canvas);
            ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
            assertEquals(1680, bar.computeVerticalScrollRange());
            assertEquals(240, bar.computeVerticalScrollExtent());
        });
    }

    @Test public void followingDrawKeepsContentOffsetWhenHeaderLeavesIntoSpinner() {
        withFollowingDraw((state, draw, canvas) -> {
            state.measure.p = 300;
            Object scope = new Object();
            FollowingScrollbarRows.excludeLastAddedRow(scope, 2);
            // Physical scroll moves forward. The last header pixel advances once, then
            // the estimated content offset stays put while the spinner crosses the top.
            assertSpinnerFrame(state, draw, canvas, scope, 21, -99, 200, 99);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -100, 200, 100);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -150, 250, 100);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -199, 299, 100);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -200, 300, 100);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -201, 300, 101);
        });
    }

    @Test public void followingDrawKeepsOffsetAtZeroWhileHeaderlessSpinnerCrossesTop() {
        withFollowingDraw((state, draw, canvas) -> {
            state.measure.p = 300;
            Object scope = new Object();
            FollowingScrollbarRows.excludeLastAddedRow(scope, 1);
            assertSpinnerFrame(state, draw, canvas, scope, 21, 0, 200, 0);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -50, 250, 0);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -99, 299, 0);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -100, 300, 0);
            assertSpinnerFrame(state, draw, canvas, scope, 21, -101, 300, 1);
        });
    }

    private static void assertSpinnerFrame(FixtureState state, FollowingTimelineThumb draw,
            androidx.compose.ui.node.k0 canvas, Object scope, int total, int base,
            int extent, int offset) {
        var shown = new java.util.ArrayList<androidx.compose.foundation.lazy.y>();
        for (int row = 0; row < total; row++) {
            int y = base + 100 * row;
            if (y >= state.measure.p) break;
            if (y + 100 > 0) shown.add(new androidx.compose.foundation.lazy.y(row, y, 100));
        }
        bindMeasure(state.measure, scope, total, shown);
        draw.invoke(canvas);
        ReflectionHelpers.callInstanceMethod(draw, "applyViewUpdate");
        NativeFollowingScrollbar bar = ReflectionHelpers.getField(draw, "scrollbar");
        assertNotNull(bar);
        assertEquals("range at stock offset " + -base, 2000, bar.computeVerticalScrollRange());
        assertEquals("offset at stock offset " + -base, offset, bar.computeVerticalScrollOffset());
        assertEquals("extent at stock offset " + -base, extent, bar.computeVerticalScrollExtent());
    }

    private static void bindMeasure(FixtureMeasure measure, Object scope, int total,
                                    java.util.List<androidx.compose.foundation.lazy.y> visible) {
        // Model stock's fresh measured item instances even when composition reuses keys.
        var entries = new java.util.ArrayList<androidx.compose.foundation.lazy.y>();
        for (var row : visible) {
            var fresh = new androidx.compose.foundation.lazy.y(row.getIndex(), row.p, row.a());
            FollowingScrollbarRows.measured(scope, fresh, total);
            entries.add(fresh);
        }
        measure.q = total;
        measure.n = entries;
        measure.a = entries.get(0);
    }

    private interface DrawExercise {
        void run(FixtureState state, FollowingTimelineThumb draw, androidx.compose.ui.node.k0 canvas);
    }

    @SuppressWarnings("unchecked")
    private static void withFollowingDraw(DrawExercise exercise) {
        try (var ctl = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = ctl.get();
            FrameLayout local = new FrameLayout(activity);
            activity.setContentView(local);
            var root = (android.view.ViewGroup) local.getRootView();
            root.layout(0, 0, 300, 800);
            var attach = ReflectionHelpers.getField(local, "mAttachInfo");
            ReflectionHelpers.setField(attach, "mWindowVisibility", View.VISIBLE);
            int[] origin = new int[2];
            root.getLocationInWindow(origin);
            var composer = new FixtureComposer(local);
            var state = new FixtureState();
            var draw = (FollowingTimelineThumb) FollowingTimelineThumb.forTimeline(state, Feed.FOLLOWING, composer);
            assertNotNull(draw);
            composer.observer.f();
            try {
                var placement = (kotlin.jvm.functions.Function1<Object, Object>) FollowingTimelineThumb.placement(draw);
                placement.invoke(new androidx.compose.ui.layout.h0(origin[1] + 100, origin[1] + 600));
                exercise.run(state, draw, new androidx.compose.ui.node.k0());
            } finally {
                composer.observer.g();
            }
        }
    }

    @Test @Config(sdk = 29) public void ordinaryViewReceivesLegacyWindowTransitionsUntilStopped() {
        try (var ctl = Robolectric.buildActivity(Activity.class).setup()) {
            FrameLayout host = new FrameLayout(ctl.get());
            ctl.get().setContentView(host);
            var actual = new java.util.ArrayList<Integer>();
            var witness = new FollowingTimelineThumb.WindowVisibilityWitness(ctl.get(), actual::add);
            host.addView(witness, new FrameLayout.LayoutParams(0, 0));
            actual.clear();
            host.dispatchWindowVisibilityChanged(View.INVISIBLE);
            host.dispatchWindowVisibilityChanged(View.VISIBLE);
            assertEquals(java.util.List.of(View.INVISIBLE, View.VISIBLE), actual);
            witness.stop();
            host.dispatchWindowVisibilityChanged(View.INVISIBLE);
            assertEquals(2, actual.size());
        }
    }

    private static long fadeStart(View bar) {
        Object cache = ReflectionHelpers.getField(bar, "mScrollCache");
        return ReflectionHelpers.<Long>getField(cache, "fadeStartTime");
    }

    private interface Exercise { void run(FrameLayout host, NativeFollowingScrollbar bar); }

    private static void withOverlay(Exercise exercise) {
        try (var ctl = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = ctl.get();
            FrameLayout host = new FrameLayout(activity);
            activity.setContentView(host);
            NativeFollowingScrollbar bar = NativeFollowingScrollbar.create(host, activity, TwitterTheme.STANDARD);
            host.getOverlay().add(bar);
            assertTrue(bar.isAttachedToWindow());
            exercise.run(host, bar);
        }
    }
}

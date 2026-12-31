package app.morphe.extension.newx.timeline;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import kotlin.jvm.functions.Function1;

/** Exact host bindings for the inline Home Gap, not the floating new-posts control. */
public final class TimelineGapBridge {
    private static final int MAX_LOADED_ROWS = 1_000;
    private static final String SETTING = "newx.timeline.auto_open_post_gaps";
    private static final long ANCHOR_TIMEOUT_MS = 20_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<Object, Home> HOMES = new WeakHashMap<>();
    private static final WeakHashMap<Object, AutoGapPolicy> ATTEMPTS = new WeakHashMap<>();
    private static final AutoGapPolicy RATE = new AutoGapPolicy();
    private static Access access;
    private static boolean queued;
    // nativeOrigin and beforeLoad run next to each other in the same stock call.
    private static Origin origin;
    private static final AutoGapPolicy.Flight FLIGHT = new AutoGapPolicy.Flight();

    private TimelineGapBridge() {}

    /** Host names X changes per build, set by the patch. The order matches {@link Names}. */
    private static String hostNames() {
        return "";
    }

    private static final class Names {
        static final String[] ALL = hostNames().split("\\|");
        static final String CONTENT = at(0), REPO = at(1), ROW = at(2), SINK = at(3), PRESENTER = at(4),
                KEY = at(5), EVENT = at(6), STATE = at(7), DRAW = at(8), DRAW_WITH_CONTENT = at(9),
                ATTACHED = at(10), MANAGER = at(11), ACTIVE = at(12), CLOSING = at(13),
                KIND = at(14), ITEMS = at(15), ROW_ITEM = at(16), ROW_LOADING = at(17), ROW_SINK = at(18),
                PRESENTER_ITEM = at(19), PRESENTER_REPO = at(20), CURSOR_ID = at(21), CURSOR_ORDER = at(22),
                CURSOR_MODULE = at(23), CURSOR_VALUE = at(24), CURSOR_KIND = at(25), KEY_ID = at(26),
                KEY_ORDER = at(27), EVENT_ITEM = at(28), LEFT = at(29), TOP = at(30), RIGHT = at(31),
                BOTTOM = at(32), LOCAL_READ = at(33), DRAW_CONTENT = at(34), COORDINATES = at(35), BOUNDS_OWNER = at(36),
                BOUNDS = at(37), PLACED_OWNER = at(38), ON_PLACED = at(39), ROWS = at(40), START = at(41),
                END = at(42), REVERSE = at(44), ORIENTATION = at(45),
                PROVIDER_COUNT = at(47), PROVIDER_KEY = at(48), PROVIDER_INDEX = at(49), REPO_KIND_GETTER = at(50);
        private static String at(int index) { return index < ALL.length ? ALL[index] : ""; }
    }

    /** False when this X version exposed no repository timeline getter at patch time. */
    static boolean refreshObservable() {
        return !Names.REPO_KIND_GETTER.isEmpty();
    }

    public static void bind(Object state, Object content, Object composer) {
        if (!main() || content == null || !named(content, Names.CONTENT)) return;
        try {
            Access a = access(composer);
            String kind = enumName(a.kind.get(content));
            FollowingJumpDiagnostics.resume(kind);
            if (!"FOR_YOU".equals(kind) && !"FOLLOWING".equals(kind) && !"RANKED_FOLLOWING".equals(kind)) {
                HOMES.remove(state);
                return;
            }
            Object local = a.localView(composer);
            if (!(local instanceof View view)) { HOMES.remove(state); return; }
            Home current = HOMES.get(state);
            if (current == null || current.view.get() != view || !kind.equals(current.kind)) {
                HOMES.put(state, current = new Home(view, kind));
            }
            current.items = (List<?>) a.timelineItems.get(content);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            HOMES.remove(state);
        }
    }

    public static void noteClick(Object sink, Object event) {
        if (!main() || access == null) return;
        try {
            Access a = access;
            Binding binding = a.binding(a.eventModel.get(event), sink);
            if (binding != null) {
                ATTEMPTS.computeIfAbsent(binding.repo, ignored -> new AutoGapPolicy()).nativeClick(event);
                arm(binding, event, null, true);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Do not interfere with the native click.
        }
    }

    public static void nativeOrigin(Object repo, Object event) {
        if (!main() || access == null) return;
        origin = null;
        try {
            // The call site holds the same wrapper as the button; beforeLoad runs on the loader inside.
            Object loader = loaderRepo(repo, Names.REPO);
            if (loader != null) origin = new Origin(new WeakReference<>(loader), new WeakReference<>(event), access.eventModel.get(event));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // The original repo receives the event even if it cannot be witnessed.
        }
    }

    public static Object withDraw(Object row, Object original, Object composer) {
        if (!main() || original == null) return null;
        try {
            if (!enabled()) return null;
            Access a = access(composer);
            Binding binding = a.binding(a.cursor.get(row), a.sink.get(row));
            if (binding == null || a.loading.getBoolean(row) || !(a.localView(composer) instanceof View view)) return null;
            RowDraw draw = new RowDraw(a, new WeakReference<>(view), row, binding);
            Object placed = a.onPlaced.invoke(null, original, (Function1<Object, Object>) draw::placed);
            return a.drawWithContent.invoke(null, placed, draw);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static Selection select(Binding binding, View view) throws ReflectiveOperationException {
        if (binding == null) return null;
        Selection result = null;
        for (var entry : HOMES.entrySet()) {
            Home home = entry.getValue();
            if (!home.contains(binding.model)) continue;
            View local = home.view.get();
            if (!live(local) || (view != null && local != view)) continue;
            Pose pose = access.pose(entry.getKey());
            Row match = pose == null ? null : pose.visible(binding.gap);
            if (match == null) continue;
            if (result != null) return null;
            result = new Selection(entry.getKey(), home, pose, match);
        }
        return result;
    }

    private static void arm(Binding binding, Object event, View view, boolean manual) throws ReflectiveOperationException {
        Selection target = select(binding, view);
        if (target == null || access.closed(binding.repo)) return;
        FollowingJumpDiagnostics.gapEvent(target.home.kind, manual ? 7 : 8);
        Row above = target.pose.at(target.gap.index - 1);
        Row below = target.pose.at(target.gap.index + 1);
        if (above == null || below == null || !above.post || !below.post || !target.pose.isVisible(below)) {
            note(target.home, "no post on both sides of the button");
            return;
        }
        // Capture at the input, before stock can replace the button with a spinner.
        target.home.followViewport = enabled() && !access.idle(target.state);
        target.home.clicked = new Anchor(new WeakReference<>(binding.repo), new WeakReference<>(event), binding.gap, above, target.gap, below,
                target.pose.start, SystemClock.uptimeMillis());
        FollowingJumpDiagnostics.gapEvent(target.home.kind, 9);
    }

    public static void beforeLoad(Object repo, Object requestType, Object cursor) {
        try {
            FollowingJumpDiagnostics.repository(repo, requestType, Names.REPO, Names.REPO_KIND_GETTER);
        } catch (RuntimeException | LinkageError ignored) {
            // Optional diagnostics cannot block the native repository request.
        }
        if (!main() || access == null) return;
        Origin prior = origin;
        origin = null;
        try {
            Access a = access;
            Gap gap = "GAP".equals(enumName(requestType)) ? a.gap(cursor) : null;
            Object event = gap != null && prior != null && prior.repo.get() == repo && prior.model == cursor ? prior.event.get() : null;
            if (event != null) {
                FLIGHT.stockStarted(repo, event);
                AutoGapPolicy policy = ATTEMPTS.get(repo);
                if (policy != null) policy.nativeStarted(event);
            }
            Home target = null;
            Anchor request = null;
            for (var entry : HOMES.entrySet()) {
                Object state = entry.getKey();
                Home home = entry.getValue();
                if (!live(home.view.get())) { home.pending = null; home.clicked = null; continue; }
                if (home.pending != null && home.pending.repo.get() == repo) home.pending = null;
                Anchor click = home.clicked;
                if (click == null || click.repo.get() != repo) continue;
                if (event == null || click.event.get() != event || !gap.equals(click.gap)) {
                    note(home, "this load was not matched to the tap");
                    continue;
                }
                if (SystemClock.uptimeMillis() - click.time >= 1_500) { note(home, "load started too long after the tap"); continue; }
                home.clicked = null;
                boolean idle = a.idle(state);
                boolean followViewport = enabled() && (home.followViewport || !idle);
                Pose current = a.pose(state);
                String reason = a.closed(repo) ? "timeline closed"
                        // While following, leaving the screen is judged when the posts arrive, not now.
                        : followViewport ? null
                        : !idle ? "list still moving when the load started" : click.mismatch(current);
                home.followViewport = followViewport;
                if (reason != null) { note(home, reason); continue; }
                if (target != null) { note(home, "two lists matched the tap"); return; }
                target = home;
                request = click;
            }
            if (target != null) target.pending = request;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // The original request always runs, even on a host binding mismatch.
        }
    }

    /** A scroll transaction can be a drag or fling. Keep tracking it only in opt-in mode. */
    public static void scrollTransaction(Object state) {
        if (!main()) return;
        Home home = HOMES.get(state);
        if (home == null || (home.clicked == null && home.pending == null)) return;
        try {
            if (enabled()) {
                home.followViewport = true;
                return;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // If settings aren't readable, do not carry an anchor through motion.
        }
        cancelAnchor(state);
    }

    /** An explicit native jump wins over the pending gap adjustment. */
    public static void cancelAnchor(Object state) {
        if (!main()) return;
        Home h = HOMES.get(state);
        if (h == null) return;
        if (h.pending != null || h.clicked != null) note(h, "the list was scrolled while loading");
        h.pending = null;
        h.clicked = null;
        h.followViewport = false;
    }

    public static void beforeMeasure(Object state, Object provider) {
        if (!main()) return;
        Home home = HOMES.get(state);
        if (home == null || home.pending == null || access == null) return;
        Anchor anchor = home.pending;
        try {
            Access a = access;
            String reason = SystemClock.uptimeMillis() - anchor.time >= ANCHOR_TIMEOUT_MS ? "load took too long"
                    : !live(home.view.get()) ? "screen not in front"
                    : anchor.repo.get() == null || a.closed(anchor.repo.get()) ? "timeline closed" : null;
            if (reason != null) { drop(home, reason); return; }
            boolean idle = a.idle(state);
            boolean followViewport = enabled() && (home.followViewport || !idle);
            home.followViewport = followViewport;
            Pose current = a.pose(state);
            Row lower;
            boolean away = false;
            if (followViewport) {
                lower = anchor.visibleLowerPost(current);
                // Scrolled off for now: keep the saved spot, the user may be back before the posts are.
                if (lower == null) { away = true; lower = anchor.below; }
            } else {
                reason = idle ? anchor.mismatch(current) : "list was moving while loading";
                if (reason != null) { drop(home, reason); return; }
                lower = anchor.below;
            }
            a.providerMembers(provider);
            final int count = (int) a.count.invoke(provider);
            final int above = a.locate(provider, anchor.above, count);
            final int below = a.locate(provider, lower, count);
            final int distance = below - above;
            if (above < 0 || below <= above) { drop(home, "a neighboring post left the list"); return; }
            if (distance > MAX_LOADED_ROWS) { drop(home, "too many rows arrived at once (" + distance + ")"); return; }
            boolean newPost = false, stillHasGap = false;
            for (int i = above + 1; i < below; i++) {
                Object key = a.keyAt.invoke(provider, i);
                String id = a.id(key);
                if (id == null) continue; // not a timeline entry, so neither the button nor a post
                if (id.equals(anchor.gap.id)) stillHasGap = true;
                if (postId(id)) newPost = true;
            }
            LoadStep step = loadStep(away, newPost, stillHasGap);
            if (step == LoadStep.APPLY) {
                home.pending = null;
                Object pos = a.position.get(state);
                // Native pre-measure backfills predecessors for negative offsets,
                // then normalizes its recorded layout offset before committing.
                // Do not consume any pending drag/fling delta; stock measure applies it next.
                a.setPosition.invoke(pos, below, -lower.offset);
                a.positionKey.set(pos, lower.key);
                FollowingJumpDiagnostics.gapEvent(home.kind, 6);
            } else if (step == LoadStep.OFF_SCREEN) {
                drop(home, "the button or its posts left the screen");
            } else if (step == LoadStep.NOTHING_NEW) drop(home, "the button went away with no new posts");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            drop(home, "could not read the list (" + ignored.getClass().getSimpleName() + ")");
        }
    }

    enum LoadStep { WAIT, APPLY, OFF_SCREEN, NOTHING_NEW }

    /** What one measure pass does with a saved spot; {@code away} means it can't be applied right now. */
    static LoadStep loadStep(boolean away, boolean newPost, boolean stillHasGap) {
        if (newPost) return away ? LoadStep.OFF_SCREEN : LoadStep.APPLY;
        return stillHasGap ? LoadStep.WAIT : LoadStep.NOTHING_NEW;
    }

    private static void drop(Home home, String reason) {
        home.pending = null;
        note(home, reason);
    }

    /** Recorder only: says why a saved spot was not used. */
    private static void note(Home home, String reason) {
        FollowingJumpDiagnostics.gapDropped(home.kind, reason);
    }

    /**
     * The presenter holds the timeline contract, not necessarily the loader. Home and most other
     * tabs hand it a wrapper that keeps the loader in one field and delegates every load to it.
     * Returns that loader, or null when the object holds none or more than one.
     */
    static Object loaderRepo(Object repo, String loader) throws ReflectiveOperationException {
        if (repo == null || named(repo, loader)) return repo;
        Object found = null;
        for (Field field : repo.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
            field.setAccessible(true);
            Object value = field.get(repo);
            if (!named(value, loader)) continue;
            if (found != null && found != value) return null;
            found = value;
        }
        return found;
    }
    /** A standalone post, or a post inside a conversation module ("...-tweet-123"). */
    static boolean postId(String id) {
        return id != null && (id.startsWith("tweet-") || id.contains("-tweet-"));
    }
    private static boolean main() { return Looper.myLooper() == Looper.getMainLooper(); }
    private static boolean enabled() { return SettingsRegistry.getBooleanOrDefault(SETTING, false); }
    private static boolean named(Object obj, String type) { return obj != null && obj.getClass().getName().equals(type); }
    private static String enumName(Object obj) { return obj instanceof Enum<?> e ? e.name() : ""; }
    private static boolean live(View v) {
        return v != null && v.isAttachedToWindow() && v.isShown() && v.getWindowVisibility() == View.VISIBLE && v.hasWindowFocus();
    }

    record Gap(String id, long order, String cursor) {}
    private record Binding(Object model, Object sink, Object repo, Gap gap) {}
    private record Origin(WeakReference<Object> repo, WeakReference<Object> event, Object model) {}
    record Row(int index, Object key, String id, long order, int offset, int height, boolean post) {}
    record Anchor(WeakReference<Object> repo, WeakReference<Object> event, Gap gap, Row above, Row originalGap, Row below,
                          int start, long time) {
        /** Follow the live offset only while the same gap and lower post are both still visible. */
        Row visibleLowerPost(Pose current) {
            Row now = current == null ? null : current.visible(gap);
            if (now == null || current.start != start || !originalGap.key.equals(now.key)) return null;
            Row upper = current.at(now.index - 1);
            Row lower = current.at(now.index + 1);
            if (upper == null || !above.key.equals(upper.key) || lower == null || !below.key.equals(lower.key)
                    || !current.isVisible(lower)) return null;
            return lower;
        }

        /**
         * Null while the saved spot still holds, else why not. The bottom edge of the list is not
         * compared: bars hiding or showing move it without moving any row.
         */
        String mismatch(Pose current) {
            Row now = current == null ? null : current.visible(gap);
            if (now == null) return "the button is no longer on screen";
            if (current.start != start) return "the top edge of the list moved";
            if (!above.equals(current.at(now.index - 1))) return "the post above the button moved";
            Row lower = current.at(now.index + 1);
            // Loading may resize the cursor but may not move the upper witness,
            // change the lower post, or move it independently of the cursor.
            if (lower == null || below.index != lower.index || !below.key.equals(lower.key) || below.height != lower.height) {
                return "the post below the button changed";
            }
            return GapAnchorGeometry.unchangedOutsideGap(originalGap.offset, originalGap.height,
                    now.offset, now.height, below.offset, lower.offset) ? null : "the post below the button moved";
        }
    }
    private record Selection(Object state, Home home, Pose pose, Row gap) {}
    record Pose(List<Row> rows, int start, int end) {
        boolean isVisible(Row row) { return row.height > 0 && row.offset < end && (long) row.offset + row.height > start; }
        Row at(int index) {
            for (Row row : rows) if (row.index == index) return row;
            return null;
        }
        Row visible(Gap gap) {
            for (Row row : rows) if (gap.id.equals(row.id) && row.order == gap.order && isVisible(row)) return row;
            return null;
        }
    }
    private static final class Home {
        final WeakReference<View> view;
        final String kind;
        Anchor clicked;
        Anchor pending;
        boolean followViewport;
        List<?> items;
        Home(View view, String kind) { this.view = new WeakReference<>(view); this.kind = kind; }
        boolean contains(Object model) {
            if (items != null) for (Object item : items) if (item == model) return true;
            return false;
        }
    }

    private static final class RowDraw implements Function1<Object, Object> {
        final Access a;
        final WeakReference<View> view;
        final Object row;
        final Binding binding;
        Object coordinates;
        RowDraw(Access a, WeakReference<View> view, Object row, Binding binding) {
            this.a = a; this.view = view; this.row = row; this.binding = binding;
        }
        Object placed(Object coords) { coordinates = coords; return null; }

        @Override public Object invoke(Object scope) {
            try {
                a.drawContent(scope);
            } catch (InvocationTargetException e) {
                Throwable t = e.getCause();
                if (t instanceof Error error) throw error;
                if (t instanceof RuntimeException ex) throw ex;
                throw new IllegalStateException(t);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing native draw continuation", e);
            }
            if (!main() || queued) return null;
            try {
                if (eligible()) {
                    queued = MAIN.post(this::request);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // A decode or liveness mismatch never triggers a request.
            }
            return null;
        }
        private boolean eligible() throws ReflectiveOperationException {
            View v = view.get();
            if (!enabled() || !live(v) || a.loading.getBoolean(row) || !clipVisible(v) || a.closed(binding.repo)) return false;
            AutoGapPolicy seen = ATTEMPTS.get(binding.repo);
            if (seen != null && (seen.hasNativeClick() || !seen.canMark(binding.gap.id))) return false;
            if (!RATE.canSend(SystemClock.elapsedRealtime()) || select(binding, v) == null) return false;
            Object previous = FLIGHT.owner();
            return FLIGHT.available(previous != null && a.busy(previous)) && !a.busy(binding.repo);
        }
        private boolean clipVisible(View v) throws ReflectiveOperationException {
            if (coordinates == null || !Boolean.TRUE.equals(a.attached.invoke(coordinates))) return false;
            Object bounds = a.inWindow.invoke(null, coordinates, true);
            float x = a.left.getFloat(bounds), y = a.top.getFloat(bounds);
            float r = a.right.getFloat(bounds), b = a.bottom.getFloat(bounds);
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(r) || !Float.isFinite(b) || r <= x || b <= y) return false;
            Rect frame = new Rect();
            v.getWindowVisibleDisplayFrame(frame);
            int[] window = new int[2], screen = new int[2];
            v.getLocationInWindow(window);
            v.getLocationOnScreen(screen);
            int dx = screen[0] - window[0], dy = screen[1] - window[1];
            return x + dx < frame.right && r + dx > frame.left && y + dy < frame.bottom && b + dy > frame.top;
        }
        @SuppressWarnings("unchecked")
        private void request() {
            queued = false;
            try {
                if (!eligible()) return;
                long now = SystemClock.elapsedRealtime();
                AutoGapPolicy seen = ATTEMPTS.computeIfAbsent(binding.repo, ignored -> new AutoGapPolicy());
                if (!seen.canMark(binding.gap.id) || !RATE.canSend(now)) return;
                Object event = a.event.getConstructor(a.cursorType).newInstance(binding.model);
                arm(binding, event, view.get(), false);
                seen.mark(binding.gap.id);
                RATE.sent(now);
                FLIGHT.reserve(binding.repo, event);
                ((Function1<Object, Object>) binding.sink).invoke(event);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Never cancel a possibly queued native coroutine. The weak
                // ticket stays in flight while that exact event can still run.
            }
        }
    }

    private static Access access(Object composer) throws ReflectiveOperationException {
        if (access == null) access = new Access(composer.getClass());
        return access;
    }

    private static final class Access {
        final Field kind, timelineItems, cursor, loading, sink, presenterCursor, presenterRepo, eventModel;
        final Field cursorId, cursorOrder, cursorModule, cursorValue, cursorKind, rowKeyId, rowKeyOrder;
        final Field activeLoad, closing, manager, position, pendingDelta, positionKey, rows, start, end, reverse, orientation;
        final Method consume, onPlaced, drawWithContent, attached, inWindow;
        private Method drawContent, index, key, extent;
        private Field offset;
        final Method measure, scrolling, setPosition;
        private Method count, keyAt, cachedIndex;
        final Field top, left, right, bottom;
        final Class<?> cursorType, event, sinkType;
        final Object viewLocal;

        Access(Class<?> composerType) throws ReflectiveOperationException {
            ClassLoader l = composerType.getClassLoader();
            viewLocal = load(l, "androidx.compose.ui.platform.AndroidCompositionLocals_androidKt").getField("f").get(null);
            Method consumer = null;
            for (Method method : composerType.getMethods()) {
                if (method.getName().equals(Names.LOCAL_READ) && method.getParameterTypes().length == 1
                        && method.getParameterTypes()[0].isInstance(viewLocal)) {
                    if (consumer != null) throw new NoSuchMethodException("Composer CompositionLocal read is ambiguous");
                    consumer = method;
                }
            }
            if (consumer == null) throw new NoSuchMethodException("Composer CompositionLocal read");
            consume = consumer;
            Class<?> content = load(l, Names.CONTENT);
            kind = content.getField(Names.KIND); timelineItems = content.getField(Names.ITEMS);
            Class<?> cursorRow = load(l, Names.ROW);
            cursor = cursorRow.getField(Names.ROW_ITEM); loading = cursorRow.getField(Names.ROW_LOADING);
            sink = cursorRow.getField(Names.ROW_SINK);
            sinkType = load(l, Names.SINK);
            Class<?> presenter = load(l, Names.PRESENTER);
            presenterCursor = presenter.getField(Names.PRESENTER_ITEM); presenterRepo = presenter.getField(Names.PRESENTER_REPO);
            cursorType = cursor.getType();
            cursorId = cursorType.getField(Names.CURSOR_ID); cursorOrder = cursorType.getField(Names.CURSOR_ORDER);
            cursorModule = cursorType.getField(Names.CURSOR_MODULE);
            cursorValue = cursorType.getField(Names.CURSOR_VALUE); cursorKind = cursorType.getField(Names.CURSOR_KIND);
            Class<?> keyClass = load(l, Names.KEY);
            rowKeyId = keyClass.getField(Names.KEY_ID); rowKeyOrder = keyClass.getField(Names.KEY_ORDER);
            event = load(l, Names.EVENT);
            eventModel = event.getField(Names.EVENT_ITEM);
            manager = load(l, Names.REPO).getField(Names.MANAGER);
            // With no in-flight set the repository field is the latest load's Job itself.
            activeLoad = Names.ACTIVE.isEmpty() ? null : manager.getType().getField(Names.ACTIVE);
            closing = Names.CLOSING.isEmpty() ? null : manager.getType().getField(Names.CLOSING);
            Class<?> modifier = load(l, "androidx.compose.ui.Modifier");
            Class<?> layout = load(l, Names.PLACED_OWNER), coords = load(l, Names.COORDINATES);
            onPlaced = layout.getMethod(Names.ON_PLACED, modifier, Function1.class);
            attached = coords.getMethod(Names.ATTACHED); inWindow = load(l, Names.BOUNDS_OWNER).getMethod(Names.BOUNDS, coords, boolean.class);
            Class<?> bounds = inWindow.getReturnType();
            left = bounds.getField(Names.LEFT); top = bounds.getField(Names.TOP);
            right = bounds.getField(Names.RIGHT); bottom = bounds.getField(Names.BOTTOM);
            drawWithContent = load(l, Names.DRAW).getMethod(Names.DRAW_WITH_CONTENT, modifier, Function1.class);
            Class<?> state = load(l, Names.STATE);
            measure = state.getMethod("h"); scrolling = state.getMethod("a"); pendingDelta = state.getField("h");
            position = state.getField("e"); positionKey = position.getType().getField("e");
            setPosition = position.getType().getMethod("a", int.class, int.class);
            Class<?> result = measure.getReturnType();
            rows = result.getField(Names.ROWS); start = result.getField(Names.START); end = result.getField(Names.END);
            reverse = result.getField(Names.REVERSE); orientation = result.getField(Names.ORIENTATION);
        }
        // The measured row, list provider and draw scope classes come from the live objects.
        void drawContent(Object scope) throws ReflectiveOperationException {
            if (drawContent == null) drawContent = scope.getClass().getMethod(Names.DRAW_CONTENT);
            drawContent.invoke(scope);
        }
        private void rowMembers(Class<?> type) throws ReflectiveOperationException {
            if (index != null && index.getDeclaringClass().isAssignableFrom(type)) return;
            index = type.getMethod("getIndex"); key = type.getMethod("getKey");
            offset = type.getField("p"); extent = type.getMethod("a");
        }
        private void providerMembers(Object provider) throws ReflectiveOperationException {
            if (count != null && count.getDeclaringClass().isInstance(provider)) return;
            Class<?> type = provider.getClass();
            count = type.getMethod(Names.PROVIDER_COUNT); keyAt = type.getMethod(Names.PROVIDER_KEY, int.class);
            cachedIndex = type.getMethod(Names.PROVIDER_INDEX, Object.class);
        }
        // The sink is a shared synthetic lambda, so the captured presenter is found by its class.
        Object sinkPresenter(Object callback) throws ReflectiveOperationException {
            if (!sinkType.isInstance(callback)) return null;
            Object presenter = null;
            for (Field field : sinkType.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                Object value = field.get(callback);
                if (value == null || !named(value, Names.PRESENTER)) continue;
                if (presenter != null && presenter != value) return null; // two presenters captured: don't guess
                presenter = value;
            }
            return presenter;
        }
        static Class<?> load(ClassLoader l, String name) throws ReflectiveOperationException { return Class.forName(name, false, l); }
        private volatile Object foundViewLocal;

        /** The Android View local is lettered differently between builds, so it is told by its value. */
        Object localView(Object composer) throws ReflectiveOperationException {
            Object known = foundViewLocal;
            Object value = consume.invoke(composer, known != null ? known : viewLocal);
            if (known != null || value instanceof View) return value;
            Class<?> holder = load(composer.getClass().getClassLoader(),
                    "androidx.compose.ui.platform.AndroidCompositionLocals_androidKt");
            for (Field field : holder.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType() != viewLocal.getClass()) continue;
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
        boolean idle(Object state) throws ReflectiveOperationException {
            return GapAnchorGeometry.atRest(Boolean.TRUE.equals(scrolling.invoke(state)), pendingDelta.getFloat(state));
        }
        boolean closed(Object repo) throws ReflectiveOperationException {
            return closing != null && ((AtomicBoolean) closing.get(manager.get(repo))).get();
        }
        boolean busy(Object repo) throws ReflectiveOperationException {
            if (activeLoad != null) return !((Collection<?>) activeLoad.get(manager.get(repo))).isEmpty();
            Object job = ((AtomicReference<?>) manager.get(repo)).get();
            if (job == null) return false;
            // Job's methods are renamed, but its description keeps the state word.
            String state = job.toString();
            return !state.contains("{Completed}") && !state.contains("{Cancelled}");
        }
        Binding binding(Object model, Object callback) throws ReflectiveOperationException {
            Gap gap = gap(model);
            if (gap == null || !named(callback, Names.SINK)) return null;
            Object presenter = sinkPresenter(callback);
            if (!named(presenter, Names.PRESENTER) || !gap.equals(gap(presenterCursor.get(presenter)))) return null;
            Object repo = loaderRepo(presenterRepo.get(presenter), Names.REPO);
            return repo != null ? new Binding(model, callback, repo, gap) : null;
        }
        Gap gap(Object model) throws ReflectiveOperationException {
            if (!cursorType.isInstance(model) || !"Gap".equals(enumName(cursorKind.get(model))) || cursorModule.get(model) != null) return null;
            String id = (String) cursorId.get(model), value = (String) cursorValue.get(model);
            return id == null || id.isEmpty() || value == null || value.isEmpty() ? null : new Gap(id, cursorOrder.getLong(model), value);
        }
        String id(Object key) throws ReflectiveOperationException {
            return rowKeyId.getDeclaringClass().isInstance(key) ? (String) rowKeyId.get(key) : null;
        }
        Pose pose(Object state) throws ReflectiveOperationException {
            Object result = measure.invoke(state);
            if (result == null || reverse.getBoolean(result) || !"Vertical".equals(enumName(orientation.get(result)))) return null;
            var measured = (List<?>) rows.get(result);
            if (measured.isEmpty() || measured.size() > 128) return null;
            var view = new java.util.ArrayList<Row>(measured.size());
            for (Object r : measured) {
                rowMembers(r.getClass());
                Object k = key.invoke(r);
                String id = id(k);
                if (id != null) view.add(new Row((int) index.invoke(r), k, id, rowKeyOrder.getLong(k),
                        offset.getInt(r), (int) extent.invoke(r), postId(id)));
            }
            return new Pose(view, start.getInt(result), end.getInt(result));
        }
        int locate(Object provider, Row witness, int size) throws ReflectiveOperationException {
            providerMembers(provider);
            if (witness.index >= 0 && witness.index < size && Objects.equals(keyAt.invoke(provider, witness.index), witness.key)) {
                return witness.index;
            }
            int hit = (int) cachedIndex.invoke(provider, witness.key);
            if (hit >= 0 && hit < size && Objects.equals(keyAt.invoke(provider, hit), witness.key)) return hit;
            final int first = Math.max(0, witness.index - 24), end = Math.min(size, witness.index + MAX_LOADED_ROWS + 1);
            for (int i = first; i < end; i++) if (Objects.equals(keyAt.invoke(provider, i), witness.key)) return i;
            return -1;
        }
    }
}

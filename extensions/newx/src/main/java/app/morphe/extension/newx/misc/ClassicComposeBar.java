package app.morphe.extension.newx.misc;

import android.app.Activity;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.newx.timeline.PatchPathDiagnostics;
import app.morphe.extension.newx.timeline.ClassicComposeIcon;
import app.morphe.extension.shared.StringRef;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/** A presentation-only row. The marker never enters the host's tab model or navigation state. */
public final class ClassicComposeBar {
    private static final String SETTING = "newx.experimental.compose_in_nav_bar";
    private static final int FAB_GROUP = 0x36C29A71;
    private static final int SLOT_GROUP = 0x36C29A72;
    private static final int GLASS_SLOT_GROUP = 0x36C29A73;
    private static final Map<View, Session> SESSIONS = new WeakHashMap<>();
    private static final Map<Object, WeakReference<Lease>> MARKERS = new IdentityHashMap<>();
    private static final Map<Object, WeakReference<Lease>> GLASS_MARKERS = new IdentityHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Access access;

    /**
     * Names X changes per build, set by the patch: remembered, forgotten and abandoned callbacks,
     * state factory class and method, tab data class, floating button content class.
     */
    private static String hostNames() {
        return "";
    }

    private ClassicComposeBar() {}

    static boolean enabled() { return SettingsRegistry.getBooleanOrDefault(SETTING, false); }

    /** Called inside the actual FAB composition, immediately before its native render call. */
    public static boolean bind(Object owner, Function0<?> click, Object composer, boolean originalHidden) {
        boolean enabled = enabled();
        if (!enabled || owner == null || click == null || originalHidden) {
            PatchPathDiagnostics.composeFab(0, enabled, originalHidden ? 1 : 0);
            return originalHidden;
        }
        int bucket = 0;
        try {
            Access a = resolve(composer);
            String kind = tabName(a.fabKind.get(owner));
            if (PatchPathDiagnostics.isRecording()) bucket = PatchPathDiagnostics.tabBucket(kind);
            Session session = a.session(composer);
            if (kind == null || session == null) {
                PatchPathDiagnostics.composeFab(bucket, true, 2);
                return originalHidden;
            }
            session.observe();
            Lease remembered = remember(a, composer, FAB_GROUP, new Lease(session, kind, owner, click));
            boolean replaced = remembered != null && session.shown() == remembered;
            // Hiding the navigation row must not resurrect Home's native floating button.
            // Require a committed center slot for this exact owner in this attached session.
            boolean retainedHome = remembered != null && session.ownsHomeReplacement(kind, owner);
            PatchPathDiagnostics.composeFab(bucket, true, replaced || retainedHome ? 3 : 4);
            return replaced || retainedHome;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            PatchPathDiagnostics.composeFab(bucket, true, 5);
            return originalHidden;
        }
    }

    public static Set<?> entriesForHolder(Set<?> raw, Object composer, Object holder) {
        if (!enabled()) { PatchPathDiagnostics.composeBar(false, 0, sizeBucket(raw), 0); return raw; }
        Object selected = selectedTab(raw, holder);
        if (selected == null) {
            returnToStock(access, composer, SLOT_GROUP, null);
            PatchPathDiagnostics.composeBar(false, 0, sizeBucket(raw), 5); return raw;
        }
        return entries(raw, composer, selected);
    }

    /** The holder's one value of the same enum as the bar's keys: the selected tab. */
    static Object selectedTab(Set<?> raw, Object holder) {
        try {
            Object first = raw.iterator().next();
            Class<?> tabs = ((Enum<?>) ((Map.Entry<?, ?>) first).getKey()).getDeclaringClass();
            Object selected = null;
            for (java.lang.reflect.Field field : holder.getClass().getFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                Object value = field.get(holder);
                if (!tabs.isInstance(value)) continue;
                if (selected != null) return null; // two tab values: don't guess
                selected = value;
            }
            return selected;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /** Only replaces the iterator input of supported bottom-bar renderers, never the supplied map. */
    public static Set<?> entries(Set<?> raw, Object composer, Object selected) {
        int bucket = PatchPathDiagnostics.isRecording() ? PatchPathDiagnostics.tabBucket(selected) : 0;
        int count = PatchPathDiagnostics.isRecording() ? sizeBucket(raw) : 0;
        if (!enabled()) { PatchPathDiagnostics.composeBar(false, bucket, count, 0); return raw; }
        Access a = null;
        Session session = null;
        try {
            a = resolve(composer);
            session = a.session(composer);
            if (session == null) {
                returnToStock(a, composer, SLOT_GROUP, null);
                PatchPathDiagnostics.composeBar(false, bucket, count, 2); return raw;
            }
            if (raw == null || raw.isEmpty()) {
                returnToStock(a, composer, SLOT_GROUP, session);
                PatchPathDiagnostics.composeBar(false, bucket, count, 0); return raw;
            }
            session.observe();
            String kind = tabName(selected);
            Lease target = kind == null ? null : session.active(kind);
            List<String> nativeTabs = new ArrayList<>(raw.size());
            for (Object item : raw) {
                if (!(item instanceof Map.Entry) || !(((Map.Entry<?, ?>) item).getKey() instanceof Enum)) {
                    returnToStock(a, composer, SLOT_GROUP, session);
                    PatchPathDiagnostics.composeBar(false, bucket, count, 2); return raw;
                }
                nativeTabs.add(((Enum<?>) ((Map.Entry<?, ?>) item).getKey()).name());
            }
            int slot = NavBarConfig.shared().composeSlot(nativeTabs);
            if (target != null && slot >= 0 && selected instanceof Enum) {
                if (target.marker == null) {
                    // Negative is an impossible native badge count; no unread flag for this action.
                    target.marker = a.tabData.newInstance(Integer.MIN_VALUE, false);
                    MARKERS.put(target.marker, new WeakReference<>(target));
                }
                Set<Object> displayed = new LinkedHashSet<>(raw.size() + 1);
                int index = 0;
                Map.Entry<Object, Object> action = new AbstractMap.SimpleImmutableEntry<>(selected, target.marker);
                for (Object item : raw) {
                    if (index++ == slot) displayed.add(action);
                    displayed.add(item);
                }
                if (index == slot) displayed.add(action);
                if (displayed.size() == raw.size() + 1) {
                    remember(a, composer, SLOT_GROUP, new Slot(session, kind, target));
                    PatchPathDiagnostics.composeBar(false, bucket, count, 3);
                    return displayed;
                }
            }
            returnToStock(a, composer, SLOT_GROUP, session);
            PatchPathDiagnostics.composeBar(false, bucket, count, 4);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            returnToStock(a, composer, SLOT_GROUP, session);
            PatchPathDiagnostics.composeBar(false, bucket, count, 5);
        }
        return raw;
    }

    /** Only the glass renderer sees this key. It is not a navigation enum. */
    private static final class GlassAction {
        final Object iconCarrier;
        final Object iconData;
        final Function0<?> click;
        GlassAction(Object iconCarrier, Object iconData, Function0<?> click) {
            this.iconCarrier = iconCarrier; this.iconData = iconData; this.click = click;
        }
    }

    public static List<?> glassItems(List<?> raw, Object composer, Object selected) {
        int bucket = PatchPathDiagnostics.isRecording() ? PatchPathDiagnostics.tabBucket(selected) : 0;
        int count = PatchPathDiagnostics.isRecording() ? sizeBucket(raw) : 0;
        if (!enabled()) { PatchPathDiagnostics.composeBar(true, bucket, count, 0); return raw; }
        Access a = null;
        Session session = null;
        try {
            a = resolve(composer);
            session = a.session(composer);
            if (session == null) {
                returnToStock(a, composer, GLASS_SLOT_GROUP, null);
                PatchPathDiagnostics.composeBar(true, bucket, count, 2); return raw;
            }
            if (raw == null || raw.isEmpty()) {
                returnToStock(a, composer, GLASS_SLOT_GROUP, session);
                PatchPathDiagnostics.composeBar(true, bucket, count, 0); return raw;
            }
            session.observe();
            String kind = tabName(selected);
            Lease target = kind == null ? null : session.active(kind);
            List<String> nativeTabs = new ArrayList<>(raw.size());
            for (Object item : raw) {
                if (!(item instanceof Enum)) {
                    returnToStock(a, composer, GLASS_SLOT_GROUP, session);
                    PatchPathDiagnostics.composeBar(true, bucket, count, 2); return raw;
                }
                nativeTabs.add(((Enum<?>) item).name());
            }
            int index = NavBarConfig.shared().composeSlot(nativeTabs);
            if (target == null || index < 0 || !raw.contains(selected)) {
                returnToStock(a, composer, GLASS_SLOT_GROUP, session);
                PatchPathDiagnostics.composeBar(true, bucket, count, 4);
                return raw;
            }
            if (target.glassMarker == null) {
                target.glassMarker = a.tabData.newInstance(Integer.MIN_VALUE, false);
                MARKERS.put(target.glassMarker, new WeakReference<>(target));
                GLASS_MARKERS.put(target.glassMarker, new WeakReference<>(target));
            }
            if (target.glass == null || target.glass.iconCarrier != selected) {
                target.glass = new GlassAction(selected, target.glassMarker, target.action);
            }
            // First commit the destination's eligible slot. The next shared Compose
            // invalidation gives both the native FAB and this row the same ready lease.
            // Until then show the unmodified row and let the destination's own FAB work.
            boolean ready = session.glassReady(target);
            Slot plan = remember(a, composer, GLASS_SLOT_GROUP, new Slot(session, kind, target,
                    ready ? Slot.GLASS_DRAWN : Slot.GLASS_WAITING));
            if (!ready || plan == null) return raw;
            List<Object> displayed = new ArrayList<>(raw);
            displayed.add(index, target.glass);
            PatchPathDiagnostics.composeBar(true, bucket, count, 3);
            return displayed;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            returnToStock(a, composer, GLASS_SLOT_GROUP, session);
            PatchPathDiagnostics.composeBar(true, bucket, count, 5);
            return raw;
        }
    }

    /** A rendered stock fallback is different from the navigation bar simply going off-screen. */
    private static void returnToStock(Access a, Object composer, int group, Session session) {
        Access current = a == null ? access : a;
        if (current == null) return;
        try {
            if (session == null) session = current.existingSession(composer);
            if (session != null) remember(current, composer, group, new Slot(session, null, null, Slot.STOCK));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            if (session != null) session.clearReplacement();
        }
    }

    private static int sizeBucket(java.util.Collection<?> values) {
        return values == null ? -1 : Math.min(values.size(), 6);
    }

    /** The carrier is only used inside the static icon renderer, never for interaction. */
    public static boolean isGlassAction(Object item) { return item instanceof GlassAction; }

    public static Object glassIconCarrier(Object item) {
        return item instanceof GlassAction ? ((GlassAction) item).iconCarrier : item;
    }
    public static Object glassIconData(Object item, Object stock) {
        return item instanceof GlassAction ? ((GlassAction) item).iconData : stock;
    }
    public static Function0<?> glassClick(Object item, Function0<?> stock) {
        // Bypasses stock selection bookkeeping, including the pending highlight index.
        return item instanceof GlassAction ? ((GlassAction) item).click : stock;
    }
    public static Object[] glassPointerKeys(Object[] stock, List<?> displayed) {
        if (glassIndex(displayed) < 0) return stock;
        // Restart the pointer handler if the presentation order changes, even at equal size.
        Object[] next = Arrays.copyOf(stock, stock.length + 1);
        next[stock.length] = displayed;
        return next;
    }
    @SuppressWarnings("unchecked")
    public static Function1<?, ?> glassDrag(List<?> displayed, Function1<?, ?> stock) {
        int index = glassIndex(displayed);
        if (index < 0) return stock;
        // Unlike a tap, dropping the selection bubble onto Compose must not open anything.
        return (Function1<Object, Object>) value -> {
            if (!(value instanceof Integer)) return null;
            int destination = (Integer) value;
            if (destination < 0 || destination >= displayed.size() || destination == index) return null;
            return ((Function1<Object, ?>) stock).invoke(value);
        };
    }
    static int glassIndex(List<?> displayed) {
        for (int i = 0; i < displayed.size(); i++) if (displayed.get(i) instanceof GlassAction) return i;
        return -1;
    }

    private static String tabName(Object object) {
        if (!(object instanceof Enum)) return null;
        String name = ((Enum<?>) object).name();
        return "COMMUNITY".equals(name) ? "COMMUNITIES" : name;
    }

    public static boolean isAction(Object data) {
        if (!enabled() || data == null) return false;
        if (MARKERS.containsKey(data)) return true;
        Access current = access;
        if (current == null || !current.badge.getDeclaringClass().isInstance(data)) return false;
        try { return current.badge.getInt(data) == Integer.MIN_VALUE; }
        catch (ReflectiveOperationException | RuntimeException ignored) { return false; }
    }
    public static boolean selected(Object data, boolean original) { return !isAction(data) && original; }
    public static Function0<?> click(Object data, Function0<?> original) {
        if (!isAction(data)) return original;
        WeakReference<Lease> ref = MARKERS.get(data);
        Lease lease = ref == null ? null : ref.get();
        // A disposed marker never runs the original tab callback.
        return lease == null ? NO_CLICK : lease.action;
    }
    private static final Function0<?> NO_CLICK = () -> null;

    public static Object icon(Object data, Object ordinary, Object compose) {
        return isAction(data) ? ClassicComposeIcon.selectBar(compose, GLASS_MARKERS.containsKey(data)) : ordinary;
    }
    public static String title(Object data, String ordinary) {
        return isAction(data) ? StringRef.str("piko_newx_classic_compose_action") : ordinary;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Remembered> T remember(Access a, Object composer, int group, T candidate)
            throws ReflectiveOperationException {
        a.start.invoke(composer, group);
        try {
            Object value = a.get.invoke(composer);
            if (value != null && Proxy.isProxyClass(value.getClass())) {
                InvocationHandler previous = Proxy.getInvocationHandler(value);
                if (candidate.same(previous)) return (T) previous;
            }
            Object proxy = Proxy.newProxyInstance(a.observer.getClassLoader(), new Class<?>[] {a.observer}, candidate);
            a.update.invoke(composer, proxy);
            return candidate;
        } finally {
            a.end.invoke(composer, false);
        }
    }

    private abstract static class Remembered implements InvocationHandler {
        abstract boolean same(InvocationHandler other);
        abstract void mount();
        abstract void unmount();

        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            String[] host = hostNames().split("\\|");
            if (args == null && host.length == 15) {
                if (name.equals(host[0])) { mount(); return null; } // stock Compose onRemembered
                if (name.equals(host[1])) { unmount(); return null; } // stock Compose onForgotten
                if (name.equals(host[2])) return null; // stock Compose onAbandoned, was never mounted
            }
            switch (name) {
                case "equals": return args != null && args.length == 1 && proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "Compose action lifetime";
                default: throw new IllegalStateException("Unexpected Compose observer callback");
            }
        }
    }

    private static final class Lease extends Remembered {
        final Session session;
        final String kind;
        final Object owner;
        final Function0<?> nativeClick;
        final Function0<?> action;
        final int generation;
        Object marker, glassMarker;
        GlassAction glass;

        Lease(Session session, String kind, Object owner, Function0<?> click) {
            this.session = session; this.kind = kind; this.owner = owner; this.nativeClick = click;
            this.generation = session.generation;
            action = () -> {
                if (session.current(generation) && session.active(kind) == this && session.shown() == this && enabled()) {
                    return nativeClick.invoke();
                }
                return null;
            };
        }
        @Override boolean same(InvocationHandler other) {
            return other instanceof Lease && ((Lease) other).session == session && ((Lease) other).owner == owner
                    && ((Lease) other).nativeClick == nativeClick && ((Lease) other).generation == generation;
        }
        @Override void mount() {
            if (!session.current(generation)) return;
            session.active.put(kind, new WeakReference<>(this));
            session.invalidate();
        }
        @Override void unmount() {
            if (session.active(kind) == this) { session.active.remove(kind); session.invalidate(); }
            if (marker != null) MARKERS.remove(marker);
            if (glassMarker != null) {
                MARKERS.remove(glassMarker);
                GLASS_MARKERS.remove(glassMarker);
            }
        }
    }

    private static final class Slot extends Remembered {
        final Session session;
        final String kind;
        static final int REGULAR = 0, GLASS_WAITING = 1, GLASS_DRAWN = 2, STOCK = 3;
        final Lease target;
        final int generation, presentation;
        final long replacementEpoch;
        Slot(Session session, String kind, Lease target) { this(session, kind, target, REGULAR); }
        Slot(Session session, String kind, Lease target, int presentation) {
            this.session = session;
            this.kind = kind;
            this.target = target;
            this.presentation = presentation;
            this.generation = session.generation;
            this.replacementEpoch = session.replacementEpoch;
        }
        @Override boolean same(InvocationHandler other) {
            return other instanceof Slot && ((Slot) other).session == session && ((Slot) other).target == target
                    && java.util.Objects.equals(((Slot) other).kind, kind) && ((Slot) other).generation == generation
                    && ((Slot) other).presentation == presentation && ((Slot) other).replacementEpoch == replacementEpoch;
        }
        @Override void mount() {
            if (!session.current(generation) || session.replacementEpoch != replacementEpoch) return;
            if (presentation == STOCK) {
                session.clearReplacement();
                return;
            }
            Slot previous = session.slot == null ? null : session.slot.get();
            Object oldHome = session.homeReplacementOwner();
            session.slot = new WeakReference<>(this);
            if ("HOME".equals(kind)) {
                if (target == null || presentation == GLASS_WAITING && target.owner != oldHome) {
                    session.homeOwner = null;
                } else if (presentation != GLASS_WAITING) {
                    session.homeOwner = new WeakReference<>(target.owner);
                }
            }
            if ((previous == null ? null : previous.target) != target || oldHome != session.homeReplacementOwner()
                    || presentation != REGULAR && !session.glassReady(target) && target != null) session.invalidate();
        }
        @Override void unmount() {
            if (session.slot != null && session.slot.get() == this) {
                session.slot = null;
                if (target != null) session.invalidate();
            }
        }
    }

    private static final class Session implements View.OnAttachStateChangeListener {
        final Access access;
        final Object tickState;
        final WeakReference<Activity> activity;
        final WeakReference<View> host;
        final Map<String, WeakReference<Lease>> active = new HashMap<>();
        WeakReference<Slot> slot;
        WeakReference<Lease> readyGlass;
        WeakReference<Object> homeOwner;
        int tick, generation;
        long replacementEpoch;
        boolean pending;
        final Runnable writeTick = this::updateTick;
        Session(Access access, Activity activity, View host) throws ReflectiveOperationException {
            this.access = access;
            this.activity = new WeakReference<>(activity);
            this.host = new WeakReference<>(host);
            tickState = access.stateFactory.invoke(null, 0);
            host.addOnAttachStateChangeListener(this);
        }
        Lease active(String kind) {
            WeakReference<Lease> reference = active.get(kind);
            return reference == null ? null : reference.get();
        }
        Lease shown() {
            Slot shown = slot == null ? null : slot.get();
            if (shown == null) return null;
            return shown.presentation == Slot.REGULAR || glassReady(shown.target) ? shown.target : null;
        }
        boolean glassReady(Lease target) {
            return target != null && readyGlass != null && readyGlass.get() == target
                    && current(target.generation) && active(target.kind) == target;
        }
        void clearReplacement() {
            boolean changed = shown() != null || homeReplacementOwner() != null || readyGlass != null;
            replacementEpoch++;
            slot = null;
            readyGlass = null;
            homeOwner = null;
            if (changed) invalidate();
        }
        Object homeReplacementOwner() { return homeOwner == null ? null : homeOwner.get(); }
        boolean ownsHomeReplacement(String kind, Object owner) {
            return "HOME".equals(kind) && owner != null && homeReplacementOwner() == owner && alive();
        }
        boolean alive() {
            Activity current = activity.get();
            View view = host.get();
            return view != null && view.isAttachedToWindow() && current != null && !current.isDestroyed() && !current.isFinishing();
        }
        boolean current(int epoch) { return epoch == generation && alive(); }
        @Override public void onViewAttachedToWindow(View view) { invalidate(); }
        @Override public void onViewDetachedFromWindow(View view) {
            generation++;
            active.clear();
            slot = null;
            readyGlass = null;
            homeOwner = null;
            MAIN.removeCallbacks(writeTick);
            pending = false;
        }
        void observe() throws ReflectiveOperationException { access.stateGet.invoke(tickState); }
        void invalidate() {
            if (pending || !alive()) return;
            pending = MAIN.post(writeTick);
        }
        private void updateTick() {
            pending = false;
            if (!alive()) return;
            Slot plan = slot == null ? null : slot.get();
            Lease target = plan == null || plan.presentation == Slot.REGULAR ? null : plan.target;
            readyGlass = target != null && current(target.generation) && active(target.kind) == target
                    ? new WeakReference<>(target) : null;
            try { access.stateSet.invoke(tickState, ++tick); }
            catch (ReflectiveOperationException | RuntimeException ignored) { clearReplacement(); }
        }
    }

    private static Access resolve(Object composer) throws ReflectiveOperationException {
        if (access == null) access = new Access(composer.getClass());
        return access;
    }

    private static final class Access {
        final Class<?> observer;
        final Method start, end, get, update, stateFactory, stateGet, stateSet;
        final java.lang.reflect.Constructor<?> tabData;
        final java.lang.reflect.Field fabKind, badge;
        private final Method context;
        private final Class<?> locals;
        private Object viewKey;

        Access(Class<?> composer) throws ReflectiveOperationException {
            ClassLoader l = composer.getClassLoader();
            String[] host = hostNames().split("\\|");
            if (host.length != 15) throw new NoSuchMethodException("Compose names were not patched in");
            observer = Class.forName(host[7], false, l);
            observer.getMethod(host[0]); observer.getMethod(host[1]); observer.getMethod(host[2]);
            start = composer.getMethod(host[12], int.class);
            end = composer.getMethod(host[13], boolean.class);
            get = composer.getMethod(host[8]);
            update = composer.getMethod(host[9], Object.class);
            Method local = null;
            for (Method method : composer.getMethods()) {
                if (host[14].equals(method.getName()) && method.getParameterTypes().length == 1
                        && method.getParameterTypes()[0].getName().startsWith("androidx.compose.runtime.")) {
                    if (local != null) throw new NoSuchMethodException("Composer CompositionLocal read is ambiguous");
                    local = method;
                }
            }
            if (local == null) throw new NoSuchMethodException("Composition local reader");
            context = local;
            locals = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt", false, l);
            stateFactory = Class.forName(host[3], false, l).getMethod(host[4], Object.class);
            stateGet = stateFactory.getReturnType().getMethod("getValue");
            stateSet = stateFactory.getReturnType().getMethod("setValue", Object.class);
            tabData = Class.forName(host[5], false, l).getConstructor(int.class, boolean.class);
            badge = tabData.getDeclaringClass().getField(host[10]);
            fabKind = Class.forName(host[6], false, l).getField(host[11]);
        }

        /** The hosting view. Its local's field name differs between builds, so find it by value. */
        private Object view(Object composer) throws ReflectiveOperationException {
            if (viewKey != null) return context.invoke(composer, viewKey);
            for (java.lang.reflect.Field field : locals.getFields()) {
                if (!context.getParameterTypes()[0].isAssignableFrom(field.getType())) continue;
                Object key = field.get(null);
                Object value;
                try { value = context.invoke(composer, key); }
                catch (java.lang.reflect.InvocationTargetException ignored) { continue; }
                if (value instanceof View) {
                    viewKey = key;
                    return value;
                }
            }
            return null;
        }

        Session existingSession(Object composer) throws ReflectiveOperationException {
            Object origin = view(composer);
            return origin instanceof View ? SESSIONS.get((View) origin) : null;
        }

        Session session(Object composer) throws ReflectiveOperationException {
            Object origin = view(composer);
            if (!(origin instanceof View) || !((View) origin).isAttachedToWindow()) return null;
            View host = (View) origin;
            Object local = host.getContext();
            for (int depth = 0; depth < 12; depth++) {
                if (local instanceof Activity) {
                    Activity activity = (Activity) local;
                    if (activity.isDestroyed() || activity.isFinishing()) return null;
                    Session current = SESSIONS.get(host);
                    if (current == null) { current = new Session(this, activity, host); SESSIONS.put(host, current); }
                    return current;
                }
                if (!(local instanceof ContextWrapper)) return null;
                local = ((ContextWrapper) local).getBaseContext();
            }
            return null;
        }
    }
}

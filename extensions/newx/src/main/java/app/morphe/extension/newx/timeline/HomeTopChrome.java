package app.morphe.extension.newx.timeline;

import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import kotlin.jvm.functions.Function0;

/** Home's native Material top state follows its current shell controller while Reverse is on. */
public final class HomeTopChrome {
    private static Handler main;
    private static volatile boolean failed;
    private static final WeakHashMap<Object, Binding> BINDINGS = new WeakHashMap<>();
    private static Access access;

    private HomeTopChrome() {}

    /** "chrome owner class|composition local field|bottom controller field", set by the patch. */
    private static String chromeNames() {
        return "";
    }

    public static void bind(Object homeBehavior, Object composer) {
        if (failed) return;
        try {
            if (!ReverseBarAutoHide.enabled() || homeBehavior == null || composer == null) return;
            Object observer;
            Access a = access;
            if (a == null) access = a = new Access(homeBehavior.getClass(), composer.getClass());
            observer = a.observer.get(homeBehavior);
            if (observer == null) return;
            Object provider = a.consume.invoke(composer, a.chromeLocal.get(null));
            Object controller = provider == null ? null : a.controller(provider);
            if (controller == null) {
                synchronized (BINDINGS) { BINDINGS.remove(observer); }
                return;
            }
            // Read the native snapshot during composition, then update top state only after
            // a successful Compose commit. Never write to the two state stores in composition.
            boolean visible = a.visible(controller);
            Object state = a.topState.invoke(homeBehavior);
            if (state == null) {
                synchronized (BINDINGS) { BINDINGS.remove(observer); }
                return;
            }
            // Do not observe the top state in composition. It is the output we update below,
            // and a native layout writer can otherwise feed the change back into this callback.
            Object key = observer;
            Access resolved = a;
            a.sideEffect.invoke(null, composer, (Function0<Object>) () -> {
                if (!failed) {
                    try {
                        Binding binding;
                        synchronized (BINDINGS) {
                            Binding previous = BINDINGS.get(key);
                            binding = new Binding(visible, previous != null && previous.active);
                            BINDINGS.put(key, binding);
                        }
                        if (!apply(key, state, resolved, binding) && !failed) {
                            WeakReference<Object> afterLayout = new WeakReference<>(key);
                            Handler handler = main;
                            if (handler == null) main = handler = new Handler(Looper.getMainLooper());
                            handler.postDelayed(() -> {
                                if (failed) return;
                                try {
                                    Object mounted = afterLayout.get();
                                    if (mounted != null) apply(mounted, state, resolved, binding);
                                } catch (Throwable failure) {
                                    fail("retry", failure);
                                }
                            }, 24);
                        }
                    } catch (Throwable failure) {
                        fail("commit", failure);
                    }
                }
                return resolved.callbackUnit;
            });
        } catch (Throwable failure) {
            fail("bind", failure);
        }
    }

    private static void fail(String stage, Throwable failure) {
        // Every other entry checks this first, including queued callbacks. Leave the stock
        // observer in charge for the rest of the process. Reporting must never affect X.
        failed = true;
        try {
            synchronized (BINDINGS) { BINDINGS.clear(); }
            PatchPathDiagnostics.reverseHomeFailure(stage, failure);
        } catch (Throwable ignored) {
            // Best-effort diagnostic; the failed flag above is the authority.
        }
    }

    private static boolean apply(Object observer, Object state, Access a, Binding binding) {
        synchronized (BINDINGS) {
            if (failed || BINDINGS.get(observer) != binding) return true;
            try {
                float limit = a.heightLimit.getFloat(state);
                boolean measured = Float.isFinite(limit) && limit < 0 && limit > -10_000f;
                if (!binding.visible && !measured) {
                    // A first commit may run before the header has been measured. Do not apply
                    // Material's initial unmeasured sentinel as a collapsed offset.
                    binding.active = false;
                    PatchPathDiagnostics.homeTopChrome(false, false, false);
                    return false;
                }
                float fraction = ((Number) a.collapsedFraction.invoke(state)).floatValue();
                if ((binding.visible && fraction != 0f) || (!binding.visible && !(fraction >= 1f))) {
                    a.setHeightOffset.invoke(state, binding.visible ? 0f : limit);
                }
                binding.active = true;
                PatchPathDiagnostics.homeTopChrome(binding.visible, true, measured);
                return true;
            } catch (Throwable failure) {
                fail("apply", failure);
                return true;
            }
        }
    }

    public static boolean suppressMaterialScroll(Object homeObserver) {
        if (failed) return false;
        try {
            if (!ReverseBarAutoHide.enabled()) return false;
            synchronized (BINDINGS) {
                Binding binding = BINDINGS.get(homeObserver);
                return !failed && binding != null && binding.active;
            }
        } catch (Throwable failure) {
            fail("scroll", failure);
            return false;
        }
    }

    private static final class Binding {
        final boolean visible;
        boolean active;
        Binding(boolean visible, boolean active) { this.visible = visible; this.active = active; }
    }

    private static final class Access {
        final Field observer, chromeLocal, heightLimit;
        final String bottomName;
        private Field bottomController;
        private Method visibility;
        final Method consume, topState, collapsedFraction, setHeightOffset, sideEffect;
        final Object callbackUnit;

        Access(Class<?> behavior, Class<?> composer) throws ReflectiveOperationException {
            ClassLoader loader = behavior.getClassLoader();
            Class<?> composerType = Class.forName("androidx.compose.runtime.Composer", false, loader);
            String[] names = chromeNames().split("\\|");
            Class<?> chrome = Class.forName(names[0], false, loader);
            Class<?> effects = Class.forName("androidx.compose.runtime.l0", false, loader);
            // Host X renames Kotlin's Unit singleton. Referring to Unit.INSTANCE from an
            // extension links against a nonexistent field when a SideEffect commits on X.
            Class<?> unit = Class.forName("kotlin.Unit", false, loader);
            Field unitField;
            try {
                unitField = field(unit, "a");
            } catch (NoSuchFieldException ignored) {
                unitField = field(unit, "INSTANCE");
            }
            callbackUnit = unit.cast(unitField.get(null));
            observer = field(behavior, "b");
            chromeLocal = field(chrome, names[1]);
            Object local = chromeLocal.get(null);
            Method consumer = null;
            for (Method method : composer.getMethods()) {
                if (method.getName().equals("m") && method.getParameterTypes().length == 1
                        && method.getParameterTypes()[0].isInstance(local)) {
                    consumer = method;
                }
            }
            if (consumer == null) throw new NoSuchMethodException("Composer.m");
            consume = consumer;
            topState = behavior.getMethod("d");
            bottomName = names[2];
            Class<?> state = topState.getReturnType();
            heightLimit = field(state, "a");
            collapsedFraction = state.getMethod("a");
            setHeightOffset = state.getMethod("c", float.class);
            sideEffect = effects.getMethod("m", composerType, Function0.class);
        }

        Object controller(Object provider) throws ReflectiveOperationException {
            if (bottomController == null) {
                bottomController = field(provider.getClass(), bottomName);
                visibility = bottomController.getType().getMethod("isVisible");
            }
            return bottomController.get(provider);
        }

        boolean visible(Object controller) throws ReflectiveOperationException {
            return Boolean.TRUE.equals(visibility.invoke(controller));
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field result = owner.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        }
    }
}

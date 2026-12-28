/*
 * Adapted from DrawerGuard in richomeless/x-swipe-patch
 * (https://github.com/richomeless/x-swipe-patch), GPL-3.0.
 * Modified for Piko on 2026-12-27: settings switch, classic side menu support,
 * tap handling and programmatic opens left alone.
 */
package app.morphe.extension.newx.navigation;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import app.morphe.extension.crimera.settings.SettingsRegistry;

/** Stops diagonal swipes from opening the side menu. Closing and tapping are untouched. */
@SuppressWarnings("unused")
public final class DrawerSwipeGuard {
    private static final String SETTING = "newx.navigation.block_diagonal_drawer_swipes";

    /** The most recent touch gesture in any window. */
    private static DrawerSwipeAngle gesture;
    private static Window gestureWindow;

    private DrawerSwipeGuard() {
    }

    public static void install(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) { wrap(a); }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    /** Newer side menu: drag delta or fling velocity, positive means opening. */
    public static float filterUnderlay(float progress, float value) {
        // Recorded before the drag direction matters. 0.25 also covers a part-open resting position.
        if (progress >= 0.25f) sawOpen();
        // Under half open counts as closed.
        return progress < 0.5f && value > 0f && blocked() ? 0f : value;
    }

    /** Newer side menu fling. Opens requested by the app itself are left alone. */
    public static float filterUnderlayFling(float progress, float velocity, Object source) {
        if (progress >= 0.25f) sawOpen();
        if (source instanceof Enum<?> e && "Programmatic".equals(e.name())) return velocity;
        return filterUnderlay(progress, velocity);
    }

    /**
     * Classic side menu. {@code current} is the settled value of a draggable; only the
     * drawer's Closed state (first constant of its value enum) is filtered.
     */
    public static float filterClassic(Object current, float value) {
        // X renames Material's DrawerValue per build but keeps its constant names.
        if (!(current instanceof Enum<?> e) || !isDrawerValue(e)) return value;
        if (e.ordinal() != 0) {
            sawOpen();
            return value;
        }
        return value > 0f && blocked() ? 0f : value;
    }

    private static boolean isDrawerValue(Enum<?> value) {
        return value.getDeclaringClass().getName().startsWith("androidx.compose.material3.")
                && ("Closed".equals(value.name()) || "Open".equals(value.name()));
    }

    private static void sawOpen() {
        if (gesture != null) gesture.sawOpen();
    }

    private static boolean blocked() {
        return gesture != null && gesture.blocks(SystemClock.uptimeMillis())
                && SettingsRegistry.getBooleanOrDefault(SETTING, true);
    }

    private static void wrap(Activity activity) {
        try {
            final Window window = activity.getWindow();
            final Window.Callback original = window.getCallback();
            if (original == null) return;
            if (Proxy.isProxyClass(original.getClass())
                    && Proxy.getInvocationHandler(original) instanceof Handler) return;
            window.setCallback((Window.Callback) Proxy.newProxyInstance(
                    Window.Callback.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class},
                    new Handler(window, original)));
        } catch (RuntimeException ignored) {
            // Without the wrapper every swipe behaves as before.
        }
    }

    private static void track(Window window, MotionEvent e) {
        int action = e.getActionMasked();
        View decor = window.getDecorView();
        if (action == MotionEvent.ACTION_DOWN) {
            gestureWindow = window;
            gesture = new DrawerSwipeAngle(e.getPointerId(0), e.getX(), e.getY(),
                    decor.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
            return;
        }
        if (gesture == null || gestureWindow != window) return;
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_CANCEL) {
            gesture.end(now);
            gestureWindow = null;
            return;
        }
        int index = e.findPointerIndex(gesture.pointerId);
        float slop = ViewConfiguration.get(decor.getContext()).getScaledTouchSlop();
        if (action == MotionEvent.ACTION_MOVE) {
            if (index >= 0) gesture.move(e.getX(index), e.getY(index), slop);
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            if (e.getActionIndex() == index) gesture.lift(e.getX(index), e.getY(index), slop);
        } else if (action == MotionEvent.ACTION_UP) {
            if (index >= 0) gesture.lift(e.getX(index), e.getY(index), slop);
            gesture.end(now);
            gestureWindow = null;
        }
    }

    private static final class Handler implements InvocationHandler {
        private final Window window;
        private final Window.Callback original;

        Handler(Window window, Window.Callback original) {
            this.window = window;
            this.original = original;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if ("dispatchTouchEvent".equals(method.getName()) && args != null && args.length == 1) {
                try {
                    track(window, (MotionEvent) args[0]);
                } catch (RuntimeException ignored) {
                    gesture = null;
                }
            }
            try {
                return method.invoke(original, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }
}

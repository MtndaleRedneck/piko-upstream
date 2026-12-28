package app.morphe.extension.newx.timeline;

import java.lang.reflect.Field;

import app.morphe.extension.crimera.settings.SettingsRegistry;

/** Steers the native bottom visibility only for a typed, active Post destination. */
public final class PostBottomBarPolicy {
    private static final String GLASS_SETTING = "newx.experimental.hide_glass_bar_on_post";
    // The destination's route field, renamed by X per build and set by the patch.
    private static volatile String destinationFieldName = "a";
    private static volatile Field destinationAccess;
    private static volatile Class<?> activeDestination;
    private static volatile Class<?> postDestination;

    /** The patch passes these in because X renames both classes on every build. */
    public static void registerDestinations(Class<?> active, Class<?> post) {
        activeDestination = active;
        postDestination = post;
    }

    private PostBottomBarPolicy() {}

    private static class GlassChoice {
        static final boolean ENABLED = SettingsRegistry.isRegistered(GLASS_SETTING)
                && SettingsRegistry.getBooleanOrDefault(GLASS_SETTING, false);
    }

    public static boolean regular(boolean stockHidden, Object route) {
        boolean post = isPost(route);
        boolean chosen = hide(stockHidden, post, ReverseBarAutoHide.enabled(), false, false);
        if (PatchPathDiagnostics.isRecording()) PatchPathDiagnostics.regularPostBottomBar(post, stockHidden, chosen);
        return chosen;
    }
    /*
     * Older glass bars have no animation to take over, so the same rule is applied to their argument.
     * The host has no free registers there: the route and the flag arrive in separate calls made
     * back to back on the UI thread.
     */
    private static Object notedRoute;

    public static void noteRoute(Object route) {
        notedRoute = route;
    }

    public static boolean glass(boolean stockHidden) {
        Object route = notedRoute;
        notedRoute = null;
        return hide(stockHidden, isPost(route), ReverseBarAutoHide.enabled(), true, GlassChoice.ENABLED);
    }

    /** Clears Compose's "already compared" bits of the glass bar's fourth parameter. */
    public static int recheckHidden(int changed) {
        return changed & ~0x1C00;
    }

    static boolean glassEnabled() {
        return SettingsRegistry.isLoaded() && (ReverseBarAutoHide.enabled() || GlassChoice.ENABLED);
    }

    static boolean requestGlassHide(Object route) { return isPost(route); }

    static boolean hide(boolean stockHidden, boolean post, boolean reverse, boolean glass, boolean glassOption) {
        return stockHidden || (post && (reverse || (glass && glassOption)));
    }

    public static void registerDestinationField(String name) {
        destinationFieldName = name;
    }

    private static boolean isPost(Object active) {
        if (active == null || active.getClass() != activeDestination) return false;
        Object route;
        try {
            Field access = destinationAccess;
            if (access == null) {
                access = active.getClass().getDeclaredField(destinationFieldName);
                access.setAccessible(true);
                destinationAccess = access;
            }
            route = access.get(active);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }
        for (Class<?> type = route == null ? null : route.getClass(); type != null; type = type.getSuperclass()) {
            if (type == postDestination) return true;
        }
        return false;
    }
}

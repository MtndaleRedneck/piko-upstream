package app.morphe.extension.newx.timeline;

import app.morphe.extension.crimera.settings.SettingsRegistry;

/** Changes only a chrome observer's direction input, never the feed's scroll or consumed motion. */
public final class ReverseBarAutoHide {
    private static final String SETTING = "newx.experimental.reverse_bar_auto_hide";

    private ReverseBarAutoHide() {}

    // A running observer can retain signed distance until it direction-switches. Use the
    // startup choice for the lifetime of the app, rather than changing it midway through.
    private static class ProcessChoice {
        static final boolean ENABLED = SettingsRegistry.isRegistered(SETTING)
                && SettingsRegistry.getBooleanOrDefault(SETTING, false);
    }

    static boolean enabled() { return SettingsRegistry.isLoaded() && ProcessChoice.ENABLED; }

    /**
     * The snap observer normally copies a collapsing top bar's fraction and ignores scroll deltas.
     * With Reverse on, Home's top bar copies the chrome instead, so copying both ways would leave
     * neither moving. Hiding the fraction puts the chrome back on the (reversed) deltas.
     * HomeTopChrome's own failure restores the stock behavior.
     */
    public static Object chromeFraction(Object stock) {
        return chooseFraction(stock, enabled() && !HomeTopChrome.failed());
    }

    static Object chooseFraction(Object stock, boolean useDeltas) {
        return useDeltas ? null : stock;
    }

    public static float simpleDelta(float delta) { return choose(delta, false); }
    public static float snapDelta(float delta) { return choose(delta, true); }

    private static float choose(float delta, boolean snap) {
        boolean ready = SettingsRegistry.isLoaded();
        boolean reverse = ready && ProcessChoice.ENABLED;
        float output = applyDirection(delta, reverse);
        if (PatchPathDiagnostics.isRecording()) {
            PatchPathDiagnostics.reverseBarDelta(snap, !ready ? -1 : reverse ? 1 : 0,
                    direction(delta), direction(output));
        }
        return output;
    }

    static float applyDirection(float delta, boolean reverse) {
        return reverse && delta != 0 && Float.isFinite(delta) ? -delta : delta;
    }

    private static int direction(float delta) {
        if (!Float.isFinite(delta)) return 2;
        return delta == 0 ? 0 : delta > 0 ? 1 : -1;
    }
}

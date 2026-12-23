package app.morphe.extension.newx.misc;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.newx.timeline.PatchPathDiagnostics;

/** Applies the restart-stable preference at the bottom-bar split, not to global glass switches. */
public final class ForceGlassNavigation {
    private static final String SETTING = "newx.experimental.force_glass_navigation";

    private ForceGlassNavigation() {}

    private static class ProcessChoice {
        static final boolean ENABLED = SettingsRegistry.getBooleanOrDefault(SETTING, true);
    }

    public static boolean choose(boolean nativeDecision) {
        boolean loaded = SettingsRegistry.isLoaded();
        boolean chosen = loaded ? ProcessChoice.ENABLED : nativeDecision;
        if (PatchPathDiagnostics.isRecording()) {
            PatchPathDiagnostics.glassDecision(loaded
                    ? (SettingsRegistry.getBooleanOrDefault(SETTING, true) ? 1 : 0) : -1,
                    nativeDecision, chosen);
        }
        return chosen;
    }
}

package app.morphe.extension.newx.theme;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;

import java.lang.ref.WeakReference;

import app.morphe.extension.crimera.settings.SettingsRegistry;

/** Matches both launch surfaces without changing the native schedule or activity theme. */
public final class ThemedLaunchPreview {
    private static volatile WeakReference<Activity> main = new WeakReference<>(null);
    private static volatile String nativeMode;
    private static int lastApplied;

    private ThemedLaunchPreview() {}

    public static void resume(Activity activity) {
        if (Build.VERSION.SDK_INT < 31) return;
        main = new WeakReference<>(activity);
        applyCurrent(activity);
    }

    public static void nativeModeChanged(Object schedule) {
        if (Build.VERSION.SDK_INT < 31 || !(schedule instanceof Enum<?> entry)) return;
        String value = entry.name();
        if (!"OFF".equals(value) && !"ON".equals(value) && !"AUTO".equals(value)) return;
        nativeMode = value;
        Activity activity = main.get();
        if (activity != null) activity.runOnUiThread(() -> applyCurrent(activity));
    }

    /** Settings Appearance and backup import both save before this final shared restart path. */
    public static void beforeSettingsRestart(Context context) {
        if (Build.VERSION.SDK_INT < 31 || !SettingsRegistry.isLoaded() || context == null) return;
        Activity activity = context instanceof Activity direct ? direct : main.get();
        if (activity == null || activity.isDestroyed() || activity.isFinishing()) return;
        try {
            // Unlike the visible running scheme, the next process will use fresh values.
            String base = CharcoalThemeChooser.baseStyle();
            beforeRestart(activity, CharcoalThemeChooser.lightStyle(base), CharcoalThemeChooser.darkStyle(base));
        } catch (RuntimeException | LinkageError ignored) {
            // A splash failure must never prevent the user's restart.
        }
    }

    static void beforeRestart(Activity activity, String newLightStyle, String newDarkStyle) {
        if (Build.VERSION.SDK_INT < 31 || !SettingsRegistry.isLoaded()) return;
        String mode = nativeMode;
        if (mode == null) return;
        apply(activity, LaunchThemePolicy.resource(mode, newLightStyle, newDarkStyle));
    }

    private static void applyCurrent(Activity activity) {
        String mode = nativeMode;
        if (!SettingsRegistry.isLoaded() || activity != main.get() || mode == null) return;
        apply(activity, LaunchThemePolicy.resource(mode, DynamicColorPalette.launchLightStyle(),
                DynamicColorPalette.darkStyle()));
    }

    /** The exit view already carries the fill Android showed for this particular launch. */
    public static int revealBackground(View splash, int original) {
        int fill = opaqueSplashFill(splash);
        return fill == 0 ? original : fill;
    }

    public static int revealForeground(View splash, int original) {
        return LaunchThemePolicy.revealForeground(opaqueSplashFill(splash), original);
    }

    private static int opaqueSplashFill(View splash) {
        if (splash == null) return 0;
        try {
            if (splash.getBackground() instanceof ColorDrawable solid && solid.getAlpha() == 255) {
                int fill = solid.getColor();
                if ((fill >>> 24) == 255) return fill;
            }
        } catch (RuntimeException ignored) {
            // An unfamiliar exit view must retain the stock reveal colors.
        }
        return 0;
    }

    private static void apply(Activity activity, String name) {
        if (Build.VERSION.SDK_INT < 31 || activity.isDestroyed() || activity.isFinishing()) return;
        try {
            int id = activity.getResources().getIdentifier(name, "style", activity.getPackageName());
            if (id == 0 || id == lastApplied) return;
            activity.getSplashScreen().setSplashScreenTheme(id);
            lastApplied = id;
        } catch (RuntimeException | LinkageError ignored) {
            // No changes to X startup if this OS does not accept an override.
        }
    }
}

package app.morphe.extension.newx.misc;

import android.content.Context;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.newx.timeline.PatchPathDiagnostics;

/** For the bottom nav only. Keeps the host's tint, labels, badges, selection and callbacks. */
public final class ClassicNavIcons {
    private static final String KEY = "newx.experimental.classic_navigation_icons";
    private static final Map<String, Object> CACHE = new HashMap<>();

    private ClassicNavIcons() {}

    public static Object icon(Object style, Object tab, boolean selected, Object data, Object original) {
        boolean enabled = SettingsRegistry.getBooleanOrDefault(KEY, false);
        // The stock style objects print their own names, which do not change between builds.
        String styleName = String.valueOf(style);
        int mode = "GlassBar".equals(styleName) ? 2 : "SlidingBar".equals(styleName) ? 1 : 0;
        if (mode == 0 || original == null || !(tab instanceof Enum) || !enabled || ClassicComposeBar.isAction(data)) {
            record(mode, tab, selected, enabled ? 1 : 0);
            return original;
        }
        // GlassBar is the glass bar; SlidingBar is the regular/compact bar. Rails keep their stock art.
        String kind = ((Enum<?>) tab).name();
        // Some builds use COMMUNITIES; keep the alias consistent with the bar editor.
        if ("COMMUNITY".equals(kind)) kind = "COMMUNITIES";
        String key = kind.toLowerCase(Locale.ROOT) + (selected ? "_fill" : "_line");
        Object cached = CACHE.get(key);
        if (cached != null) {
            boolean compatible = original.getClass().isInstance(cached);
            record(mode, tab, selected, compatible ? 3 : 2);
            return compatible ? cached : original;
        }
        try {
            Context context = Utils.getContext();
            if (context == null) { record(mode, tab, selected, 2); return original; }
            int id = context.getResources().getIdentifier("piko_nav_legacy_" + key, "drawable", context.getPackageName());
            if (id == 0) { record(mode, tab, selected, 2); return original; }
            Object legacy = original.getClass().getConstructor(int.class).newInstance(id);
            CACHE.put(key, legacy);
            record(mode, tab, selected, 3);
            return legacy;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            record(mode, tab, selected, 4);
            return original;
        }
    }

    private static void record(int mode, Object tab, boolean selected, int outcome) {
        if (PatchPathDiagnostics.isRecording()) {
            PatchPathDiagnostics.navIcon(mode, selected ? 1 : 0,
                    10 * PatchPathDiagnostics.tabBucket(tab) + outcome);
        }
    }
}

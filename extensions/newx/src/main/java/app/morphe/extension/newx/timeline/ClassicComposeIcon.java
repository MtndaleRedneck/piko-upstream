package app.morphe.extension.newx.timeline;

import android.content.Context;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.newx.theme.DynamicColorPalette;
import app.morphe.extension.shared.Utils;

/** Keeps X's native icon object and tint path; replaces only the drawable when opted in. */
public final class ClassicComposeIcon {
    private static final String SETTING = "newx.experimental.classic_compose_quill";
    private static final String DRAWABLE = "piko_ic_vector_classic_compose";
    private static volatile Object quill;
    private static final ConcurrentMap<BarIcon, Object> BAR_ICONS = new ConcurrentHashMap<>();

    private record BarIcon(Class<?> wrapper, int resource) {}
    private record AccentArtwork(Object icon, long primary) {}

    private ClassicComposeIcon() {}

    public static int selectDrawable(Context context, int fallback) {
        boolean enabled = SettingsRegistry.getBooleanOrDefault(SETTING, false);
        if (context == null || !enabled) { PatchPathDiagnostics.quill(0, enabled, 0); return fallback; }
        int id = context.getResources().getIdentifier(DRAWABLE, "drawable", context.getPackageName());
        PatchPathDiagnostics.quill(0, true, id == 0 ? 1 : 2);
        return id == 0 ? fallback : id;
    }

    public static Object selectBar(Object original, boolean glass) {
        boolean useQuill = SettingsRegistry.getBooleanOrDefault(SETTING, false);
        if (original == null) { PatchPathDiagnostics.quill(1, useQuill, 0); return null; }
        boolean compactGlass = glass && CompactGlassPaint.paintsCompact();
        try {
            Context context = Utils.getContext();
            if (context == null) { PatchPathDiagnostics.quill(1, useQuill, 1); return select(original); }
            String name = assetName(glass, compactGlass, useQuill);
            AccentArtwork accent = accentArtwork(context, original, name);
            Object styled = accent == null ?
                    barIcon(context, original, context.getResources().getIdentifier(name, "drawable", context.getPackageName()), false)
                    : accent.icon();
            if (styled == null) { PatchPathDiagnostics.quill(1, useQuill, 1); return select(original); }
            PatchPathDiagnostics.quill(1, useQuill, 2);
            return styled;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            PatchPathDiagnostics.quill(1, useQuill, 3);
            return select(original);
        }
    }

    /** Shares the exact drawable and wrapper check used by the Full Glass icon. */
    public static long fullGlassBackground(Object original, long stock) {
        Context context = Utils.getContext();
        if (context == null || original == null) return stock;
        boolean quill = SettingsRegistry.getBooleanOrDefault(SETTING, false);
        AccentArtwork artwork = accentArtwork(context, original, assetName(true, false, quill));
        return artwork == null ? stock : artwork.primary();
    }

    private static String assetName(boolean glass, boolean compact, boolean quill) {
        return (compact ? "piko_compose_compact_" : glass ? "piko_compose_glass_" : "piko_compose_bar_")
                + (quill ? "quill" : "plus");
    }

    private static AccentArtwork accentArtwork(Context context, Object original, String name) {
        try {
            var accent = DynamicColorPalette.navigationAccent();
            if (accent == null) return null;
            int id = context.getResources().getIdentifier(name + accent.variant(), "drawable", context.getPackageName());
            Object icon = barIcon(context, original, id, true);
            return icon == null ? null : new AccentArtwork(icon, accent.primary());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static Object barIcon(Context context, Object original, int id, boolean verifyInflation)
            throws ReflectiveOperationException {
        if (id == 0) return null;
        BarIcon key = new BarIcon(original.getClass(), id);
        Object cached = BAR_ICONS.get(key);
        if (cached != null) return cached;
        if (verifyInflation && context.getDrawable(id) == null) return null;
        Object styled = key.wrapper().getConstructor(int.class).newInstance(id);
        Object concurrent = BAR_ICONS.putIfAbsent(key, styled);
        return concurrent == null ? styled : concurrent;
    }

    /** True only for our own two-color nav assets, so no native icons lose their tint. */
    public static boolean isTwoColorBarIcon(Object icon) {
        if (icon == null) return false;
        for (Object known : BAR_ICONS.values()) if (icon == known) return true;
        return false;
    }

    public static Object select(Object original) {
        boolean enabled = SettingsRegistry.getBooleanOrDefault(SETTING, false);
        if (original == null || !enabled) { PatchPathDiagnostics.quill(2, enabled, 0); return original; }
        Object ready = quill;
        if (ready != null) {
            boolean compatible = original.getClass().isInstance(ready);
            PatchPathDiagnostics.quill(2, true, compatible ? 2 : 1);
            return compatible ? ready : original;
        }
        try {
            Context context = Utils.getContext();
            if (context == null) { PatchPathDiagnostics.quill(2, true, 1); return original; }
            int id = selectDrawable(context, 0);
            if (id == 0) { PatchPathDiagnostics.quill(2, true, 1); return original; }
            ready = original.getClass().getConstructor(int.class).newInstance(id);
            quill = ready;
            PatchPathDiagnostics.quill(2, true, 2);
            return ready;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            PatchPathDiagnostics.quill(2, true, 3);
            return original;
        }
    }
}

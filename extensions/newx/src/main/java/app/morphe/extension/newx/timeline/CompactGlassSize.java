package app.morphe.extension.newx.timeline;

import app.morphe.extension.crimera.settings.SettingsRegistry;

/** Answers X's own glass bar layout with shorter heights when the compact bar is on. */
public final class CompactGlassSize {
    private static final String SETTING = "newx.experimental.compact_navigation_bar";
    /** The stock 62dp pill becomes 44dp. */
    static final float SCALE = 44f / 62f;

    private CompactGlassSize() {}

    // Latched on first use so one process never mixes both sizes. Not latched before settings load.
    private static class Choice {
        static final boolean ENABLED = SettingsRegistry.getBooleanOrDefault(SETTING, false);
    }

    /** True when the bar is drawn compact, so art placed inside it must be the small size. */
    public static boolean enabled() {
        return SettingsRegistry.isLoaded() && Choice.ENABLED;
    }

    public static float dp(float stock) {
        if (!enabled()) return stock;
        return compact(stock);
    }

    static float compact(float stock) {
        // 54dp is the space inside the pill's 4dp inset: keep that inset, so 54 follows 62 to 36.
        if (stock == 54f) return 62f * SCALE - 8f;
        return stock * SCALE;
    }
}

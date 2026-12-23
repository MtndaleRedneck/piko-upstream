package app.morphe.extension.newx.ui;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Build;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;

import app.morphe.extension.crimera.sheet.SheetTheme;
import app.morphe.extension.newx.theme.DynamicColorPalette;
import app.morphe.extension.newx.theme.TwitterTheme;

/**
 * Material design system color tokens and metrics for NewX UI components. Accent roles follow the
 * host's selected Twitter accent; dynamic accent colors remain limited to the patched Blue palette.
 */
public final class Theme {
    private static final String THEME_DEFAULT = "default";
    private static final String THEME_MATERIAL = "material";
    private static final String THEME_CONTRAST = "contrast";
    private static final String THEME_DIM = "dim";
    // Keep elevated surfaces visible against the darkest base surface. Mirrors the host's
    // LIGHTS_OUT highlight background so extension dialogs match the app's own popups. Kept as a
    // literal so the class has no Android calls during static initialization and stays
    // unit-testable.
    private static final int DARK_ELEVATED_SURFACE = 0xFF121314;
    // Mirrors the host's LIGHTS_OUT container surface (#15181c) for chips and badges.
    private static final int DARK_SURFACE_VARIANT = 0xFF15181C;
    // High-contrast light elevation: light gray panels stay visible against the white base.
    private static final int LIGHT_ELEVATED_SURFACE = 0xFFEEEEEE;
    // Classic X "Dim" surfaces. NewX routes every dark mode to its LIGHTS_OUT palette, so the
    // extension-owned screens mirror the dim tokens the patch restores for the Compose palette.
    private static final int DIM_SURFACE = 0xFF15202B;
    private static final int DIM_SURFACE_CONTAINER_HIGH = 0xFF182430;
    private static final int DIM_SURFACE_VARIANT = 0xFF1E2732;

    private Theme() {
    }

    public static boolean isDark(Context context) {
        return TwitterTheme.fromContext(context).isDark();
    }

    public static int dpToPx(Context context, float dp) {
        if (context == null) return Math.round(dp);
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                dp,
                context.getResources().getDisplayMetrics()
        ));
    }

    public static int spToPx(Context context, float sp) {
        if (context == null) return Math.round(sp);
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                sp,
                context.getResources().getDisplayMetrics()
        ));
    }

    public static SettingsSnapshot snapshot() {
        String theme = themeStyle();
        boolean dynamicColors = usesDynamicColors(theme);
        return new SettingsSnapshot(dynamicColors,
                DynamicColorPalette.settingsAccentsEnabled(dynamicColors), theme);
    }

    static String themeStyle() {
        return DynamicColorPalette.themeStyle();
    }

    /**
     * Maps the stored chooser value to a known theme. Unregistered (patch absent), legacy
     * AMOLED, and unknown values resolve to high contrast, which keeps the previous pure-black
     * dark surfaces. The Default theme shares those fixed surfaces with static accents.
     */
    static String resolveThemeStyle(boolean settingRegistered, String settingValue) {
        if (!settingRegistered) return THEME_CONTRAST;
        if (THEME_DEFAULT.equals(settingValue)) return THEME_DEFAULT;
        if (THEME_MATERIAL.equals(settingValue)) return THEME_MATERIAL;
        if (THEME_DIM.equals(settingValue)) return THEME_DIM;
        if (DynamicColorPalette.isCharcoalStyle(settingValue)) return settingValue;
        return THEME_CONTRAST;
    }

    public static int surface(Context context) {
        return surfaceColor(context, usesDynamicColors(), themeStyle());
    }

    public static int surfaceContainer(Context context) {
        return surfaceContainerColor(context, usesDynamicColors(), themeStyle());
    }

    public static int surfaceContainerHigh(Context context) {
        return surfaceContainerHighColor(context, usesDynamicColors(), themeStyle());
    }

    public static int surfaceVariant(Context context) {
        return surfaceVariantColor(context, usesDynamicColors(), themeStyle());
    }

    private static int surfaceColor(Context context, boolean dynamicColors, String theme) {
        if (isDark(context)) {
            if (DynamicColorPalette.isCharcoalStyle(theme)) {
                return DynamicColorPalette.settingsCharcoalSurface(theme, DynamicColorPalette.CHARCOAL_BASE, Color.BLACK);
            }
            if (THEME_DIM.equals(theme)) return DIM_SURFACE;
            if (THEME_MATERIAL.equals(theme) && dynamicColors) {
                return dynamicColor(context, "surface", Color.BLACK, true);
            }
            return Color.BLACK;
        }
        if (THEME_MATERIAL.equals(theme)) {
            return dynamicColor(context, "surface", Color.rgb(254, 247, 255), dynamicColors);
        }
        // High contrast and the classic Dim theme both use a neutral white light base.
        return Color.WHITE;
    }

    private static int surfaceContainerColor(
            Context context,
            boolean dynamicColors,
            String theme
    ) {
        // The chooser owns the dark surface family, so dynamic colors only tint the accents here.
        return surfaceColor(context, dynamicColors, theme);
    }

    private static int surfaceContainerHighColor(
            Context context,
            boolean dynamicColors,
            String theme
    ) {
        if (isDark(context)) {
            if (DynamicColorPalette.isCharcoalStyle(theme)) {
                return DynamicColorPalette.settingsCharcoalSurface(theme, DynamicColorPalette.CHARCOAL_CARD, DARK_ELEVATED_SURFACE);
            }
            if (THEME_DIM.equals(theme)) return DIM_SURFACE_CONTAINER_HIGH;
            if (THEME_MATERIAL.equals(theme) && dynamicColors) {
                return dynamicColor(context, "surface_container_high", DARK_ELEVATED_SURFACE, true);
            }
            return DARK_ELEVATED_SURFACE;
        }
        if (THEME_MATERIAL.equals(theme)) {
            return dynamicColor(
                    context,
                    "surface_container_high",
                    Color.rgb(243, 237, 247),
                    dynamicColors
            );
        }
        return LIGHT_ELEVATED_SURFACE;
    }

    private static int surfaceVariantColor(
            Context context,
            boolean dynamicColors,
            String theme
    ) {
        if (isDark(context)) {
            if (DynamicColorPalette.isCharcoalStyle(theme)) {
                return DynamicColorPalette.settingsCharcoalSurface(theme, DynamicColorPalette.CHARCOAL_SECONDARY, DARK_SURFACE_VARIANT);
            }
            if (THEME_DIM.equals(theme)) return DIM_SURFACE_VARIANT;
            if (THEME_MATERIAL.equals(theme) && dynamicColors) {
                return dynamicColor(context, "surface_container", DARK_SURFACE_VARIANT, true);
            }
            return DARK_SURFACE_VARIANT;
        }
        if (THEME_MATERIAL.equals(theme)) {
            return dynamicColor(
                    context,
                    "surface_container_high",
                    Color.rgb(231, 224, 236),
                    dynamicColors
            );
        }
        return LIGHT_ELEVATED_SURFACE;
    }

    public static int primaryText(Context context) {
        int fallback = isDark(context) ? Color.rgb(217, 217, 217) : Color.rgb(15, 20, 25);
        return dynamicColor(context, "on_surface", fallback);
    }

    public static int secondaryText(Context context) {
        int fallback = isDark(context) ? Color.rgb(124, 131, 138) : Color.rgb(83, 100, 113);
        return dynamicColor(context, "on_surface_variant", fallback);
    }

    public static int primaryAccent(Context context) {
        return primaryAccent(context, dynamicAccentsEnabled(context));
    }

    public static int onPrimaryAccent(Context context) {
        return onPrimaryAccent(context, dynamicAccentsEnabled(context));
    }

    public static int primaryContainer(Context context) {
        return primaryContainer(context, dynamicAccentsEnabled(context));
    }

    public static int onPrimaryContainer(Context context) {
        return onPrimaryContainer(context, dynamicAccentsEnabled(context));
    }

    public static int dividerColor(Context context) {
        int fallback = isDark(context) ? Color.argb(38, 255, 255, 255) : Color.argb(31, 0, 0, 0);
        return dynamicColor(context, "outline_variant", fallback);
    }

    public static int rippleColor(Context context) {
        int alpha = isDark(context) ? 40 : 32;
        return withAlpha(primaryText(context), alpha);
    }

    public static int checkboxChecked(Context context) {
        return checkboxChecked(context, dynamicAccentsEnabled(context));
    }

    private static int dynamicColor(Context context, String role, int fallback) {
        return dynamicColor(context, role, fallback, usesDynamicColors());
    }

    private static int dynamicColor(
            Context context,
            String role,
            int fallback,
            boolean enabled
    ) {
        if (!enabled) return fallback;
        if (context == null) return fallback;

        String brightness = isDark(context) ? "dark" : "light";
        String resourceName = "m3_sys_color_dynamic_" + brightness + "_" + role;
        int resourceId = context.getResources().getIdentifier(
                resourceName,
                "color",
                context.getPackageName()
        );
        if (resourceId == 0) return fallback;
        return context.getResources().getColor(resourceId, context.getTheme());
    }

    /** Preview the pending accent in the restart dialog only; the other screens stay applied. */
    public static Context accentPreviewContext(Context context, boolean enabled) {
        return new AccentPreviewContext(context, enabled && DynamicColorPalette.isSupported());
    }

    private static boolean dynamicAccentsEnabled(Context context) {
        if (context instanceof AccentPreviewContext preview) return preview.enabled;
        return DynamicColorPalette.settingsAccentsEnabled(usesDynamicColors());
    }

    private static final class AccentPreviewContext extends ContextThemeWrapper {
        final boolean enabled;

        AccentPreviewContext(Context base, boolean enabled) {
            super(base, base.getTheme());
            this.enabled = enabled;
        }
    }

    private static boolean usesDynamicAccent(
            boolean dynamicColors,
            TwitterTheme.Accent accent
    ) {
        return dynamicColors && accent == TwitterTheme.Accent.BLUE;
    }

    private record AccentPair(int fill, int label) {}

    private static AccentPair accentPair(Context context, boolean dynamicColors) {
        TwitterTheme.Accent accent = TwitterTheme.accent(context);
        AccentPair fallback = new AccentPair(accent.primaryColor(), accent.onPrimaryColor());
        if (!usesDynamicAccent(dynamicColors, accent) || context == null) return fallback;
        // An unavailable role must not mix a wallpaper fill with the stock text (or vice versa).
        try {
            String prefix = "m3_sys_color_dynamic_" + (isDark(context) ? "dark_" : "light_");
            Resources resources = context.getResources();
            String pkg = context.getPackageName();
            int fill = resources.getIdentifier(prefix + "primary", "color", pkg);
            int label = resources.getIdentifier(prefix + "on_primary", "color", pkg);
            if (fill == 0 || label == 0) return fallback;
            Resources.Theme style = context.getTheme();
            return new AccentPair(resources.getColor(fill, style), resources.getColor(label, style));
        } catch (Resources.NotFoundException missingRole) {
            return fallback;
        }
    }

    private static int primaryAccent(Context context, boolean dynamicColors) {
        return accentPair(context, dynamicColors).fill();
    }

    private static int onPrimaryAccent(Context context, boolean dynamicColors) {
        return accentPair(context, dynamicColors).label();
    }

    private static int primaryContainer(Context context, boolean dynamicColors) {
        TwitterTheme.Accent accent = TwitterTheme.accent(context);
        int fallback = primaryContainerFallback(context, accent);
        if (usesDynamicAccent(dynamicColors, accent)) {
            return dynamicColor(context, "primary_container", fallback, dynamicColors);
        }
        return fallback;
    }

    private static int onPrimaryContainer(Context context, boolean dynamicColors) {
        TwitterTheme.Accent accent = TwitterTheme.accent(context);
        int fallback = onPrimaryContainerFallback(context, accent);
        if (usesDynamicAccent(dynamicColors, accent)) {
            return dynamicColor(context, "on_primary_container", fallback, dynamicColors);
        }
        return fallback;
    }

    private static int primaryContainerFallback(
            Context context,
            TwitterTheme.Accent accent
    ) {
        if (accent == TwitterTheme.Accent.BLUE) {
            return isDark(context) ? Color.rgb(26, 75, 110) : Color.rgb(218, 238, 255);
        }

        int primary = accent.primaryColor();
        return isDark(context)
                ? blend(Color.BLACK, primary, 0.35f)
                : blend(Color.WHITE, primary, 0.16f);
    }

    private static int onPrimaryContainerFallback(
            Context context,
            TwitterTheme.Accent accent
    ) {
        if (accent == TwitterTheme.Accent.BLUE) {
            return isDark(context) ? Color.rgb(205, 232, 255) : Color.rgb(0, 45, 80);
        }
        return contrastingText(primaryContainerFallback(context, accent));
    }

    private static int contrastingText(int color) {
        int luminance = 299 * Color.red(color)
                + 587 * Color.green(color)
                + 114 * Color.blue(color);
        return luminance > 127500 ? Color.BLACK : Color.WHITE;
    }

    public static boolean usesDynamicColors() {
        return usesDynamicColors(themeStyle());
    }

    private static boolean usesDynamicColors(String style) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && (THEME_MATERIAL.equals(style) || THEME_CONTRAST.equals(style));
    }

    private static int checkboxChecked(Context context, boolean dynamicColors) {
        TwitterTheme.Accent accent = TwitterTheme.accent(context);
        if (usesDynamicAccent(dynamicColors, accent)) {
            int base = isDark(context) ? Color.WHITE : Color.rgb(15, 20, 25);
            return blend(base, primaryAccent(context, dynamicColors), 0.35f);
        }
        if (accent == TwitterTheme.Accent.BLUE) {
            return isDark(context) ? Color.WHITE : Color.rgb(15, 20, 25);
        }
        return accent.primaryColor();
    }

    public static final class SettingsSnapshot implements SheetTheme.Palette {
        private final boolean dynamicColors;
        private final boolean dynamicAccents;
        private final String theme;

        private SettingsSnapshot(boolean dynamicColors, boolean dynamicAccents, String theme) {
            this.dynamicColors = dynamicColors;
            this.dynamicAccents = dynamicAccents;
            this.theme = theme;
        }

        @Override
        public boolean isDark(Context context) {
            return Theme.isDark(context);
        }

        @Override
        public boolean usesDynamicColors() {
            return dynamicColors;
        }

        public int checkboxChecked(Context context) {
            return Theme.checkboxChecked(context, dynamicAccents);
        }

        public int surface(Context context) {
            return Theme.surfaceColor(context, dynamicColors, theme);
        }

        public int surfaceContainer(Context context) {
            return Theme.surfaceContainerColor(context, dynamicColors, theme);
        }

        public int surfaceContainerHigh(Context context) {
            return Theme.surfaceContainerHighColor(context, dynamicColors, theme);
        }

        public int surfaceVariant(Context context) {
            return Theme.surfaceVariantColor(context, dynamicColors, theme);
        }

        public int primaryText(Context context) {
            int fallback = Theme.isDark(context)
                    ? Color.rgb(217, 217, 217)
                    : Color.rgb(15, 20, 25);
            return dynamicColor(context, "on_surface", fallback);
        }

        public int secondaryText(Context context) {
            int fallback = Theme.isDark(context)
                    ? Color.rgb(124, 131, 138)
                    : Color.rgb(83, 100, 113);
            return dynamicColor(context, "on_surface_variant", fallback);
        }

        public int primaryAccent(Context context) {
            return Theme.primaryAccent(context, dynamicAccents);
        }

        public int onPrimaryAccent(Context context) {
            return Theme.onPrimaryAccent(context, dynamicAccents);
        }

        public int primaryContainer(Context context) {
            return Theme.primaryContainer(context, dynamicAccents);
        }

        public int onPrimaryContainer(Context context) {
            return Theme.onPrimaryContainer(context, dynamicAccents);
        }

        public int dividerColor(Context context) {
            int fallback = Theme.isDark(context)
                    ? Color.argb(38, 255, 255, 255)
                    : Color.argb(31, 0, 0, 0);
            return dynamicColor(context, "outline_variant", fallback);
        }

        public int rippleColor(Context context) {
            int alpha = Theme.isDark(context) ? 40 : 32;
            return Theme.withAlpha(primaryText(context), alpha);
        }

        private int dynamicColor(Context context, String role, int fallback) {
            if (!dynamicColors || context == null) return fallback;

            String brightness = Theme.isDark(context) ? "dark" : "light";
            String resourceName = "m3_sys_color_dynamic_" + brightness + "_" + role;
            int resourceId = context.getResources().getIdentifier(
                    resourceName,
                    "color",
                    context.getPackageName()
            );
            if (resourceId == 0) return fallback;
            return context.getResources().getColor(resourceId, context.getTheme());
        }
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    public static int blend(int color1, int color2, float ratio) {
        float inverseRatio = 1f - ratio;
        float r = Color.red(color1) * inverseRatio + Color.red(color2) * ratio;
        float g = Color.green(color1) * inverseRatio + Color.green(color2) * ratio;
        float b = Color.blue(color1) * inverseRatio + Color.blue(color2) * ratio;
        float a = Color.alpha(color1) * inverseRatio + Color.alpha(color2) * ratio;
        return Color.argb((int) a, (int) r, (int) g, (int) b);
    }
}

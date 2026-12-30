package app.morphe.extension.newx.theme;

import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Build;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.crimera.settings.SettingsRegistry;

/** Builds packed Compose sRGB colors from the host application's Material You resources. */
public final class DynamicColorPalette {
    public static final int PRIMARY = 0;
    public static final int PRIMARY_TEXT = 1;
    public static final int SECONDARY_TEXT = 2;
    public static final int TERTIARY = 3;
    public static final int ON_PRIMARY = 4;
    public static final int LINK = 5;
    public static final int DIVIDER = 6;
    public static final int CELL_BACKGROUND = 7;
    public static final int CELL_BACKGROUND_TRANSLUCENT = 8;
    public static final int HIGHLIGHT_BACKGROUND = 9;
    public static final int UNREAD = 10;
    public static final int TOMBSTONE = 11;
    public static final int GLASS_BORDER = 12;
    public static final int GLASS_BACKGROUND = 13;
    public static final int GLASS_SHADOW = 14;
    public static final int APP_BACKGROUND = 15;
    public static final int BORDER = 16;

    public static final int XDS_FOREGROUND_PRIMARY = 0;
    public static final int XDS_FOREGROUND_SECONDARY = 1;
    public static final int XDS_FOREGROUND_TERTIARY = 2;

    private static final String DYNAMIC_LIKE_SETTING = "newx.theme.dynamic_like";
    private static final String THEME_SETTING = "newx.theme.dark_style";
    private static final String THEME_DEFAULT = "default";
    private static final String THEME_MATERIAL = "material";
    private static final String THEME_CONTRAST = "contrast";
    private static final String THEME_DIM = "dim";
    private static final String THEME_AMOLED = "amoled_black";
    private static final String THEME_CHARCOAL_DESIGN = "charcoal_design";
    private static final String THEME_CHARCOAL_DARKER = "charcoal_darker";

    public static final int CHARCOAL_BASE = 0;
    public static final int CHARCOAL_SECONDARY = 1;
    public static final int CHARCOAL_CARD = 2;
    public static final int CHARCOAL_RAISED = 3;
    public static final int CHARCOAL_DIVIDER = 4;
    private static final int[] DESIGN_SURFACES = {0x1B1B1E, 0x232328, 0x26262D, 0x2E2E36, 0x3A3A43};
    private static final int[] DARKER_SURFACES = {0x171719, 0x202024, 0x242429, 0x2C2C33, 0x383841};
    private static volatile boolean charcoalAvailable;
    private static volatile boolean likeToggleAvailable;

    /** Builds that had the Like color switch keep it beside the new theme menu. */
    public static void registerLikeToggle() {
        likeToggleAvailable = true;
        registerLikeToggle(true);
    }

    public static void registerHiddenLikeToggle() {
        registerLikeToggle(false);
    }

    private static void registerLikeToggle(boolean visible) {
        SettingsRegistry.registerToggle("newx.appearance.theme", DYNAMIC_LIKE_SETTING,
                "piko_newx_dynamic_color_like_title", "piko_newx_dynamic_color_like_summary", 200, visible);
        SettingsRegistry.configureToggle(DYNAMIC_LIKE_SETTING, false, true);
    }

    /** Invoked during the shared settings load only on the verified NewX target. */
    public static void registerCharcoalStyles() {
        charcoalAvailable = true;
    }
    private static class ProcessStyle {
        static final String VALUE = normalizeThemeStyle(
                SettingsRegistry.getStringOrDefault(THEME_SETTING, THEME_CONTRAST)
        );
    }
    // Both palettes share one snapshot of the restart-required picker selection.
    private static class ProcessPicker {
        private static final String OVERRIDE = CharcoalThemeChooser.pickerOverride();
        static final String LIGHT = NativeDarkModePolicy.effectiveBackground(
                NativeDarkModePolicy.lightStyle(ProcessStyle.VALUE, OVERRIDE, CharcoalThemeChooser.pickerLight()),
                true, isSupported());
        static final boolean ACCENTS = NativeDarkModePolicy.accents(ProcessStyle.VALUE, OVERRIDE, CharcoalThemeChooser.pickerAccents());
        static final String DARK = NativeDarkModePolicy.effectiveBackground(
                NativeDarkModePolicy.darkStyle(ProcessStyle.VALUE, OVERRIDE), false, isSupported());
    }

    /** Framework equivalents of the 13-step ramp, indexed by NewX tone (primary100 .. primary0). */
    private static final String[] ACCENT_FRAMEWORK_NAMES = {
            "system_accent1_0", "system_accent1_10", "system_accent1_50", "system_accent1_100",
            "system_accent1_200", "system_accent1_300", "system_accent1_400", "system_accent1_500",
            "system_accent1_600", "system_accent1_700", "system_accent1_800", "system_accent1_900",
            "system_accent1_1000",
    };
    private static final String LIGHT_PRIMARY = "m3_sys_color_dynamic_light_primary";
    private static final String LIGHT_ON_PRIMARY = "m3_sys_color_dynamic_light_on_primary";
    private static final String LIGHT_PRIMARY_CONTAINER = "m3_sys_color_dynamic_light_primary_container";
    private static final String LIGHT_SURFACE = "m3_sys_color_dynamic_light_surface";
    private static final String LIGHT_SURFACE_CONTAINER_LOW = "m3_sys_color_dynamic_light_surface_container_low";
    private static final String LIGHT_SURFACE_CONTAINER_HIGH = "m3_sys_color_dynamic_light_surface_container_high";
    private static final String LIGHT_ON_SURFACE = "m3_sys_color_dynamic_light_on_surface";
    private static final String LIGHT_ON_SURFACE_VARIANT = "m3_sys_color_dynamic_light_on_surface_variant";
    private static final String LIGHT_OUTLINE = "m3_sys_color_dynamic_light_outline";
    private static final String LIGHT_OUTLINE_VARIANT = "m3_sys_color_dynamic_light_outline_variant";
    private static final String DARK_PRIMARY = "m3_sys_color_dynamic_dark_primary";
    private static final String DARK_ON_PRIMARY = "m3_sys_color_dynamic_dark_on_primary";
    private static final String DARK_PRIMARY_CONTAINER = "m3_sys_color_dynamic_dark_primary_container";
    private static final String DARK_SURFACE = "m3_sys_color_dynamic_dark_surface";
    private static final String DARK_SURFACE_CONTAINER_LOW = "m3_sys_color_dynamic_dark_surface_container_low";
    private static final String DARK_SURFACE_CONTAINER_HIGH = "m3_sys_color_dynamic_dark_surface_container_high";
    private static final String DARK_ON_SURFACE = "m3_sys_color_dynamic_dark_on_surface";
    private static final String DARK_ON_SURFACE_VARIANT = "m3_sys_color_dynamic_dark_on_surface_variant";
    private static final String DARK_OUTLINE = "m3_sys_color_dynamic_dark_outline";
    private static final String DARK_OUTLINE_VARIANT = "m3_sys_color_dynamic_dark_outline_variant";
    private static final long COMPOSE_COLOR_SPACE_MASK = 0x3FL;
    private static final long SRGB_WHITE = 0xFFFFFFFF00000000L;
    // Compose Color.Unspecified: zero components in the "None" color space (id 0x10).
    private static final long COMPOSE_UNSPECIFIED = 0x10L;
    // Default-flag bit of the shared icon composable that selects the ambient tint.
    private static final int ICON_DEFAULT_TINT_BIT = 0x8;
    // Opaque #E5EAEC author handle color (Compose encoding of sRGB with alpha 1).
    private static final long SRGB_HANDLE_GRAY = 0xFFE5EAEC00000000L;
    private static final int ALPHA_STANDARD_DIM_TRANSLUCENT = 0xBF;
    private static final int ALPHA_GLASS_BACKGROUND = 0xCC;
    private static final int ALPHA_LIGHT_GLASS_SHADOW = 0x26;
    private static final int ALPHA_DARK_GLASS_SHADOW = 0x50;
    private static final int DIM_XDS_BACKGROUND = 0xFF15202B;
    private static final int BLACK_XDS_BACKGROUND = 0xFF000000;
    // High-contrast light surfaces: base surfaces are pure white, elevated surfaces keep a
    // light gray so popups, dialogs, and sheets stay visible against the white base.
    private static final int CONTRAST_LIGHT_BACKGROUND = 0xFFFFFFFF;
    private static final int CONTRAST_LIGHT_TRANSLUCENT_BACKGROUND = 0x80FFFFFF;
    private static final int CONTRAST_LIGHT_ELEVATED_BACKGROUND = 0xFFEEEEEE;
    private static final int CONTRAST_LIGHT_GLASS_BACKGROUND = 0xCCEEEEEE;
    // High-contrast dark surfaces: base surfaces are pure black, elevated surfaces keep the
    // app's own LIGHTS_OUT family so popups, dialogs, sheets, and glass panels stay visible
    // against the black base.
    private static final int CONTRAST_DARK_TRANSLUCENT_BACKGROUND = 0x80000000;
    private static final int CONTRAST_DARK_ELEVATED_BACKGROUND = 0xFF121314;
    private static final int CONTRAST_DARK_GLASS_BACKGROUND = 0xCC242424;
    /** Holds IDs only; weak resource references keep this cache from retaining a context. */
    private static ResourceIdCache resourceIdCache;
    private DynamicColorPalette() {
    }

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    public static boolean isEnabled() { return !charcoalAvailable && dynamicStyle(themeStyle()); }

    public static boolean isScheduledAccentEnabled() {
        return charcoalAvailable && isSupported() && SettingsRegistry.isLoaded() && ProcessPicker.ACCENTS;
    }

    public static boolean isAccentScaleEnabled() { return charcoalAvailable ? isScheduledAccentEnabled() : isEnabled(); }

    /** Legacy settings followed their background style; the native picker has its own accent switch. */
    public static boolean settingsAccentsEnabled(boolean legacyBackgroundAccents) {
        return charcoalAvailable ? isScheduledAccentEnabled() : legacyBackgroundAccents;
    }

    public record NavigationAccent(String variant, long primary, long onPrimary) {}

    interface NavigationRoleLookup {
        long get(int role, boolean dark);
    }

    static NavigationAccent resolveNavigationAccent(boolean enabled, boolean dark, NavigationRoleLookup lookup) {
        if (!enabled) return null;
        try {
            return new NavigationAccent(dark ? "_dark" : "_light",
                    lookup.get(PRIMARY, dark), lookup.get(ON_PRIMARY, dark));
        } catch (Resources.NotFoundException | IllegalStateException ignored) {
            return null;
        }
    }

    public static NavigationAccent navigationAccent() {
        if (!isScheduledAccentEnabled()) return null;
        Context context = Utils.getContext();
        if (context == null) return null;
        return resolveNavigationAccent(true, TwitterTheme.isDarkModeActive(context), DynamicColorPalette::paletteColor);
    }

    public static long navigationAccentColor(long original) {
        return navigationAccentRole(original, false);
    }

    public static long navigationOnAccentColor(long original) {
        return navigationAccentRole(original, true);
    }

    private static long navigationAccentRole(long original, boolean onPrimary) {
        if ((original & COMPOSE_COLOR_SPACE_MASK) != 0) return original;
        NavigationAccent accent = navigationAccent();
        if (accent == null) return original;
        return withNavigationAccentRgb(original, onPrimary ? accent.onPrimary() : accent.primary());
    }

    static long withNavigationAccentRgb(long original, long accent) {
        return (original & 0xFF00000000000000L) | (accent & 0x00FFFFFF00000000L);
    }

    private static final long SRGB_STOCK_BLUE = 0x001D9BF000000000L;

    private static boolean isStockBlueAccent(long original) {
        if ((original & COMPOSE_COLOR_SPACE_MASK) != 0) return false;
        long rgb = original & 0x00FFFFFF00000000L;
        return rgb == SRGB_STOCK_BLUE;
    }

    /** Only called at audited UI sites whose stock literal bypasses the native palette. */
    public static long uiStockBlueAccent(long original) {
        return isStockBlueAccent(original) ? navigationAccentColor(original) : original;
    }

    /** A proven XDS surface with opaque stock blue behind an opaque white foreground. */
    public static long xdsPairedFill(boolean isLight, long original, long label) {
        return xdsCompositeFill(isLight, xdsWhiteForeground(label), original);
    }

    public static boolean xdsWhiteForeground(long label) {
        return label == SRGB_WHITE;
    }

    public static long xdsCompositeFill(boolean isLight, boolean whiteForeground, long original) {
        if (!isStockBlueAccent(original) || (original >>> 56) != 0xff || !whiteForeground ||
                !isScheduledAccentEnabled()) return original;
        try {
            // Stock XDS uses white text for this fill and other semantic colors. Keep the
            // shared text role unchanged. Choose a tone near the top of the white-label
            // contrast window on dark surfaces, even for an unusually dark wallpaper accent.
            int primary = (int) (paletteColor(PRIMARY, !isLight) >>> 32);
            int endpoint = !isLight && Color.luminance(primary) < 0.178f ? Color.WHITE : Color.BLACK;
            int fill = isLight && Color.luminance(primary) <= 0.18f ? primary : toneForWhiteLabel(primary, endpoint);
            return withNavigationAccentRgb(original, pack(fill));
        } catch (Resources.NotFoundException | IllegalStateException ignored) {
            return original;
        }
    }

    /** Local XDS Composer progress accent, on the component's unchanged transparent track. */
    public static long xdsIndicatorAccent(boolean isLight, long original) {
        if (!isStockBlueAccent(original) || (original >>> 56) != 0xff || !isScheduledAccentEnabled()) return original;
        try {
            int primary = (int) (paletteColor(PRIMARY, !isLight) >>> 32);
            if (!isLight && THEME_DIM.equals(darkStyle())) {
                // Below this floor the moving segment can disappear over an exposed Dim surface.
                // Check the lighter raised surface too; meeting this floor also clears Dim base.
                float raisedDimLuminance = Color.luminance(0xFF182430);
                if (Color.luminance(primary) + 0.05f < 3f * (raisedDimLuminance + 0.05f)) {
                    primary = toneForWhiteLabel(primary, Color.WHITE);
                }
            }
            return withNavigationAccentRgb(original, pack(primary));
        } catch (Resources.NotFoundException | IllegalStateException ignored) {
            return original;
        }
    }

    private static int toneForWhiteLabel(int color, int endpoint) {
        final float maxLuminance = 0.18f; // (1 + 0.05) / (0.18 + 0.05) > 4.5
        boolean darkening = endpoint == Color.BLACK;
        int low = 0;
        int high = 255;
        while (low < high) {
            int strength = (low + high + 1) / 2;
            int blend = toneMix(endpoint, color, strength);
            if (darkening == (Color.luminance(blend) <= maxLuminance)) low = strength;
            else high = strength - 1;
        }
        return toneMix(endpoint, color, darkening ? low : Math.min(255, low + 1));
    }

    private static int toneMix(int base, int color, int strength) {
        int baseStrength = 255 - strength;
        return Color.rgb((Color.red(base) * baseStrength + Color.red(color) * strength) / 255,
                (Color.green(base) * baseStrength + Color.green(color) * strength) / 255,
                (Color.blue(base) * baseStrength + Color.blue(color) * strength) / 255);
    }

    /** The new picker applies independent overlays to selected roles of the native palette. */
    public static long scheduledColor(int token, boolean light, long original) {
        if (!isSupported() || !SettingsRegistry.isLoaded()) return original;
        String background = light ? lightStyle() : darkStyle();
        boolean accent = switch (token) {
            case PRIMARY, ON_PRIMARY, LINK, UNREAD -> true;
            default -> false;
        };
        if (accent ? !isScheduledAccentEnabled() : !THEME_MATERIAL.equals(background)) return original;
        try {
            return paletteColor(token, !light);
        } catch (Resources.NotFoundException | IllegalStateException ignored) {
            // A missing system/app role is not allowed to prevent startup or hide the stock role.
            return original;
        }
    }

    public static long scheduledLight0(long original) { return scheduledColor(PRIMARY, true, original); }
    public static long scheduledLight4(long original) { return scheduledColor(ON_PRIMARY, true, original); }
    public static long scheduledLight5(long original) { return scheduledColor(LINK, true, original); }
    public static long scheduledLight7(long original) { return scheduledColor(CELL_BACKGROUND, true, original); }
    public static long scheduledLight8(long original) { return scheduledColor(CELL_BACKGROUND_TRANSLUCENT, true, original); }
    public static long scheduledLight9(long original) { return scheduledColor(HIGHLIGHT_BACKGROUND, true, original); }
    public static long scheduledLight10(long original) { return scheduledColor(UNREAD, true, original); }
    public static long scheduledLight13(long original) { return scheduledColor(GLASS_BACKGROUND, true, original); }
    public static long scheduledLight15(long original) { return scheduledColor(APP_BACKGROUND, true, original); }
    public static long scheduledDark0(long original) { return scheduledColor(PRIMARY, false, original); }
    public static long scheduledDark4(long original) { return scheduledColor(ON_PRIMARY, false, original); }
    public static long scheduledDark5(long original) { return scheduledColor(LINK, false, original); }
    public static long scheduledDark7(long original) { return scheduledColor(CELL_BACKGROUND, false, original); }
    public static long scheduledDark8(long original) { return scheduledColor(CELL_BACKGROUND_TRANSLUCENT, false, original); }
    public static long scheduledDark9(long original) { return scheduledColor(HIGHLIGHT_BACKGROUND, false, original); }
    public static long scheduledDark10(long original) { return scheduledColor(UNREAD, false, original); }
    public static long scheduledDark13(long original) { return scheduledColor(GLASS_BACKGROUND, false, original); }
    public static long scheduledDark15(long original) { return scheduledColor(APP_BACKGROUND, false, original); }

    private static boolean dynamicStyle(String style) {
        return isSupported() && (THEME_MATERIAL.equals(style) || THEME_CONTRAST.equals(style));
    }

    public static boolean isLightEnabled() { return !charcoalAvailable && dynamicStyle(lightStyle()); }

    public static boolean isDarkEnabled() { return !charcoalAvailable && dynamicStyle(darkStyle()); }

    public static boolean useMaterialBackground() { return THEME_MATERIAL.equals(themeStyle()); }

    // The Horizon bytecode calls these three only from a specific native dark factory.
    public static boolean useDarkMaterialBackground() { return THEME_MATERIAL.equals(darkStyle()) && (!charcoalAvailable || isSupported()); }
    public static boolean useDarkDimTheme() { return THEME_DIM.equals(darkStyle()); }
    public static boolean useDarkDefaultTheme() { return THEME_DEFAULT.equals(darkStyle()); }
    public static boolean useDarkCharcoalTheme() { return isCharcoalStyle(darkStyle()); }

    public static boolean useDimTheme() { return THEME_DIM.equals(themeStyle()); }
    public static boolean useDefaultTheme() { return THEME_DEFAULT.equals(themeStyle()); }
    public static boolean useCharcoalTheme() { return isCharcoalStyle(themeStyle()); }

    /** Effective palette for non-cached, general-purpose consumers such as live chrome and accents. */
    public static String themeStyle() {
        if (!charcoalAvailable) return sourceStyle();
        Context context = Utils.getContext();
        return context != null && TwitterTheme.isDarkModeActive(context) ? darkStyle() : lightStyle();
    }

    private static String sourceStyle() {
        if (!SettingsRegistry.isLoaded()) return THEME_CONTRAST;
        String active = ProcessStyle.VALUE;
        return !charcoalAvailable && isCharcoalStyle(active) ? THEME_CONTRAST : active;
    }

    static String launchLightStyle() { return lightStyle(); }

    private static String lightStyle() {
        if (!SettingsRegistry.isLoaded()) return charcoalAvailable ? THEME_DEFAULT : THEME_CONTRAST;
        return charcoalAvailable ? ProcessPicker.LIGHT : sourceStyle();
    }

    /** Variant identity, never the currently visible system mode, governs the dark cached scheme. */
    static String darkStyle() {
        if (!SettingsRegistry.isLoaded()) return charcoalAvailable ? THEME_DEFAULT : THEME_CONTRAST;
        return charcoalAvailable ? ProcessPicker.DARK : sourceStyle();
    }

    public static boolean isCharcoalStyle(String style) {
        return charcoalSurfaces(style) != null;
    }

    public static int settingsCharcoalSurface(String style, int role, int original) {
        return (int) (charcoalColor(style, false, role, ((long) original) << 32) >>> 32);
    }

    private static int[] charcoalSurfaces(String style) {
        if (THEME_CHARCOAL_DESIGN.equals(style)) return DESIGN_SURFACES;
        if (THEME_CHARCOAL_DARKER.equals(style)) return DARKER_SURFACES;
        return null;
    }

    static long charcoalColor(String style, boolean isLight, int role, long original) {
        int[] colors = charcoalSurfaces(style);
        if (isLight || colors == null || role < 0 || role >= colors.length ||
                (original & 0xFFFFFFFFL) != 0) return original;
        // Open up only the packed sRGB channels. Retain native alpha and avoid touching any
        // non-sRGB representation or caller-selected color override.
        return (original & 0xFF00000000000000L) | ((long) colors[role] << 32);
    }

    public static long charcoalBase(long original) {
        return charcoalColor(darkStyle(), false, CHARCOAL_BASE, original);
    }

    public static long charcoalSecondary(long original) {
        return charcoalColor(darkStyle(), false, CHARCOAL_SECONDARY, original);
    }

    public static long charcoalDivider(long original) {
        return charcoalColor(darkStyle(), false, CHARCOAL_DIVIDER, original);
    }

    // XDS evaluates the scheme's own isLight bit, not the currently visible Activity/theme.
    public static long xdsCharcoalSurface(int role, boolean isLight, long original) {
        return charcoalColor(isLight ? lightStyle() : darkStyle(), isLight, role, original);
    }

    /**
     * Maps the stored chooser value to a known theme. The legacy AMOLED value and unknown
     * values resolve to high contrast, which keeps their pure-black dark backgrounds.
     */
    static String normalizeThemeStyle(String style) {
        if (THEME_DEFAULT.equals(style)) return THEME_DEFAULT;
        if (THEME_MATERIAL.equals(style)) return THEME_MATERIAL;
        if (THEME_DIM.equals(style)) return THEME_DIM;
        if (charcoalSurfaces(style) != null) return style;
        return THEME_CONTRAST;
    }

    /**
     * Supplies the XDS dark-surface color used by transparent chrome and its haze tint. Material
     * You follows the dynamic surface, high contrast is pure black, and Dim keeps the classic
     * dim blue. With dynamic colors off there is no system surface to resolve, so Material You
     * keeps the native chrome.
     */
    public static long xdsChromeBackground(long originalColor) {
        if (charcoalAvailable) return originalColor; // On the scheduled target the constructor owns both variants.
        Context context = Utils.getContext();
        if (context == null) {
            throw new IllegalStateException("NewX XDS colors need the initialized host context");
        }

        if (useDefaultTheme()) return originalColor;
        if (useMaterialBackground()) {
            if (!isEnabled()) return originalColor;
            return color(DARK_SURFACE);
        }
        return resolveXdsChromeBackground(
                TwitterTheme.fromContext(context),
                themeStyle(),
                originalColor
        );
    }

    /**
     * The chrome background always matches the base surface of the selected fixed theme:
     * high-contrast chrome is pure black and Dim chrome is the classic dim blue.
     */
    static long resolveXdsChromeBackground(
            TwitterTheme theme,
            String themeStyle,
            long originalColor
    ) {
        if (theme == TwitterTheme.STANDARD) return originalColor;
        return pack(THEME_DIM.equals(themeStyle) ? DIM_XDS_BACKGROUND : BLACK_XDS_BACKGROUND);
    }

    /**
     * Supplies the light scheme's chrome background from its constructor. Only Material You
     * changes it, to the dynamic light surface the body uses. The dark scheme is handled by
     * {@link #xdsChromeBackground(long)} at class init, and light hosts keep native chrome for
     * High contrast and Dim.
     */
    public static long xdsSchemeBackground(boolean isLight, long originalColor) {
        if (charcoalAvailable && !isLight) {
            String style = darkStyle();
            if (isCharcoalStyle(style)) return charcoalColor(style, false, CHARCOAL_BASE, originalColor);
            if (THEME_DIM.equals(style)) return pack(DIM_XDS_BACKGROUND);
            if (THEME_AMOLED.equals(style) || THEME_CONTRAST.equals(style)) return pack(BLACK_XDS_BACKGROUND);
            if (THEME_MATERIAL.equals(style) && dynamicStyle(style)) return scheduledColor(APP_BACKGROUND, false, originalColor);
            return originalColor;
        }
        if (charcoalAvailable) return isLight ? scheduledColor(APP_BACKGROUND, true, originalColor) : originalColor;
        if (!isLight || !THEME_MATERIAL.equals(lightStyle()) || !isLightEnabled()) return originalColor;
        Context context = Utils.getContext();
        if (context == null) {
            throw new IllegalStateException("NewX XDS colors need the initialized host context");
        }
        if (!charcoalAvailable && TwitterTheme.fromContext(context) != TwitterTheme.STANDARD) return originalColor;
        return color(LIGHT_SURFACE);
    }

    public static long light(int token) {
        requireSupported();
        requireDynamicTheme(lightStyle());
        if (!THEME_MATERIAL.equals(lightStyle())) return contrastLightColor(token);
        return paletteColor(token, false);
    }

    /**
     * The DIM factory resolves through the same chooser-owned background family as LIGHTS_OUT.
     * The static Dim theme never reaches this method: its guard keeps the native palette.
     */
    public static long dark(int token) {
        requireSupported();
        requireDynamicTheme(darkStyle());
        if (THEME_MATERIAL.equals(darkStyle())) return paletteColor(token, true);
        return contrastDarkColor(token);
    }

    /** LIGHTS_OUT resolves through the same chooser-owned background family as the DIM factory. */
    public static long lightsOut(int token) {
        requireSupported();
        requireDynamicTheme(darkStyle());
        if (THEME_MATERIAL.equals(darkStyle())) return paletteColor(token, true);
        return contrastDarkColor(token);
    }

    /**
     * High-contrast light backgrounds are pure white with light-gray elevation; every other
     * token keeps the Material You role it has on the light palette.
     */
    static long contrastLightColor(int token) {
        return switch (token) {
            case CELL_BACKGROUND, APP_BACKGROUND -> pack(CONTRAST_LIGHT_BACKGROUND);
            case CELL_BACKGROUND_TRANSLUCENT -> pack(CONTRAST_LIGHT_TRANSLUCENT_BACKGROUND);
            case HIGHLIGHT_BACKGROUND -> pack(CONTRAST_LIGHT_ELEVATED_BACKGROUND);
            case GLASS_BACKGROUND -> pack(CONTRAST_LIGHT_GLASS_BACKGROUND);
            default -> paletteColor(token, false);
        };
    }

    /**
     * High-contrast dark backgrounds are pure black with LIGHTS_OUT elevation; every other
     * token keeps the Material You role it has on the dark palette. The Material You theme
     * bypasses this method and resolves every token from the dynamic dark palette.
     */
    static long contrastDarkColor(int token) {
        return switch (token) {
            case CELL_BACKGROUND, APP_BACKGROUND -> pack(BLACK_XDS_BACKGROUND);
            case CELL_BACKGROUND_TRANSLUCENT -> pack(CONTRAST_DARK_TRANSLUCENT_BACKGROUND);
            case HIGHLIGHT_BACKGROUND -> pack(CONTRAST_DARK_ELEVATED_BACKGROUND);
            case GLASS_BACKGROUND -> pack(CONTRAST_DARK_GLASS_BACKGROUND);
            default -> paletteColor(token, true);
        };
    }

    /**
     * XDS components such as nested quote bodies read text colors straight from the XDS scheme,
     * bypassing the Horizon palette. The scheme builds once per variant, so light/dark comes
     * from the scheme, not the current system theme.
     */
    public static long xdsForeground(int role, boolean isLight, long originalColor) {
        if (charcoalAvailable || !dynamicStyle(isLight ? lightStyle() : darkStyle())) return originalColor;
        return switch (role) {
            case XDS_FOREGROUND_PRIMARY ->
                    dynamicColor(!isLight, LIGHT_ON_SURFACE, DARK_ON_SURFACE);
            case XDS_FOREGROUND_SECONDARY, XDS_FOREGROUND_TERTIARY ->
                    dynamicColor(!isLight, LIGHT_ON_SURFACE_VARIANT, DARK_ON_SURFACE_VARIANT);
            default -> throw new IllegalArgumentException("Unknown NewX XDS foreground role: " + role);
        };
    }

    /**
     * The media viewer chrome draws its name, caption, and follow label as plain sRGB white over
     * video. Only that exact white is replaced, so every other text color keeps its value.
     */
    public static long mediaTextColor(long originalColor) {
        if (!isEnabled()) return originalColor;
        if (originalColor == SRGB_WHITE) return color(DARK_ON_SURFACE);
        // The author handle is a fixed opaque gray (#E5EAEC) that reads as secondary text.
        if (originalColor == SRGB_HANDLE_GRAY) return color(DARK_ON_SURFACE_VARIANT);
        return originalColor;
    }


    /**
     * Icon tint for the hooked media icon call sites. The hooked sites pass either explicit sRGB
     * white, Compose Unspecified ({@code Color.Unspecified} is the "None" color space id 0x10 with
     * zero components), or raw zero with the icon's default bit set (ambient LocalContentColor).
     * Raw zero is only passed with the default bit set at those sites, so it is replaced as the
     * ambient case. Only call sites patched to route through this hook are affected.
     */
    public static long mediaIconTint(long originalColor) {
        if (!isEnabled()) return originalColor;
        if (originalColor == SRGB_WHITE
                || originalColor == COMPOSE_UNSPECIFIED
                || originalColor == 0L) {
            return color(DARK_ON_SURFACE);
        }
        return originalColor;
    }

    /**
     * Clears the icon default-tint bit so the explicit palette tint from {@link #mediaIconTint}
     * takes effect instead of the ambient LocalContentColor. Hooked sites without the bit are
     * unchanged.
     */
    public static int mediaIconDefaults(int defaults) {
        if (!isEnabled()) return defaults;
        return defaults & ~ICON_DEFAULT_TINT_BIT;
    }

    /** Uses Material 3's lower-emphasis on-surface-variant role for normal action icons. */
    public static long inlineActionTint(long originalColor) {
        if (!isEnabled()) return originalColor;
        return inlineActionVariantTint(originalColor);
    }

    /**
     * Pure sRGB white is the media viewer's light-on-dark action tint, so it keeps the dark
     * on-surface-variant role on light hosts too, matching the dark theme. Every other value
     * follows the host.
     */
    private static long inlineActionVariantTint(long originalColor) {
        if (originalColor == SRGB_WHITE) return color(DARK_ON_SURFACE_VARIANT);
        return dynamicColor(isDarkTheme(), LIGHT_ON_SURFACE_VARIANT, DARK_ON_SURFACE_VARIANT);
    }

    /**
     * Action counts take an explicit content color only where the host overrides the default
     * (the media viewer passes plain white); an unspecified color keeps the default, which
     * already follows the tint. Only sRGB values are explicit: Compose encodes the unspecified
     * color with a different color space.
     */
    public static long inlineActionContentTint(long originalColor) {
        if (!isEnabled() || (originalColor & COMPOSE_COLOR_SPACE_MASK) != 0) return originalColor;
        return inlineActionVariantTint(originalColor);
    }

    /** Uses Material 3 primary for selected action icons. */
    public static long inlineActionActiveTint(long originalColor) {
        if (!isLikeThemingEnabled()) return originalColor;
        return dynamicColor(isDarkTheme(), LIGHT_PRIMARY, DARK_PRIMARY);
    }

    /**
     * Uses Material 3 on-surface for tab labels, icons, and selected indicators (XDS foreground
     * roles). Tab slots encode selection emphasis in alpha, so the incoming alpha is kept.
     */
    public static long tabTint(long originalColor) {
        if (!isEnabled()) return originalColor;
        return tabRole(isDarkTheme(), LIGHT_ON_SURFACE, DARK_ON_SURFACE, originalColor);
    }

    /** Lower-emphasis tab slots (XDS secondary) map to on-surface-variant with alpha kept. */
    public static long tabSecondaryTint(long originalColor) {
        if (!isEnabled()) return originalColor;
        return tabRole(
                isDarkTheme(),
                LIGHT_ON_SURFACE_VARIANT,
                DARK_ON_SURFACE_VARIANT,
                originalColor
        );
    }

    private static long tabRole(boolean dark, String lightName, String darkName, long originalColor) {
        int alpha = (int) (originalColor >>> 56) << 24;
        return pack((requiredColor(dark ? darkName : lightName) & 0x00FFFFFF) | alpha);
    }

    /** Lottie heart assets embed red fills and cannot inherit Compose's dynamic content color. */
    public static boolean inlineLikeAnimation(boolean originalValue) {
        return !isLikeThemingEnabled() && originalValue;
    }

    public static long accentTone0(long originalColor, boolean enabled) {
        return accentTone(0, originalColor, enabled);
    }

    public static long accentTone1(long originalColor, boolean enabled) {
        return accentTone(1, originalColor, enabled);
    }

    public static long accentTone2(long originalColor, boolean enabled) {
        return accentTone(2, originalColor, enabled);
    }

    public static long accentTone3(long originalColor, boolean enabled) {
        return accentTone(3, originalColor, enabled);
    }

    public static long accentTone4(long originalColor, boolean enabled) {
        return accentTone(4, originalColor, enabled);
    }

    public static long accentTone5(long originalColor, boolean enabled) {
        return accentTone(5, originalColor, enabled);
    }

    public static long accentTone6(long originalColor, boolean enabled) {
        return accentTone(6, originalColor, enabled);
    }

    public static long accentTone7(long originalColor, boolean enabled) {
        return accentTone(7, originalColor, enabled);
    }

    public static long accentTone8(long originalColor, boolean enabled) {
        return accentTone(8, originalColor, enabled);
    }

    public static long accentTone9(long originalColor, boolean enabled) {
        return accentTone(9, originalColor, enabled);
    }

    public static long accentTone10(long originalColor, boolean enabled) {
        return accentTone(10, originalColor, enabled);
    }

    public static long accentTone11(long originalColor, boolean enabled) {
        return accentTone(11, originalColor, enabled);
    }

    public static long accentTone12(long originalColor, boolean enabled) {
        return accentTone(12, originalColor, enabled);
    }

    /** Replaces NewX's 13-step blue ramp while retaining its original pre-Android-12 value. */
    private static long accentTone(int tone, long originalColor, boolean enabled) {
        if (!enabled) return originalColor;

        String resourceName = switch (tone) {
            case 0 -> "material_dynamic_primary100";
            case 1 -> "material_dynamic_primary99";
            case 2 -> "material_dynamic_primary95";
            case 3 -> "material_dynamic_primary90";
            case 4 -> "material_dynamic_primary80";
            case 5 -> "material_dynamic_primary70";
            case 6 -> "material_dynamic_primary60";
            case 7 -> "material_dynamic_primary50";
            case 8 -> "material_dynamic_primary40";
            case 9 -> "material_dynamic_primary30";
            case 10 -> "material_dynamic_primary20";
            case 11 -> "material_dynamic_primary10";
            case 12 -> "material_dynamic_primary0";
            default -> throw new IllegalArgumentException(
                    "Unknown NewX dynamic accent tone: " + tone
            );
        };
        if (!charcoalAvailable) return pack(requiredColor(resourceName, ACCENT_FRAMEWORK_NAMES[tone]));
        try {
            return pack(requiredColor(resourceName, ACCENT_FRAMEWORK_NAMES[tone]));
        } catch (Resources.NotFoundException | IllegalStateException ignored) {
            return originalColor;
        }
    }

    private static long paletteColor(int token, boolean dark) {
        return switch (token) {
            case PRIMARY, LINK -> dynamicColor(dark, LIGHT_PRIMARY, DARK_PRIMARY);
            case PRIMARY_TEXT -> dynamicColor(dark, LIGHT_ON_SURFACE, DARK_ON_SURFACE);
            case SECONDARY_TEXT, TERTIARY ->
                    dynamicColor(dark, LIGHT_ON_SURFACE_VARIANT, DARK_ON_SURFACE_VARIANT);
            // Tombstone is a container background in the Compose post interstitial, not text.
            case TOMBSTONE -> dynamicColor(
                    dark,
                    LIGHT_SURFACE_CONTAINER_HIGH,
                    DARK_SURFACE_CONTAINER_HIGH
            );
            case ON_PRIMARY -> dynamicColor(dark, LIGHT_ON_PRIMARY, DARK_ON_PRIMARY);
            case DIVIDER, BORDER -> dynamicColor(dark, LIGHT_OUTLINE_VARIANT, DARK_OUTLINE_VARIANT);
            // Surfaces on the dark paths come from the dark style chooser; only the light palette
            // reads the Material You surface roles here.
            case CELL_BACKGROUND, APP_BACKGROUND ->
                    dynamicColor(dark, LIGHT_SURFACE, DARK_SURFACE);
            case CELL_BACKGROUND_TRANSLUCENT -> colorWithAlpha(
                    dark ? DARK_SURFACE_CONTAINER_LOW : LIGHT_SURFACE_CONTAINER_LOW,
                    ALPHA_STANDARD_DIM_TRANSLUCENT
            );
            case HIGHLIGHT_BACKGROUND ->
                    dynamicColor(dark, LIGHT_SURFACE_CONTAINER_HIGH, DARK_SURFACE_CONTAINER_HIGH);
            case UNREAD -> dynamicColor(dark, LIGHT_PRIMARY_CONTAINER, DARK_PRIMARY_CONTAINER);
            case GLASS_BORDER -> dynamicColor(dark, LIGHT_OUTLINE, DARK_OUTLINE);
            case GLASS_BACKGROUND -> colorWithAlpha(
                    dark ? DARK_SURFACE : LIGHT_SURFACE,
                    ALPHA_GLASS_BACKGROUND
            );
            case GLASS_SHADOW -> black(
                    dark ? ALPHA_DARK_GLASS_SHADOW : ALPHA_LIGHT_GLASS_SHADOW
            );
            default -> throw new IllegalArgumentException("Unknown NewX dynamic color token: " + token);
        };
    }

    private static boolean isLikeThemingEnabled() {
        return (isEnabled() || likeToggleAvailable && isScheduledAccentEnabled())
                && SettingsRegistry.getBooleanOrDefault(DYNAMIC_LIKE_SETTING, false);
    }

    private static long dynamicColor(boolean dark, String lightName, String darkName) {
        return color(dark ? darkName : lightName);
    }

    private static boolean isDarkTheme() {
        Context context = Utils.getContext();
        if (context == null) {
            throw new IllegalStateException(
                    "NewX dynamic color needs the initialized host application context"
            );
        }
        return TwitterTheme.fromContext(context).isDark();
    }

    private static long colorWithAlpha(String resourceName, int alpha) {
        return pack((requiredColor(resourceName) & 0x00FFFFFF) | (alpha << 24));
    }

    private static long color(String resourceName) {
        return pack(requiredColor(resourceName));
    }

    private static long black(int alpha) {
        return pack(alpha << 24);
    }

    /**
     * Guards the dynamic palette entry points. The static Dim and Default themes keep the
     * native palette, so reaching them means the injected guard failed closed.
     */
    private static void requireDynamicTheme(String style) {
        if (THEME_MATERIAL.equals(style) || THEME_CONTRAST.equals(style)) return;
        throw new IllegalStateException("NewX dynamic palette requires a dynamic theme");
    }

    private static int requiredColor(String resourceName) {
        return requiredColor(resourceName, null);
    }

    /**
     * Reads an app color resource, optionally falling back to the Android 12 framework palette.
     * 12.33 alpha.02 shrank the app's {@code material_dynamic_primary*} ramp out of its resources,
     * but each tone is the same value as the framework's {@code system_accent1_*} color.
     */
    private static int requiredColor(String resourceName, String frameworkFallbackName) {
        Context context = Utils.getContext();
        if (context == null) {
            throw new IllegalStateException(
                    "NewX dynamic color needs the initialized host application context"
            );
        }

        Resources resources = context.getResources();
        int resourceId = resourceId(
                resources,
                context.getPackageName(),
                resourceName,
                frameworkFallbackName
        );
        return resources.getColor(resourceId, context.getTheme());
    }

    /**
     * Resolves and caches resource IDs while leaving values live through the current Theme.
     * Configuration and AssetManager changes clear the ID map; value-only overlays keep resource
     * IDs stable and are observed by the fresh getColor call in requiredColor.
     */
    static int resourceId(
            Resources resources,
            String packageName,
            String resourceName,
            String frameworkFallbackName
    ) {
        synchronized (DynamicColorPalette.class) {
            AssetManager assets = resources.getAssets();
            Configuration configuration = resources.getConfiguration();
            ResourceIdCache cache = resourceIdCache;
            if (cache == null
                    || cache.resources.get() != resources
                    || cache.assets.get() != assets
                    || !cache.configuration.equals(configuration)) {
                cache = new ResourceIdCache(resources, assets, configuration);
                resourceIdCache = cache;
            }

            Map<String, Map<String, Integer>> packageIds = cache.ids.get(packageName);
            Map<String, Integer> resourceIds = packageIds == null
                    ? null
                    : packageIds.get(resourceName);
            Integer cached = resourceIds == null
                    ? null
                    : resourceIds.get(frameworkFallbackName);
            if (cached != null) return cached;

            int id = resources.getIdentifier(resourceName, "color", packageName);
            if (id == 0 && frameworkFallbackName != null) {
                id = resources.getIdentifier(frameworkFallbackName, "color", "android");
            }
            if (id == 0) {
                throw new IllegalStateException(
                        "NewX dynamic color resource is missing on Android 12+: " + resourceName
                );
            }
            if (packageIds == null) {
                packageIds = new HashMap<>();
                cache.ids.put(packageName, packageIds);
            }
            if (resourceIds == null) {
                resourceIds = new HashMap<>();
                packageIds.put(resourceName, resourceIds);
            }
            resourceIds.put(frameworkFallbackName, id);
            return id;
        }
    }

    private static final class ResourceIdCache {
        final WeakReference<Resources> resources;
        final WeakReference<AssetManager> assets;
        final Configuration configuration;
        final Map<String, Map<String, Map<String, Integer>>> ids = new HashMap<>();

        ResourceIdCache(Resources resources, AssetManager assets, Configuration configuration) {
            this.resources = new WeakReference<>(resources);
            this.assets = new WeakReference<>(assets);
            this.configuration = new Configuration(configuration);
        }
    }

    private static long pack(int argb) {
        return ((long) argb) << 32;
    }

    private static void requireSupported() {
        if (isSupported()) return;
        throw new IllegalStateException("NewX dynamic color requires Android 12 or newer");
    }
}

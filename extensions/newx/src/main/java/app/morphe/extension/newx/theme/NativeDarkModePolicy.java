package app.morphe.extension.newx.theme;

/** Resolve independent light and dark backgrounds and the accent layer without changing X's schedule. */
final class NativeDarkModePolicy {
    static final String DESIGN = "charcoal_design";
    static final String DARKER = "charcoal_darker";
    static final String INHERIT = "inherit";
    static final String NONE = "none";
    static final String AMOLED = "amoled_black";
    static final String DIM = "dim";
    static final String DEFAULT = "default";
    static final String MATERIAL = "material";
    static final String CONTRAST = "contrast";
    static final String ON = "on";
    static final String OFF = "off";

    private NativeDarkModePolicy() {}

    static String choice(int row) {
        return switch (row) {
            case 0 -> DEFAULT;
            case 1, 5 -> MATERIAL;
            case 2 -> AMOLED;
            case 3 -> DIM;
            case 4 -> DARKER;
            default -> throw new IllegalArgumentException("Unknown theme row " + row);
        };
    }

    static boolean isLightRow(int row) { return row == 0 || row == 1; }
    static boolean isMaterialRow(int row) { return MATERIAL.equals(choice(row)); }
    static boolean isShade(String value) { return DESIGN.equals(value) || DARKER.equals(value); }
    static boolean hasOverride(String value) {
        return NONE.equals(value) || AMOLED.equals(value) || DIM.equals(value) || isShade(value) ||
                MATERIAL.equals(value) || CONTRAST.equals(value);
    }

    static String legacyStyle(String base, String dark) {
        return hasOverride(dark) ? (NONE.equals(dark) ? DEFAULT : dark) : base;
    }

    static String darkStyle(String base, String dark) {
        String style = legacyStyle(base, dark);
        if (isShade(style)) return DARKER;
        return CONTRAST.equals(style) || DEFAULT.equals(style) ? AMOLED : style;
    }

    static String lightStyle(String base, String dark, String light) {
        if (DEFAULT.equals(light) || MATERIAL.equals(light)) return light;
        return MATERIAL.equals(legacyStyle(base, dark)) ? MATERIAL : DEFAULT;
    }

    static boolean accents(String base, String dark, String stored) {
        if (ON.equals(stored)) return true;
        if (OFF.equals(stored)) return false;
        String legacy = legacyStyle(base, dark);
        return MATERIAL.equals(legacy) || CONTRAST.equals(legacy);
    }

    static String manualMode(boolean light) { return light ? "OFF" : "ON"; }

    static String effectiveBackground(String background, boolean light, boolean allowMaterial) {
        return !allowMaterial && MATERIAL.equals(background) ? (light ? DEFAULT : AMOLED) : background;
    }

    static boolean selected(String base, String dark, String light, boolean allowMaterial, String mode, int row) {
        boolean lightRow = isLightRow(row);
        if (!("AUTO".equals(mode) || manualMode(lightRow).equals(mode))) return false;
        String style = lightRow ? lightStyle(base, dark, light) : darkStyle(base, dark);
        return choice(row).equals(effectiveBackground(style, lightRow, allowMaterial));
    }
}

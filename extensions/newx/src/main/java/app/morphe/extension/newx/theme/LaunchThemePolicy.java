package app.morphe.extension.newx.theme;

/** Stable style names: Android persists these names, not the resource IDs. */
final class LaunchThemePolicy {
    private LaunchThemePolicy() {}

    static int revealForeground(int fill, int original) {
        if ((fill >>> 24) != 255) return original;
        double luminance = .2126 * linear((fill >>> 16) & 255)
                + .7152 * linear((fill >>> 8) & 255) + .0722 * linear(fill & 255);
        // The point where black and white have the same contrast ratio.
        return luminance >= .1791287847 ? 0xff000000 : 0xffffffff;
    }

    private static double linear(int channel) {
        double normalized = channel / 255.0;
        return normalized <= .04045 ? normalized / 12.92
                : Math.pow((normalized + .055) / 1.055, 2.4);
    }

    static String resource(String nativeMode, String lightStyle, String darkStyle) {
        boolean materialLight = "material".equals(lightStyle);
        String light = materialLight ? "MaterialLight" : "Light";
        String dark = switch (darkStyle) {
            case "dim" -> "Dim";
            case "charcoal_darker", "charcoal_design" -> "Charcoal";
            case "material" -> "MaterialDark";
            default -> "Black";
        };
        if ("OFF".equals(nativeMode)) return "PikoLaunch" + light;
        if ("ON".equals(nativeMode)) return "PikoLaunch" + dark;
        return "PikoLaunchAuto" + light + dark;
    }
}

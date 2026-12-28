package app.morphe.extension.newx.timeline;

import app.morphe.extension.newx.utils.HostUnit;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import kotlin.jvm.functions.Function1;

/** Keeps the existing interactive transform and shrinks the remaining amount at draw time. */
public final class CompactGlassPaint {
    private static final String SETTING = "newx.experimental.compact_navigation_bar";
    static final float SCALE = 0.88f;
    public static final float PAINT_X = 0.82f;
    public static final float PAINT_Y = 44f / 62f;
    public static final float INNER_DP = 36f;
    private static final float STOCK_INNER_DP = 54f;
    private static Function1<Object, Object> layer;
    private static Function1<Object, Object> drawLayer, glyphLayer;

    public static boolean paintsCompact() { return drawLayer != null; }

    public static float innerHeight(float original) {
        return original * (INNER_DP / PAINT_Y / STOCK_INNER_DP);
    }

    public static int cornerXBits(float width, float height, float original) {
        return Float.floatToRawIntBits(paintsCompact() ? Math.min(width, height * PAINT_Y / PAINT_X) / 2f : original);
    }

    public static int cornerYBits(float width, float height, float original) {
        return Float.floatToRawIntBits(paintsCompact() ? Math.min(height, width * PAINT_X / PAINT_Y) / 2f : original);
    }

    private CompactGlassPaint() {}

    // X renames these Compose classes and members between builds; the patch passes them in.
    private static volatile Class<?> layerScope, drawScope;
    private static volatile String sizeName, contextName, canvasName;

    public static void registerScopes(Class<?> layer, Class<?> draw) {
        layerScope = layer;
        drawScope = draw;
    }

    public static void registerNames(String size, String context, String canvas) {
        sizeName = size;
        contextName = context;
        canvasName = canvas;
    }

    /** "save|restore|translate|scale|drawContent|animation value field" */
    private static volatile String[] canvasCalls;

    public static void registerCanvas(String names) {
        canvasCalls = names.split("\\|");
    }

    // One composition shape per process; don't latch a false value before settings are loaded.
    private static class Choice {
        static final boolean ENABLED = SettingsRegistry.getBooleanOrDefault(SETTING, false);
    }

    public static Function1<?, ?> centeredLayer(Object composer) {
        if (!SettingsRegistry.isLoaded() || !Choice.ENABLED || composer == null) return null;
        if (layer != null) return layer;
        try {
            ClassLoader host = composer.getClass().getClassLoader();
            Class<?> scope = layerScope;
            Method scaleX = scope.getMethod("p", float.class);
            Method scaleY = scope.getMethod("q", float.class);
            Object unit = HostUnit.of(host);
            if (unit == null) return null;
            return layer = target -> {
                try {
                    scaleX.invoke(target, SCALE);
                    scaleY.invoke(target, SCALE);
                }
                catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // Neither axis should stay compact if applying the pair fails. Roll
                    // both back independently so one unavailable axis cannot block the other.
                    restore(scaleX, target);
                    restore(scaleY, target);
                }
                return unit;
            };
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    public static Function1<?, ?> smallerPaint(Object composer) {
        if (composer == null || !SettingsRegistry.isLoaded() || !Choice.ENABLED) return null;
        if (drawLayer != null) return drawLayer;
        Function1<Object, Object> shell = paint(composer, 0, null);
        Function1<Object, Object> glyph = paint(composer, 1, null);
        if (shell == null || glyph == null) return null;
        glyphLayer = glyph;
        return drawLayer = shell;
    }

    public static Function1<?, ?> glyphPaint(Object item) {
        // The compact Compose art already compensates for this transform independently.
        return app.morphe.extension.newx.misc.ClassicComposeBar.isGlassAction(item) ? null : glyphLayer;
    }

    /** Non-null for the entire compact composition, independent of the selected tab. */
    public static Function1<?, ?> splitBackdropPaint(Object composer, Object transition, Object selected) {
        if (composer == null || transition == null || !paintsCompact()) return null;
        try {
            return paint(composer, 2, new Backdrop(transition,
                    selected instanceof Enum<?> tab && "HOME".equals(tab.name())));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private record Backdrop(Object transition, boolean home, Field progress, Method value) {
        Backdrop(Object transition, boolean home) throws ReflectiveOperationException {
            this(transition, home, transition.getClass().getField(canvasCalls[5]));
        }

        private Backdrop(Object transition, boolean home, Field progress) throws ReflectiveOperationException {
            this(transition, home, progress, progress.getType().getMethod("getValue"));
        }

        float scaleX() {
            if (!home) return 1f;
            try {
                float current = ((Number) value.invoke(progress.get(transition))).floatValue();
                if (Float.isFinite(current)) {
                    float weight = Math.max(0f, Math.min(1f, current / 0.20f));
                    return (PAINT_Y / PAINT_X) + (1f - PAINT_Y / PAINT_X) * weight;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Preserve the existing shape if the native snapshot read is unavailable.
            }
            return 1f;
        }
    }

    // kind 0: Compact outer canvas; 1: glyph compensation; 2: independent backdrop.
    private static Function1<Object, Object> paint(Object composer, int kind, Backdrop backdrop) {
        try {
            Class<?> scope = drawScope;
            Method drawContent = scope.getMethod(canvasCalls[4]);
            Method size = scope.getMethod(sizeName);
            Method context = scope.getMethod(contextName);
            Method canvas = context.getReturnType().getMethod(canvasName);
            Class<?> canvasType = canvas.getReturnType();
            Method save = canvasType.getMethod(canvasCalls[0]);
            Method restore = canvasType.getMethod(canvasCalls[1]);
            Method translate = canvasType.getMethod(canvasCalls[2], float.class, float.class);
            Method scale = canvasType.getMethod(canvasCalls[3], float.class, float.class);
            return target -> {
                Object nativeCanvas = null;
                boolean saved = false;
                try {
                    long bounds = (Long) size.invoke(target);
                    float x = Float.intBitsToFloat((int) (bounds >>> 32)) * .5f;
                    float y = Float.intBitsToFloat((int) bounds) * .5f;
                    float backdropX = backdrop == null ? 1f : backdrop.scaleX();
                    if (Float.isFinite(x) && Float.isFinite(y) && x > 0 && y > 0
                            && (kind != 2 || backdropX != 1f)) {
                        nativeCanvas = canvas.invoke(context.invoke(target));
                        save.invoke(nativeCanvas);
                        saved = true;
                        if (kind == 2) {
                            // This draw pass owns fill, rim and shadow only. Its native clip
                            // travels with the backdrop; the original Column stays unscaled.
                            translate.invoke(nativeCanvas, x, y);
                            scale.invoke(nativeCanvas, backdropX, 1f);
                            translate.invoke(nativeCanvas, -x, -y);
                        } else if (kind == 1) {
                            translate.invoke(nativeCanvas, x, y);
                            scale.invoke(nativeCanvas, 1f, PAINT_X / PAINT_Y);
                            translate.invoke(nativeCanvas, -x, -y);
                        } else {
                            // Existing 0.88 hit layer is centered. Compensate its bottom edge,
                            // then compress visible height toward the original unscaled bottom.
                            translate.invoke(nativeCanvas, x, y * (2f + (1f - SCALE) / SCALE));
                            scale.invoke(nativeCanvas, PAINT_X / SCALE, PAINT_Y / SCALE);
                            translate.invoke(nativeCanvas, -x, -2f * y);
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    if (saved) {
                        restoreCanvas(restore, nativeCanvas);
                        saved = false;
                    }
                }
                try {
                    return drawContent.invoke(target);
                } catch (InvocationTargetException thrown) {
                    Throwable cause = thrown.getCause();
                    if (cause instanceof Error) throw (Error) cause;
                    if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                    throw new IllegalStateException("Native glass content draw failed", cause);
                } catch (IllegalAccessException impossible) {
                    throw new IllegalStateException("Unable to draw native glass content", impossible);
                } finally {
                    if (saved) restoreCanvas(restore, nativeCanvas);
                }
            };
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static void restoreCanvas(Method restore, Object canvas) {
        try { restore.invoke(canvas); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
    }

    private static void restore(Method setter, Object target) {
        try { setter.invoke(target, 1f); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // A scope that rejects its own native setter cannot be repaired here.
        }
    }
}

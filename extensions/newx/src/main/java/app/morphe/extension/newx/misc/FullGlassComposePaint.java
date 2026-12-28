package app.morphe.extension.newx.misc;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.newx.timeline.ClassicComposeIcon;
import app.morphe.extension.newx.timeline.CompactGlassPaint;
import kotlin.jvm.functions.Function1;

/** Extends the Compose button's background paint using the existing item's exact native slot. */
public final class FullGlassComposePaint {
    private static final float EDGE_DP = 2f;
    private static final long BLUE = 0xFF1D9BF000000000L;
    private static volatile Layer layer;
    private record Layer(Object icon, Function1<Object, Object> draw) {}

    private FullGlassComposePaint() {}

    /** The draw scope's size getter, set by the patch. */
    private static String sizeName() {
        return "b";
    }

    private static String drawContentName() {
        return "a";
    }

    static float width(float slot, float height, float density) {
        if (!Float.isFinite(slot) || !Float.isFinite(height) || !Float.isFinite(density)
                || slot <= 0 || height <= 0 || density <= 0) return 0f;
        // Reserve two dp at each measured slot edge, then use a native-style stadium.
        // When the width can't meaningfully exceed its native height, use a true circle.
        float edge = EDGE_DP * density;
        float room = slot - 2f * edge;
        if (room >= height + edge) return room;
        // The opening layout can temporarily compress a slot almost to zero. Don't draw a
        // full-size overlay across neighboring buttons when each side would spill over 2dp.
        return slot + 2f * edge >= height ? height : 0f;
    }

    public static Function1<?, ?> forItem(Object item, Object composeIcon) {
        if (!ClassicComposeBar.isGlassAction(item) || CompactGlassPaint.paintsCompact()
                || !SettingsRegistry.isLoaded()
                || SettingsRegistry.getBooleanOrDefault("newx.experimental.compact_navigation_bar", false)) return null;
        Layer known = layer;
        if (known != null && known.icon() == composeIcon) return known.draw();
        try {
            ClassLoader loader = item.getClass().getClassLoader();
            Class<?> draw = Class.forName("androidx.compose.ui.graphics.drawscope.d", false, loader);
            Method bounds = draw.getMethod(sizeName());
            Method found = null;
            // The static rounded rectangle helper is renamed between builds; its shape is not.
            for (Method method : draw.getMethods()) {
                Class<?>[] types = method.getParameterTypes();
                if (java.lang.reflect.Modifier.isStatic(method.getModifiers()) && types.length == 9 && types[0] == draw
                        && types[1] == long.class && types[2] == long.class && types[3] == long.class
                        && types[4] == long.class && types[6] == float.class && types[7] == int.class
                        && types[8] == int.class) {
                    if (found != null) return null;
                    found = method;
                }
            }
            if (found == null) return null;
            Method roundRect = found;
            // Ask the draw scope for its own density, so external displays and per-window
            // density keep the right width.
            String[] toPx = GlassComposeHighlight.toPxName().split("\\|");
            Method px = Class.forName(toPx[0], false, loader).getMethod(toPx[1], float.class);
            Object unit = Class.forName("kotlin.Unit", false, loader).getField("a").get(null);
            if (unit == null) return null;
            Function1<Object, Object> painter = target -> {
                try {
                    long size = (Long) bounds.invoke(target);
                    float slot = Float.intBitsToFloat((int) (size >>> 32));
                    float height = Float.intBitsToFloat((int) size);
                    float density = (Float) px.invoke(target, 1f);
                    float paintedWidth = width(slot, height, density);
                    if (paintedWidth > 0) {
                        roundRect.invoke(null, target, ClassicComposeIcon.fullGlassBackground(composeIcon, BLUE),
                                pack((slot-paintedWidth)*.5f, 0f),
                                pack(paintedWidth, height), pack(height*.5f, height*.5f), null, 0f, 0, 240);
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // The standard-size vector remains available if the widening paint can't run.
                }
                try {
                    target.getClass().getMethod(drawContentName()).invoke(target);
                } catch (InvocationTargetException error) {
                    // A native drawing failure is still a native drawing failure.
                    Throwable cause = error.getCause();
                    if (cause instanceof RuntimeException failure) throw failure;
                    if (cause instanceof Error failure) throw failure;
                    throw new IllegalStateException(cause);
                } catch (IllegalAccessException | NoSuchMethodException error) {
                    throw new IllegalStateException(error);
                }
                return unit;
            };
            layer = new Layer(composeIcon, painter);
            return painter;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static long pack(float x, float y) {
        return (long) Float.floatToRawIntBits(x) << 32 | (Float.floatToRawIntBits(y) & 0xffffffffL);
    }
}

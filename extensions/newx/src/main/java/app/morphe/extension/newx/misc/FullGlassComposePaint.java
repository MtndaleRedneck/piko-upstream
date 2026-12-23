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
            Class<?> contentDraw = Class.forName("androidx.compose.ui.node.k0", false, loader);
            Class<?> style = Class.forName("androidx.compose.ui.graphics.drawscope.e", false, loader);
            Class<?> densityType = Class.forName("androidx.compose.ui.unit.c", false, loader);
            Method bounds = draw.getMethod("b");
            Method px = densityType.getMethod("f1", float.class);
            Method content = contentDraw.getMethod("a");
            Method roundRect = draw.getMethod("F", draw, long.class, long.class, long.class, long.class,
                    style, float.class, int.class, int.class);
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
                    content.invoke(target);
                } catch (InvocationTargetException error) {
                    // A native drawing failure is still a native drawing failure.
                    Throwable cause = error.getCause();
                    if (cause instanceof RuntimeException failure) throw failure;
                    if (cause instanceof Error failure) throw failure;
                    throw new IllegalStateException(cause);
                } catch (IllegalAccessException error) {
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

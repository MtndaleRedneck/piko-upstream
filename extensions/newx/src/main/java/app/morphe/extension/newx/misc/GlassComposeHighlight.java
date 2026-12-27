package app.morphe.extension.newx.misc;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.newx.timeline.CompactGlassPaint;

/** Paint-only geometry; never changes native layout, touch bounds, or animation state. */
public final class GlassComposeHighlight {
    private record Slot(int compose, int count) {}
    private static final Map<Object, Slot> SLOTS = new WeakHashMap<>();
    private static volatile Access access;

    private GlassComposeHighlight() {}

    public static void rememberSlots(Object nativeSelection, List<?> displayed) {
        if (nativeSelection == null) return;
        int count = displayed == null ? 0 : displayed.size();
        int compose = count == 0 ? -1 : ClassicComposeBar.glassIndex(displayed);
        if (compose <= 0 || compose * 2 != count - 1) compose = -1;
        synchronized (SLOTS) {
            if (compose < 0) SLOTS.remove(nativeSelection);
            else SLOTS.put(nativeSelection, new Slot(compose, count));
        }
    }

    public static float[] insets(Object selection, Object geometry, Object density, float width, float height) {
        Slot slot;
        synchronized (SLOTS) { slot = SLOTS.get(selection); }
        boolean compact = CompactGlassPaint.paintsCompact();
        if ((!compact && slot == null) || geometry == null || density == null) return null;
        float newHeight = compact ? CompactGlassPaint.innerHeight(height) : height;
        float[] compactHeightOnly = compact ? new float[]{0f, (height-newHeight)/2f} : null;
        if (slot == null) return compactHeightOnly;
        try {
            Access a = access;
            if (a == null) access = a = new Access(selection, geometry, density);
            float current = ((Number) a.indexValue.invoke(a.animation.get(selection))).floatValue();
            int count = a.count.getInt(geometry);
            if (count != slot.count) return compactHeightOnly;
            float unit = a.pixelsPerDp(density);
            float[] centers = (float[]) a.positions.get(geometry);
            float[] widths = (float[]) a.widths.get(geometry);
            if (compact) {
                return GlassComposeGeometry.compactInsets(current, slot.compose, count, width, height,
                        centers, widths, a.padding.getFloat(geometry), a.extra.getFloat(geometry), unit, newHeight,
                        CompactGlassPaint.PAINT_X, CompactGlassPaint.PAINT_Y, CompactGlassPaint.INNER_DP);
            }
            return GlassComposeGeometry.inset(current, slot.compose, count, width, height, centers, widths,
                    a.padding.getFloat(geometry), a.extra.getFloat(geometry), unit);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return compactHeightOnly;
        }
    }

    private static final class Access {
        final Field animation, count, positions, widths, padding, extra;
        final Method indexValue;
        final Method[] conversions;
        Access(Object selection, Object geometry, Object density) throws ReflectiveOperationException {
            animation = selection.getClass().getField("b");
            indexValue = animation.getType().getMethod("e");
            count = geometry.getClass().getField("d");
            padding = geometry.getClass().getField("b");
            extra = geometry.getClass().getField("c");
            positions = geometry.getClass().getField("e");
            widths = geometry.getClass().getField("f");
            conversions = floatConversions(density.getClass());
        }

        // Density has two float conversions, dp to px and px to dp. X renames both per build,
        // so take the larger result for 1, which is dp to px on any screen denser than mdpi.
        float pixelsPerDp(Object density) throws ReflectiveOperationException {
            float result = 0f;
            for (Method conversion : conversions) {
                result = Math.max(result, ((Number) conversion.invoke(density, 1f)).floatValue());
            }
            if (result <= 0f) throw new NoSuchMethodException("density conversion");
            return result;
        }

        private static Method[] floatConversions(Class<?> type) {
            java.util.List<Method> found = new java.util.ArrayList<>();
            java.util.ArrayDeque<Class<?>> queue = new java.util.ArrayDeque<>();
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                java.util.Collections.addAll(queue, c.getInterfaces());
            }
            while (!queue.isEmpty()) {
                Class<?> candidate = queue.removeFirst();
                java.util.Collections.addAll(queue, candidate.getInterfaces());
                if (!candidate.getName().startsWith("androidx.compose.ui.unit.")) continue;
                for (Method method : candidate.getMethods()) {
                    if (method.getReturnType() == float.class && method.getParameterTypes().length == 1
                            && method.getParameterTypes()[0] == float.class) found.add(method);
                }
            }
            return found.toArray(new Method[0]);
        }
    }
}

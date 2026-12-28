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

    /** "selection animation|value getter|count|padding|extra|positions|widths", set by the patch. */
    static String fieldNames() {
        return "b|e|d|b|c|e|f";
    }

    /** Density's dp to pixel method as "class|method", set by the patch from X's own glass code. */
    static String toPxName() {
        return "androidx.compose.ui.unit.c|f1";
    }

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
            float unit = ((Number) a.toPx.invoke(density, 1f)).floatValue();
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
        final Method indexValue, toPx;
        Access(Object selection, Object geometry, Object density) throws ReflectiveOperationException {
            String[] field = fieldNames().split("\\|");
            animation = selection.getClass().getField(field[0]);
            indexValue = animation.getType().getMethod(field[1]);
            count = geometry.getClass().getField(field[2]);
            padding = geometry.getClass().getField(field[3]);
            extra = geometry.getClass().getField(field[4]);
            positions = geometry.getClass().getField(field[5]);
            widths = geometry.getClass().getField(field[6]);
            String[] name = toPxName().split("\\|");
            toPx = Class.forName(name[0], false, density.getClass().getClassLoader()).getMethod(name[1], float.class);
        }
    }
}

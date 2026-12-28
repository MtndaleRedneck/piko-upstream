package app.morphe.extension.newx.utils;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/** X's own kotlin.Unit instance. R8 renames the singleton field, so find it by its type. */
public final class HostUnit {
    private HostUnit() {}

    public static Object of(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> unit = Class.forName("kotlin.Unit", false, loader);
        for (Field field : unit.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == unit) {
                field.setAccessible(true);
                return unit.cast(field.get(null));
            }
        }
        throw new NoSuchFieldException("kotlin.Unit instance");
    }
}

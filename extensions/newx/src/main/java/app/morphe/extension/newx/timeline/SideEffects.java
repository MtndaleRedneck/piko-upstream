package app.morphe.extension.newx.timeline;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Compose SideEffect takes its two arguments in a different order on older app builds. */
final class SideEffects {
    private SideEffects() {}

    static Method resolve(Class<?> owner, String name, Class<?> composer) throws NoSuchMethodException {
        try {
            return owner.getMethod(name, composer, kotlin.jvm.functions.Function0.class);
        } catch (NoSuchMethodException older) {
            return owner.getMethod(name, kotlin.jvm.functions.Function0.class, composer);
        }
    }

    static void run(Method sideEffect, Object composer, Object effect)
            throws IllegalAccessException, InvocationTargetException {
        if (sideEffect.getParameterTypes()[0] == kotlin.jvm.functions.Function0.class) {
            sideEffect.invoke(null, effect, composer);
        } else {
            sideEffect.invoke(null, composer, effect);
        }
    }
}

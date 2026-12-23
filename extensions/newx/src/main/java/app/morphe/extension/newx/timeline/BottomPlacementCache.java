package app.morphe.extension.newx.timeline;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** Retains a placement wrapper's identity without keeping a dead Compose node or delegate alive. */
final class BottomPlacementCache<K, V> {
    private final ArrayList<Entry<K, V>> entries = new ArrayList<>();

    V get(K delegate) {
        V result = null;
        for (int i = entries.size() - 1; i >= 0; --i) {
            Entry<K, V> entry = entries.get(i);
            K key = entry.delegate.get();
            V wrapper = entry.wrapper.get();
            if (key == null || wrapper == null) entries.remove(i);
            else if (key == delegate) result = wrapper;
        }
        return result;
    }

    void put(K delegate, V wrapper) {
        entries.add(new Entry<>(new WeakReference<>(delegate), new WeakReference<>(wrapper)));
    }

    private record Entry<K, V>(WeakReference<K> delegate, WeakReference<V> wrapper) {}
}

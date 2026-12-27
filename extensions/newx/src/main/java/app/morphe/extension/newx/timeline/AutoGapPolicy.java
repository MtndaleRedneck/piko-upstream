package app.morphe.extension.newx.timeline;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;

/** Pure reservation state; all callers run on the main thread with a monotonic clock. */
final class AutoGapPolicy {
    private static final int RATE = 6;
    private static final long MINUTE_MS = 60_000L;
    private static final int MAX_SEEN = 4096;
    private final ArrayDeque<Long> requests = new ArrayDeque<>();
    private final HashSet<Object> seen = new HashSet<>();
    boolean canMark(Object key) { return seen.size() < MAX_SEEN && !seen.contains(key); }
    void mark(Object key) { seen.add(key); }
    boolean canSend(long time) {
        while (!requests.isEmpty() && time - requests.peekFirst() >= MINUTE_MS) requests.removeFirst();
        return requests.size() < RATE;
    }
    void sent(long time) { requests.addLast(time); }

    private final ArrayList<WeakReference<Object>> manual = new ArrayList<>();
    private boolean tooManyManual;
    void nativeClick(Object event) {
        manual.removeIf(ref -> ref.get() == null);
        if (manual.size() >= 8) tooManyManual = true;
        else manual.add(new WeakReference<>(event));
    }
    void nativeStarted(Object event) {
        manual.removeIf(ref -> { Object seen = ref.get(); return seen == null || seen == event; });
    }
    boolean hasNativeClick() {
        manual.removeIf(ref -> ref.get() == null);
        return tooManyManual || !manual.isEmpty();
    }

    static final class Flight {
        private WeakReference<Object> owner = new WeakReference<>(null);
        private WeakReference<Object> event = new WeakReference<>(null);
        private boolean confirmed;
        Object owner() { return owner.get(); }
        boolean available(boolean nativeBusy) {
            return owner() == null || !nativeBusy && (confirmed || event.get() == null);
        }
        void reserve(Object who, Object ticket) {
            owner = new WeakReference<>(who);
            event = new WeakReference<>(ticket);
            confirmed = false;
        }
        void stockStarted(Object who, Object ticket) {
            if (owner() == who && event.get() == ticket) confirmed = true;
        }
    }
}

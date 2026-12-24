package app.morphe.extension.newx.timeline;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;

import java.util.function.BooleanSupplier;

/** Holds a locally rasterized bottom pose; does not attest renderer or display presentation. */
final class FollowingThumbBottomHold implements FollowingTimelineThumb.BottomHold {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long HOLD_MS = 48, TIMEOUT_MS = 180;
    private static final int MAX_DRAWS = 4;
    private Ticket active;

    static final class HoldWindow {
        static final long WAITING = -1;
        long start = WAITING, firstFrame = WAITING, end = WAITING, latestFrame = WAITING;

        void record(long frame, long now, boolean covered) {
            if (!covered) { start = firstFrame = end = latestFrame = WAITING; return; }
            if (start == WAITING) { start = now; firstFrame = frame; }
            latestFrame = frame;
            end = now;
        }

        boolean ready() { return start != WAITING && latestFrame > firstFrame && end - start >= HOLD_MS; }
        long delayAfter(long now) { return start == WAITING ? 0 : Math.max(0, start + HOLD_MS - now); }
    }

    @Override public boolean start(NativeFollowingScrollbar source, View root, NativeFollowingScrollbar.BottomWitness witness,
                                   BooleanSupplier eligible, Runnable accepted) {
        if (active != null || root == null || !eligible.getAsBoolean()) return false;
        var ticket = new Ticket(source, witness, eligible, accepted);
        active = ticket;
        MAIN.postDelayed(ticket.timeout, TIMEOUT_MS);
        Choreographer.getInstance().postFrameCallbackDelayed(ticket.onFrame, HOLD_MS);
        return true;
    }

    @Override public void noteDraw(NativeFollowingScrollbar source, NativeFollowingScrollbar.BottomWitness witness,
                                   long traversal) {
        Ticket ticket = active;
        if (ticket == null || ticket.source != source) return;
        ticket.window.record(traversal, SystemClock.uptimeMillis(),
                ticket.witness.equals(witness) && ticket.eligible.getAsBoolean());
    }

    @Override public void cancel() { if (active != null) finish(active, false); }

    private void finish(Ticket ticket, boolean accepted) {
        if (active != ticket) return;
        active = null;
        MAIN.removeCallbacks(ticket.timeout);
        Choreographer.getInstance().removeFrameCallback(ticket.onFrame);
        if (accepted && ticket.eligible.getAsBoolean()) ticket.accepted.run();
    }

    private final class Ticket {
        final NativeFollowingScrollbar source;
        final NativeFollowingScrollbar.BottomWitness witness;
        final BooleanSupplier eligible;
        final Runnable accepted;
        final HoldWindow window = new HoldWindow();
        final long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
        final Runnable timeout = () -> finish(this, false);
        final Choreographer.FrameCallback onFrame = this::beginFrame;
        int draws;

        Ticket(NativeFollowingScrollbar source, NativeFollowingScrollbar.BottomWitness witness,
               BooleanSupplier eligible, Runnable accepted) {
            this.source = source;
            this.witness = witness;
            this.eligible = eligible;
            this.accepted = accepted;
        }

        void beginFrame(long ignoredFrameTime) {
            // Traversals supply sequence numbers, not timestamps. Only the
            // monotonic uptime of actual raster observations measures the hold.
            long now = SystemClock.uptimeMillis();
            if (active != this || now >= deadline || !eligible.getAsBoolean()) {
                finish(this, false);
                return;
            }
            // A later animation phase publishes the rebase after two full
            // native raster recordings, not a buffer or presentation receipt.
            if (window.ready()) { finish(this, true); return; }
            long remaining = window.delayAfter(now);
            if (remaining > 0) {
                Choreographer.getInstance().postFrameCallbackDelayed(onFrame, remaining);
                return;
            }
            if (draws >= MAX_DRAWS) { finish(this, false); return; }
            draws++;
            // Keep the same native fade clock. No awakening or extra scroll is sent.
            source.invalidate();
            Choreographer.getInstance().postFrameCallback(onFrame);
        }
    }
}

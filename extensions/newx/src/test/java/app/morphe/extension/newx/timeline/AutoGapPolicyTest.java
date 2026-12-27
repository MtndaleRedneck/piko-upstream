package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class AutoGapPolicyTest {
    @Test public void maxOfSixInAnyRollingMinute() {
        AutoGapPolicy rate = new AutoGapPolicy();
        for (int i = 0; i < 6; i++) {
            assertTrue(rate.canSend(100 + 500L * i));
            rate.sent(100 + 500L * i);
        }
        assertFalse(rate.canSend(60_099));
        assertTrue(rate.canSend(60_100));
        rate.sent(60_100);
        assertFalse(rate.canSend(60_599));
        assertTrue(rate.canSend(60_600));
    }

    @Test public void rememberingAButtonDoesNotExpireWithRateLimit() {
        AutoGapPolicy state = new AutoGapPolicy();
        assertTrue(state.canMark("cursor-A"));
        state.mark("cursor-A");
        state.sent(1);
        assertTrue(state.canSend(300_001));
        assertFalse(state.canMark("cursor-A"));
        assertTrue(state.canMark("cursor-B"));
    }

    @Test public void fullHistoryFailsClosedInsteadOfRetryingOldButtons() {
        AutoGapPolicy state = new AutoGapPolicy();
        for (int i = 0; i < 4096; i++) {
            assertTrue(state.canMark(i));
            state.mark(i);
        }
        assertFalse(state.canMark(4096));
        assertFalse(state.canMark(0));
    }

    @Test public void matchingCursorFromAnotherEventCannotUnlockTheFlight() {
        AutoGapPolicy.Flight one = new AutoGapPolicy.Flight();
        Object owner = new Object(), second = new Object();
        String auto = new String("same cursor"), manual = new String("same cursor");
        assertTrue(one.available(false));
        one.reserve(owner, auto);
        assertFalse(one.available(false));
        one.stockStarted(second, auto);
        one.stockStarted(owner, manual);
        assertFalse(one.available(false));
        one.stockStarted(owner, auto);
        assertFalse(one.available(true));
        assertTrue(one.available(false));
        java.lang.ref.Reference.reachabilityFence(owner);
        java.lang.ref.Reference.reachabilityFence(auto);
    }

    @Test public void anyStillQueuedNativeClickKeepsAutoDispatchBlocked() {
        AutoGapPolicy one = new AutoGapPolicy();
        String first = new String("same cursor"), second = new String("same cursor");
        assertFalse(one.hasNativeClick());
        one.nativeClick(first);
        one.nativeClick(second);
        one.nativeStarted(second);
        assertTrue(one.hasNativeClick());
        one.nativeStarted(first);
        assertFalse(one.hasNativeClick());
    }
}

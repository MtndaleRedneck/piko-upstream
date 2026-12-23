package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class BottomPlacementCacheTest {
    @Test public void remembersTwoLiveStockCallbacksInOneMode() {
        var cache = new BottomPlacementCache<Object, Object>();
        var regular = new Object();
        var other = new Object();
        var regularWrapper = new Object();
        var otherWrapper = new Object();
        assertNull(cache.get(regular));
        cache.put(regular, regularWrapper);
        cache.put(other, otherWrapper);
        assertSame(regularWrapper, cache.get(regular));
        assertSame(otherWrapper, cache.get(other));
        assertSame(regularWrapper, cache.get(regular));
    }

    @Test public void delegatesWithEqualValuesAreNotInterchanged() {
        var cache = new BottomPlacementCache<String, Object>();
        var first = new String("stock callback");
        var equalButDifferent = new String("stock callback");
        var firstWrapper = new Object();
        var secondWrapper = new Object();
        cache.put(first, firstWrapper);
        assertNull(cache.get(equalButDifferent));
        cache.put(equalButDifferent, secondWrapper);
        assertSame(firstWrapper, cache.get(first));
        assertSame(secondWrapper, cache.get(equalButDifferent));
    }
}

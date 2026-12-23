package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PostBottomBarPolicyTest {
    @Test public void reverseHidesInsidePostInBothModes() {
        assertTrue(PostBottomBarPolicy.hide(false, true, true, false, false));
        assertTrue(PostBottomBarPolicy.hide(false, true, true, true, false));
        assertFalse(PostBottomBarPolicy.hide(false, false, true, true, true));
    }

    @Test public void independentOptionIsGlassOnlyAndDoesNotUnhideStock() {
        assertTrue(PostBottomBarPolicy.hide(false, true, false, true, true));
        assertFalse(PostBottomBarPolicy.hide(false, true, false, false, true));
        assertFalse(PostBottomBarPolicy.hide(false, true, false, true, false));
        assertTrue(PostBottomBarPolicy.hide(true, false, false, false, false));
    }
}

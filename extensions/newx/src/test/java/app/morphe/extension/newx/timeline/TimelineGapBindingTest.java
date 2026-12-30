package app.morphe.extension.newx.timeline;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public final class TimelineGapBindingTest {
    static final class Loader {}

    static final class HomeWrapper {
        final Loader a;
        final int unrelated = 1;
        HomeWrapper(Loader a) { this.a = a; }
    }

    static final class TwoLoaders {
        final Loader a = new Loader(), b = new Loader();
    }

    private static final String NAME = Loader.class.getName();

    @Test public void directLoaderIsKept() throws Exception {
        Loader loader = new Loader();
        assertSame(loader, TimelineGapBridge.loaderRepo(loader, NAME));
    }

    @Test public void homeWrapperResolvesToItsLoader() throws Exception {
        Loader loader = new Loader();
        assertSame(loader, TimelineGapBridge.loaderRepo(new HomeWrapper(loader), NAME));
    }

    @Test public void unknownOrAmbiguousHolderIsRejected() throws Exception {
        assertNull(TimelineGapBridge.loaderRepo(new Object(), NAME));
        assertNull(TimelineGapBridge.loaderRepo(new TwoLoaders(), NAME));
        assertNull(TimelineGapBridge.loaderRepo(null, NAME));
    }

    @Test public void conversationPostsCountAsPosts() {
        assertTrue(TimelineGapBridge.postId("tweet-12"));
        assertTrue(TimelineGapBridge.postId("home-conversation-9-tweet-12"));
        assertFalse(TimelineGapBridge.postId("cursor-bottom-12"));
        assertFalse(TimelineGapBridge.postId(null));
    }
}

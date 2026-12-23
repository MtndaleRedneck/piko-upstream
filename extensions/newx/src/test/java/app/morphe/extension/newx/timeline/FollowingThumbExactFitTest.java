package app.morphe.extension.newx.timeline;

import java.util.ArrayList;
import org.junit.Test;

import static org.junit.Assert.*;

/** Exact-fit history is independent of presentation, which still has no thumb at a fit. */
public final class FollowingThumbExactFitTest {
    private static FollowingThumbMotion.Sample sample(int count, int y) {
        var rows = new ArrayList<FollowingThumbMotion.Row>();
        for (int i=0; i<count; i++) if (200*i-y < 1000 && 200*(i+1)-y > 0)
            rows.add(new FollowingThumbMotion.Row("row-"+i,i,200*i-y,200));
        return new FollowingThumbMotion.Sample(rows,count,0,1000,0,y/200d);
    }

    @Test public void exactFitRejectsOverflowPaddingOffscreenRowsAndAnOpenForwardEdge() {
        assertTrue(TimelineThumbGeometry.isExactFit(5,0,4,0,1000,0,1000,false));
        assertTrue(TimelineThumbGeometry.isExactFit(4,0,3,0,800,0,1000,false));
        assertFalse(TimelineThumbGeometry.isExactFit(5,0,4,0,1001,0,1000,false));
        assertFalse(TimelineThumbGeometry.isExactFit(5,0,4,-1,999,0,1000,false));
        assertFalse(TimelineThumbGeometry.isExactFit(5,0,4,0,1000,0,1000,true));
        assertFalse(TimelineThumbGeometry.isExactFit(6,0,4,0,1000,0,1000,false));
        assertNull(TimelineThumbGeometry.recyclerMetrics(5,0,4,0,1000,0,1000));
    }

    @Test public void firstSingleConsumedPacketAfterFitWakesWithOrWithoutEarlierCountOnlyMeasure() {
        for (boolean split : new boolean[]{false,true}) {
            var motion = new FollowingThumbMotion();
            var fitPass = new Object();
            assertFalse(motion.read(fitPass,sample(5,0),0).wake());
            assertFalse(motion.read(fitPass,sample(5,0),0).wake());
            if (split) assertFalse(motion.read(new Object(),sample(6,0),0).wake());
            var consumedPass = new Object();
            var packet = motion.read(consumedPass,sample(6,50),-50);
            assertTrue(packet.wake());
            assertTrue(packet.continuous());
            assertEquals(50,packet.pixels(),0);
            assertFalse(motion.read(consumedPass,sample(6,50),-50).wake());
        }
    }
}

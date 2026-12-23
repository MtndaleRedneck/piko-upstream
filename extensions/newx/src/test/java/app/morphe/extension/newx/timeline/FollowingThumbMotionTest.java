package app.morphe.extension.newx.timeline;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;

public final class FollowingThumbMotionTest {
    private static FollowingThumbMotion.Row row(String key, int index, int start, int size) {
        return new FollowingThumbMotion.Row(key, index, start, size);
    }
    private static FollowingThumbMotion.Sample sample(int count, int viewport, int first, FollowingThumbMotion.Row... rows) {
        return new FollowingThumbMotion.Sample(List.of(rows), count, 0, viewport, first, first);
    }
    @Test public void appliesNativeDeltaOnceEvenWithCountGrowthAndOverlappingShift() {
        var motion = new FollowingThumbMotion();
        var a = sample(60,1000,10,row("a",10,0,200),row("b",11,200,200));
        var b = sample(240,1000,10,row("a",10,-27,200),row("b",11,173,200));
        var oldPass = new Object();
        var newPass = new Object();
        assertFalse(motion.read(oldPass,a,0).continuous());
        assertEquals(27, motion.read(newPass,b,-27).pixels(), 0);
        assertEquals(0, motion.read(newPass,b,-27).pixels(), 0);
        assertEquals(0, motion.read(new Object(),b,0).pixels(), 0);
    }
    @Test public void refusesReflowReindexResizeMissingOrDuplicateKeysAndUnwitnessedDisjoint() {
        var a = sample(60,1000,10,row("a",10,0,200),row("b",11,200,200));
        assertFalse(FollowingThumbMotion.compare(a,sample(60,1000,10,row("a",10,-22,205),row("b",11,178,200)),-22).continuous());
        assertFalse(FollowingThumbMotion.compare(a,sample(61,1000,11,row("a",11,0,200),row("b",12,200,200)),0).continuous());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,999,10,row("a",10,0,200),row("b",11,200,200)),0).continuous());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,1000,10,row(null,10,0,200)),0).continuous());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,1000,11,row("b",11,0,200),row("b",12,200,200)),0).continuous());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,1000,31,row("c",31,0,200)),0).continuous());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,1000,10,row("a",10,-22,200),row("b",11,155,200)),-22).continuous());
    }
    @Test public void acceptsDisjointFlingOnlyWithAnIndependentSameDirectionLargeConsumption() {
        var a = sample(60,1000,10,row("a",10,0,200),row("b",11,200,200));
        var b = sample(60,1000,30,row("c",30,0,200),row("d",31,200,200));
        assertEquals(4000, FollowingThumbMotion.compare(a,b,-4000).pixels(), 0);
        assertEquals(-4000, FollowingThumbMotion.compare(b,a,4000).pixels(), 0);
        assertFalse(FollowingThumbMotion.compare(a,b,4000).continuous());
        assertFalse(FollowingThumbMotion.compare(a,b,-100).continuous());
        var grew = sample(240,1000,30,row("c",30,0,200),row("d",31,200,200));
        assertTrue(FollowingThumbMotion.compare(a,grew,-4000).continuous());
        var uncertain = FollowingThumbMotion.compare(a,grew,-1300);
        assertFalse(uncertain.continuous());
        assertTrue(uncertain.wake());
        assertEquals(0, uncertain.pixels(), 0);
    }
    @Test public void sameDirectionButWrongMagnitudeMayWakeWithoutInventingMovement() {
        var a = sample(60,1000,10,row("a",10,0,200),row("b",11,200,200));
        var b = sample(240,1000,10,row("a",10,-27,200),row("b",11,173,200));
        var shortNativeStep = FollowingThumbMotion.compare(a,b,-4);
        assertFalse(shortNativeStep.continuous());
        assertEquals(0, shortNativeStep.pixels(), 0);
        assertTrue(shortNativeStep.wake());
        var near = FollowingThumbMotion.compare(a,b,-26.5f);
        assertTrue(near.continuous());
        assertEquals(27, near.pixels(), 0);
    }

    @Test public void stationaryTailWitnessDoesNotClaimContinuityOrWake() {
        var a = sample(60,1000,58,row("a",58,600,200),row("b",59,800,200));
        var b = sample(60,1000,58,row("a",58,595,205),row("b",59,800,200));
        var still = FollowingThumbMotion.compare(a,b,0);
        assertTrue(still.stationarySameTail());
        assertFalse(still.continuous());
        assertFalse(still.wake());
        assertEquals(0,still.pixels(),0);
        assertFalse(FollowingThumbMotion.compare(a,b,-1).stationarySameTail());
        assertFalse(FollowingThumbMotion.compare(a,b,Float.NaN).stationarySameTail());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,1000,58,row("a",58,595,205),row("c",59,800,200)),0).stationarySameTail());
        assertFalse(FollowingThumbMotion.compare(a,sample(60,999,58,row("a",58,595,205),row("b",59,800,200)),0).stationarySameTail());
    }

    @Test public void overCapPrefixNeverAcceptsUnexaminedAnchors() {
        var rows=new FollowingThumbMotion.Row[FollowingThumbMotion.LIMIT+1];
        for (int i=0;i<rows.length;i++) rows[i]=row("row-"+i,i,30*i,30);
        var a=sample(60,1000,0,rows);
        assertFalse(FollowingThumbMotion.compare(a,a,0).continuous());
    }

}

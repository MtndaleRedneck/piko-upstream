package app.morphe.extension.newx.timeline;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class ReverseBarAutoHideTest {
    @Test public void offPreservesEveryBitInTheAccumulatorInput() {
        for (float input : new float[] {-80f, -0.01f, -0f, 0f, 0.01f, 80f,
                Float.intBitsToFloat(0x7fc01234), Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY}) {
            assertEquals(Float.floatToRawIntBits(input),
                    Float.floatToRawIntBits(ReverseBarAutoHide.applyDirection(input, false)));
        }
    }

    @Test public void reversedChromeIgnoresTheTopBarFraction() {
        Float fraction = 0.25f;
        assertSame(fraction, ReverseBarAutoHide.chooseFraction(fraction, false));
        assertNull(ReverseBarAutoHide.chooseFraction(fraction, true));
        assertNull(ReverseBarAutoHide.chooseFraction(null, false));
    }

    @Test public void onPreservesMagnitudeAndOnlyReversesFiniteNonzeroMotion() {
        for (float input : new float[] {-80f, -0.01f, -Float.MIN_VALUE, Float.MIN_VALUE, 0.01f, 80f}) {
            assertEquals(-input, ReverseBarAutoHide.applyDirection(input, true), 0f);
        }
        for (float input : new float[] {-0f, 0f, Float.intBitsToFloat(0x7fc01234),
                Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY}) {
            assertEquals(Float.floatToRawIntBits(input),
                    Float.floatToRawIntBits(ReverseBarAutoHide.applyDirection(input, true)));
        }
    }
}

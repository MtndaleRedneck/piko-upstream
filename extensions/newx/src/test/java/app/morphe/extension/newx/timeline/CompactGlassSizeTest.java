package app.morphe.extension.newx.timeline;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CompactGlassSizeTest {
    @Test public void pillShrinksAndKeepsItsFourDpInset() {
        assertEquals(44f, CompactGlassSize.compact(62f), .001f);
        assertEquals(36f, CompactGlassSize.compact(54f), .001f);
        assertEquals(48f * 44f / 62f, CompactGlassSize.compact(48f), .001f);
    }
}

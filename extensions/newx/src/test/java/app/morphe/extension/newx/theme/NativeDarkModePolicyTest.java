package app.morphe.extension.newx.theme;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeDarkModePolicyTest {
    @Test public void autoChoosesExactlyOneFromEachGroup() {
        for (String light : new String[]{"default", "material"}) {
            for (String dark : new String[]{"amoled_black", "dim", "charcoal_darker", "material"}) {
                int lightSelected = 0, darkSelected = 0;
                for (int row = 0; row <= 5; row++) {
                    boolean selected = NativeDarkModePolicy.selected("contrast", dark, light, true, "AUTO", row);
                    assertEquals((row <= 1 ? light : dark).equals(NativeDarkModePolicy.choice(row)), selected);
                    if (selected && row <= 1) lightSelected++;
                    if (selected && row > 1) darkSelected++;
                }
                assertEquals(1, lightSelected);
                assertEquals(1, darkSelected);
            }
        }
    }

    @Test public void manualChoosesOneFromTheCurrentGroup() {
        for (String nativeMode : new String[]{"OFF", "ON"}) {
            for (int row = 0; row <= 5; row++) {
                assertEquals(row == ("OFF".equals(nativeMode) ? 1 : 4),
                        NativeDarkModePolicy.selected("contrast", "charcoal_darker", "material", true, nativeMode, row));
            }
        }
    }

    @Test public void version55MaterialMigratesBothBackgroundsAndAccents() {
        for (String base : new String[]{"default", "material", "contrast", "dim"}) {
            assertEquals("material", NativeDarkModePolicy.lightStyle(base, "material", "inherit"));
            assertEquals("material", NativeDarkModePolicy.darkStyle(base, "material"));
            assertTrue(NativeDarkModePolicy.accents(base, "material", "inherit"));
        }
    }

    @Test public void version55HighContrastMigratesWhiteBlackAndAccents() {
        assertEquals("default", NativeDarkModePolicy.lightStyle("material", "contrast", "inherit"));
        assertEquals("amoled_black", NativeDarkModePolicy.darkStyle("material", "contrast"));
        assertTrue(NativeDarkModePolicy.accents("material", "contrast", "inherit"));
    }

    @Test public void accentSwitchIgnoresBackgroundChoicesAndMode() {
        for (String style : new String[]{"none", "stock", "inherit", "dim", "amoled_black", "charcoal_darker", "material", "contrast"}) {
            assertTrue(NativeDarkModePolicy.accents("default", style, "on"));
            assertFalse(NativeDarkModePolicy.accents("material", style, "off"));
        }
        assertEquals("OFF", NativeDarkModePolicy.manualMode(true));
        assertEquals("ON", NativeDarkModePolicy.manualMode(false));
    }

    @Test public void unavailableWallpaperOptionsShowPlainFallbacks() {
        assertTrue(NativeDarkModePolicy.selected("material", "material", "material", false, "AUTO", 0));
        assertTrue(NativeDarkModePolicy.selected("material", "material", "material", false, "AUTO", 2));
        assertFalse(NativeDarkModePolicy.selected("material", "material", "material", false, "AUTO", 1));
        assertFalse(NativeDarkModePolicy.selected("material", "material", "material", false, "AUTO", 5));
    }
}

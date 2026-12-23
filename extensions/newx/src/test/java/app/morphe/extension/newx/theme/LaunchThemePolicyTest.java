package app.morphe.extension.newx.theme;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class LaunchThemePolicyTest {
    @Test public void recordedDarkSplashFillsKeepWhiteLogo() {
        for (int fill : new int[]{0xff000000, 0xff15202b, 0xff171719}) {
            assertEquals(0xffffffff, LaunchThemePolicy.revealForeground(fill, 0xffffffff));
        }
    }

    @Test public void lightAndDynamicSplashFillsUseContrast() {
        assertEquals(0xff000000, LaunchThemePolicy.revealForeground(0xffffffff, 0xffffffff));
        assertEquals(0xff000000, LaunchThemePolicy.revealForeground(0xfffaf4ff, 0xffffffff));
        assertEquals(0xffffffff, LaunchThemePolicy.revealForeground(0xff211728, 0xff000000));
        assertEquals(0xff000000, LaunchThemePolicy.revealForeground(0xff767676, 0xffffffff));
        assertEquals(0xffffffff, LaunchThemePolicy.revealForeground(0xff757575, 0xff000000));
    }

    @Test public void absentOrNonOpaqueFillKeepsNativeForegroundExactly() {
        int nativeForeground = 0xffabcdef;
        assertEquals(nativeForeground, LaunchThemePolicy.revealForeground(0, nativeForeground));
        assertEquals(nativeForeground, LaunchThemePolicy.revealForeground(0x80ffffff, nativeForeground));
    }
}

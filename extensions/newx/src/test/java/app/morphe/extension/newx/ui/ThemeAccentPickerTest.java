package app.morphe.extension.newx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.ViewGroup;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

import java.util.Map;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.crimera.settings.SettingsUi;
import app.morphe.extension.crimera.theme.PikoTheme;
import app.morphe.extension.crimera.ui.ButtonView;
import app.morphe.extension.newx.settings.NewXSettingsHost;
import app.morphe.extension.newx.theme.CharcoalThemeChooser;
import app.morphe.extension.newx.theme.DynamicColorPalette;
import app.morphe.extension.newx.theme.TwitterTheme;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, qualifiers = "mdpi",
        shadows = ThemeAccentPickerTest.ShadowAppRestart.class,
        instrumentedPackages = "app.morphe.extension.shared")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public final class ThemeAccentPickerTest {
    private static final int STOCK_BLUE = 0xFF1D9BF0;
    private static final int CLASSIC_DIM = 0xFF15202B;
    private static final int DARK_PRIMARY = 0xFFD3BBFF;
    private static final int LIGHT_PRIMARY = 0xFF64468A;

    @Test
    public void classicDimWithAccentsOnRendersTheSharedExperimentalSwitchWithDynamicColor() {
        Context context = configure("dim", "default", "on", true, "blue");
        assertEquals(CLASSIC_DIM, PikoTheme.surface(context));
        assertEquals(DARK_PRIMARY, PikoTheme.primaryAccent(context));
        assertEquals(DARK_PRIMARY, Theme.snapshot().primaryAccent(context));
        assertEquals(0xFF361E57, Theme.onPrimaryAccent(context));
        assertEquals(0xFF4C346F, Theme.primaryContainer(context));
        assertEquals(0xFFEEDDFF, Theme.onPrimaryContainer(context));
        assertEquals(DARK_PRIMARY, trackPixel(context, true, true));
        assertEquals(0xFFD3BBFF00000000L, DynamicColorPalette.xdsIndicatorAccent(false, 0xFF1D9BF000000000L));
        assertEquals(0xFF64468A00000000L, DynamicColorPalette.xdsIndicatorAccent(true, 0xFF1D9BF000000000L));
        assertEquals(0xFFF4212E00000000L, DynamicColorPalette.xdsIndicatorAccent(false, 0xFFF4212E00000000L));
        assertEquals(0x80D3BBFF00000000L, DynamicColorPalette.uiStockBlueAccent(0x801D9BF000000000L));
        assertEquals(0xFFF4212E00000000L, DynamicColorPalette.uiStockBlueAccent(0xFFF4212E00000000L));
        assertNotEquals(DARK_PRIMARY, trackPixel(context, false, true));
        assertNotEquals(DARK_PRIMARY, trackPixel(context, true, false));
    }

    @Test
    // Use a separate Android sandbox for the cold-start OFF snapshot.
    @Config(sdk = 33)
    public void classicDimWithAccentsOffKeepsStockBlueAndTheSameSurface() {
        Context context = configure("dim", "material", "off", true, "blue");
        assertEquals(CLASSIC_DIM, PikoTheme.surface(context));
        assertEquals(STOCK_BLUE, trackPixel(context, true, true));
        assertEquals(STOCK_BLUE, Theme.snapshot().primaryAccent(context));
        assertEquals(0xFF1D9BF000000000L, DynamicColorPalette.xdsPairedFill(false, 0xFF1D9BF000000000L, 0xFFFFFFFF00000000L));
        assertEquals(0xFF1D9BF000000000L, DynamicColorPalette.xdsIndicatorAccent(false, 0xFF1D9BF000000000L));
    }

    @Test
    public void nativeTooltipRetainsWhiteLabelAndClassicDimBoundaryContrast() {
        int[][] wallpapers = {
                {DARK_PRIMARY, 0xFF361E57, LIGHT_PRIMARY}, // lavender
                {0xFFB4CDB9, 0xFF203529, 0xFF3D644A}, // green
                {0xFFD2C4AC, 0xFF352F22, 0xFF685C46}, // neutral warm
        };
        for (int[] wallpaper : wallpapers) {
            Context context = configure("dim", "default", "on", true, "blue", wallpaper);
            long stock = 0xFF1D9BF000000000L;
            int tooltipDark = (int) (DynamicColorPalette.xdsPairedFill(false, stock, 0xFFFFFFFF00000000L) >>> 32);
            int tooltipLight = (int) (DynamicColorPalette.xdsPairedFill(true, stock, 0xFFFFFFFF00000000L) >>> 32);
            assertEquals(wallpaper[2], tooltipLight);
            assertNotEquals(STOCK_BLUE, tooltipDark);
            assertTrue(contrast(0xFFFFFFFF, tooltipDark) >= 4.5f);
            assertTrue(contrast(0xFFFFFFFF, tooltipLight) >= 4.5f);
            assertTrue(contrast(tooltipDark, CLASSIC_DIM) >= 3f);
            assertTrue(contrast(tooltipDark, 0xFF182430) >= 3f);
            assertEquals(stock, DynamicColorPalette.xdsPairedFill(false, stock, 0xFF15202B00000000L));
            assertEquals(0x801D9BF000000000L, DynamicColorPalette.xdsPairedFill(false, 0x801D9BF000000000L, 0xFFFFFFFF00000000L));
            assertEquals(0xFFF4212E00000000L, DynamicColorPalette.xdsPairedFill(false, 0xFFF4212E00000000L, 0xFFFFFFFF00000000L));

            Context preview = Theme.accentPreviewContext(context, true);
            assertRestartButtons(preview, wallpaper[0], wallpaper[1]);
            assertTrue(contrast(wallpaper[0], 0xFF182430) >= 4.5f);
            assertTrue(contrast(wallpaper[0], wallpaper[1]) >= 4.5f);
        }
    }

    @Test
    public void tooltipLiftsAnUnusuallyDarkWallpaperToneWithoutLosingWhiteForegroundContrast() {
        configure("dim", "default", "on", true, "blue", new int[]{0xFF142B1D, 0xFFFAFFF9, LIGHT_PRIMARY});
        int fill = (int) (DynamicColorPalette.xdsPairedFill(false,
                0xFF1D9BF000000000L, 0xFFFFFFFF00000000L) >>> 32);
        assertTrue(contrast(0xFFFFFFFF, fill) >= 4.5f);
        assertTrue(contrast(fill, 0xFF182430) >= 3f);
    }

    @Test
    public void composerProgressKeepsAnUnusuallyDarkAccentVisibleOnTransparentDimTrack() {
        configure("dim", "default", "on", true, "blue", new int[]{0xFF142B1D, 0xFFFAFFF9, LIGHT_PRIMARY});
        final long stock = 0xFF1D9BF000000000L;
        int foreground = (int) (DynamicColorPalette.xdsIndicatorAccent(false, stock) >>> 32);
        assertTrue(contrast(0xFF142B1D, CLASSIC_DIM) < 3f);
        assertTrue(contrast(foreground, CLASSIC_DIM) >= 3f);
        assertTrue(contrast(foreground, 0xFF182430) >= 3f);
        assertNotEquals(STOCK_BLUE, foreground);
        assertEquals(0x801D9BF000000000L, DynamicColorPalette.xdsIndicatorAccent(false, 0x801D9BF000000000L));
        assertEquals(0xFF64468A00000000L, DynamicColorPalette.xdsIndicatorAccent(true, stock));
    }

    @Test
    public void missingEitherAccentResourceMakesBothRestartRolesFallBackTogether() {
        for (int[] incomplete : new int[][]{{DARK_PRIMARY, 0, LIGHT_PRIMARY}, {0, 0xFF361E57, LIGHT_PRIMARY}}) {
            Context context = configure("dim", "default", "on", true, "blue", incomplete);
            for (Context buttonContext : new Context[]{context, Theme.accentPreviewContext(context, true)}) {
                assertRestartButtons(buttonContext, STOCK_BLUE, 0xFFFFFFFF);
            }
        }
    }

    @Test
    public void chooserCanCancelPendingOffAndSharedSettingsStillUsesAppliedOn() throws Exception {
        verifyRestartActions("on", "off", STOCK_BLUE, 0xFFFFFFFF, DARK_PRIMARY, 0xFF361E57);
    }

    @Test
    @Config(sdk = 33)
    public void chooserCanCancelPendingOnAndSharedSettingsStillUsesAppliedOff() throws Exception {
        verifyRestartActions("off", "on", DARK_PRIMARY, 0xFF361E57, STOCK_BLUE, 0xFFFFFFFF);
    }

    private static void verifyRestartActions(String applied, String pending, int previewFill, int previewLabel,
                                             int appliedFill, int appliedLabel) throws Exception {
        Context fixture = configure("dim", "default", applied, true, "blue");
        NewXSettingsHost.install();
        Map<String, StringRef> strings = ReflectionHelpers.getStaticField(StringRef.class, "strings");
        for (var entry : Map.of("restart_title", "Restart X?", "restart_summary", "Restart the app now to apply this change.",
                "settings_cancel", "Cancel", "cancel", "Cancel", "restart_now", "Restart now").entrySet()) {
            strings.put("piko_newx_" + entry.getKey(), StringRef.constant(entry.getValue()));
        }
        try (var controller = Robolectric.buildActivity(PaletteActivity.class).setup()) {
            PaletteActivity activity = controller.get();
            activity.palette = fixture.getResources();
            assertEquals(appliedFill, PikoTheme.primaryAccent(activity)); // lock the applied picker snapshot
            StringSetting pendingSetting = (StringSetting) SettingsRegistry.settingOrNull("newx.theme.native_accent_picker");
            pendingSetting.save(pending);
            Runnable chooser = () -> ReflectionHelpers.callStaticMethod(CharcoalThemeChooser.class, "promptForRestart",
                    ReflectionHelpers.ClassParameter.from(Activity.class, activity));
            Class<?> renderer = Class.forName("app.morphe.extension.crimera.settings.SettingsRenderer");
            Setting<String> rebootSetting = new Setting<String>("fixture.requires_restart", "value", true) {};
            Runnable shared = () -> ReflectionHelpers.callStaticMethod(renderer, "promptForRestart",
                    ReflectionHelpers.ClassParameter.from(Activity.class, activity),
                    ReflectionHelpers.ClassParameter.from(Setting.class, rebootSetting));
            pressBothRestartActions(chooser, previewFill, previewLabel, activity);
            assertEquals(pending, pendingSetting.get());
            assertEquals(appliedFill, PikoTheme.primaryAccent(activity));
            pressBothRestartActions(shared, appliedFill, appliedLabel, activity);
        }
    }

    private static void pressBothRestartActions(Runnable show, int fill, int label, Activity activity) {
        ShadowAppRestart.calledWith = null;
        show.run();
        Dialog shown = ShadowDialog.getLatestDialog();
        ButtonView cancel = findButton((ViewGroup) shown.getWindow().getDecorView(), "Cancel");
        ButtonView restart = findButton((ViewGroup) shown.getWindow().getDecorView(), "Restart now");
        assertNotNull(cancel);
        assertNotNull(restart);
        assertEquals(fill, cancel.getCurrentTextColor());
        assertEquals(label, restart.getCurrentTextColor());
        RippleDrawable background = (RippleDrawable) restart.getBackground();
        assertEquals(fill, ((GradientDrawable) background.getDrawable(0)).getColor().getDefaultColor());
        assertTrue(cancel.performClick());
        assertFalse(shown.isShowing());
        assertNull(ShadowAppRestart.calledWith);

        show.run();
        shown = ShadowDialog.getLatestDialog();
        restart = findButton((ViewGroup) shown.getWindow().getDecorView(), "Restart now");
        assertNotNull(restart);
        assertTrue(restart.performClick());
        assertFalse(shown.isShowing());
        assertEquals(activity, ShadowAppRestart.calledWith);
    }

    private static ButtonView findButton(ViewGroup group, String text) {
        for (int i = 0; i < group.getChildCount(); i++) {
            var child = group.getChildAt(i);
            if (child instanceof ButtonView button && text.contentEquals(button.getText())) return button;
            if (child instanceof ViewGroup nested) {
                ButtonView match = findButton(nested, text);
                if (match != null) return match;
            }
        }
        return null;
    }

    public static class PaletteActivity extends Activity {
        Resources palette;
        @Override public Resources getResources() { return palette == null ? super.getResources() : palette; }
    }

    @Implements(value = Utils.class, isInAndroidSdk = false)
    public static class ShadowAppRestart {
        static Context calledWith;
        @Implementation protected static void restartApp(Context activity) { calledWith = activity; }
    }

    private static float contrast(int a, int b) {
        float aLuminance = Color.luminance(a);
        float bLuminance = Color.luminance(b);
        return (Math.max(aLuminance, bLuminance) + 0.05f) / (Math.min(aLuminance, bLuminance) + 0.05f);
    }

    @Test
    public void ordinaryLightWithAccentsOnUsesLightAccentsWithoutTintingTheSurface() {
        Context context = configure("dim", "default", "on", false, "blue");
        assertEquals(0xFFFFFFFF, PikoTheme.surface(context));
        assertEquals(LIGHT_PRIMARY, trackPixel(context, true, true));
    }

    @Test
    // Use a separate Android sandbox for the cold-start OFF snapshot.
    @Config(sdk = 33)
    public void materialLightBackgroundDoesNotReenableExplicitlyDisabledAccents() {
        Context context = configure("dim", "material", "off", false, "blue");
        assertEquals(0xFFFDF7FF, PikoTheme.surface(context));
        assertEquals(STOCK_BLUE, trackPixel(context, true, true));
    }

    @Test
    public void thePickerReplacesTheStockBlueRoleNotAnotherExplicitXAccent() {
        Context context = configure("dim", "default", "on", true, "orange");
        assertEquals(TwitterTheme.Accent.ORANGE.primaryColor(), trackPixel(context, true, true));
    }

    @Test
    // Use a separate Android sandbox for the cold-start OFF snapshot.
    @Config(sdk = 33)
    public void restartButtonsPreviewPendingOnWhileRunningClassicDimStillUsesStockBlue() {
        Context context = configure("dim", "material", "off", true, "blue");
        Context preview = Theme.accentPreviewContext(context, true);
        assertRestartButtons(preview, DARK_PRIMARY, 0xFF361E57);
        assertEquals(CLASSIC_DIM, PikoTheme.surface(preview));
        assertEquals(STOCK_BLUE, PikoTheme.primaryAccent(context));
    }

    @Test
    public void restartButtonsPreviewPendingOffWithoutChangingTheRunningAccent() {
        Context context = configure("dim", "default", "on", true, "blue");
        assertRestartButtons(Theme.accentPreviewContext(context, false), STOCK_BLUE, 0xFFFFFFFF);
        assertEquals(DARK_PRIMARY, PikoTheme.primaryAccent(context));
    }

    private static void assertRestartButtons(Context context, int accent, int onAccent) {
        ButtonView cancel = new ButtonView(context, ButtonView.ButtonStyle.TEXT, "Cancel");
        ButtonView restart = new ButtonView(context, ButtonView.ButtonStyle.FILLED, "Restart now");
        assertEquals(accent, cancel.getCurrentTextColor());
        assertEquals(onAccent, restart.getCurrentTextColor());
        RippleDrawable background = (RippleDrawable) restart.getBackground();
        assertEquals(accent, ((GradientDrawable) background.getDrawable(0)).getColor().getDefaultColor());
    }

    private static Context configure(String dark, String light, String accentPicker, boolean darkMode, String xAccent) {
        return configure(dark, light, accentPicker, darkMode, xAccent, new int[]{DARK_PRIMARY, 0xFF361E57, LIGHT_PRIMARY});
    }

    private static Context configure(String dark, String light, String accentPicker, boolean darkMode, String xAccent,
                                     int[] wallpaper) {
        Context app = RuntimeEnvironment.getApplication();

        app.getSharedPreferences(app.getPackageName() + "_preferences", Context.MODE_PRIVATE).edit()
                .putString("dark_mode_state", darkMode ? "1" : "0")
                .putString("xlite_accent_color", xAccent).commit();
        // Reproduce the registered setting values without depending on strings injected into the host APK.
        Map<String, Setting<?>> settings = ReflectionHelpers.getStaticField(SettingsRegistry.class, "SETTINGS");
        settings.clear();
        for (var entry : Map.of("dark", dark, "light", light, "accent", accentPicker).entrySet()) {
            String key = "newx.theme.native_" + entry.getKey() + "_picker";
            settings.put(key, new StringSetting(key, entry.getValue()));
        }
        ReflectionHelpers.setStaticField(SettingsRegistry.class, "frozen", true);
        DynamicColorPalette.registerCharcoalStyles();
        PikoTheme.install(new NewXSettingsTheme());
        Resources base = app.getResources();
        Resources palette = new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            private final String[] fixtureRoles = {"dark_primary", "dark_on_primary", "dark_primary_container",
                    "dark_on_primary_container", "light_primary", "light_surface", "light_on_primary"};
            private final int[] fixtureColors = {wallpaper[0], wallpaper[1], 0xFF4C346F, 0xFFEEDDFF,
                    wallpaper[2], 0xFFFDF7FF, 0xFFFFFFFF};

            @Override public int getIdentifier(String name, String type, String pkg) {
                for (int i = 0; i < fixtureRoles.length; i++) {
                    if (name.equals("m3_sys_color_dynamic_" + fixtureRoles[i])) {
                        return fixtureColors[i] != 0 ? 0x7F060000 + i : 0;
                    }
                }
                return base.getIdentifier(name, type, pkg);
            }

            @Override public int getColor(int id, Resources.Theme theme) {
                int index = id - 0x7F060000;
                return index >= 0 && index < fixtureColors.length ? fixtureColors[index] : base.getColor(id, theme);
            }
        };
        Context context = new ContextWrapper(app) {
            @Override public Resources getResources() { return palette; }
        };
        // The test source set uses in-memory Morphe Setting stand-ins. Do not initialize global
        // BaseSettings through Utils.setContext; the palette only needs the context it would store.
        ReflectionHelpers.setStaticField(Utils.class, "context", context);
        return context;
    }

    private static int trackPixel(Context context, boolean checked, boolean enabled) {
        SettingsUi.SwitchControl control = new SettingsUi.SwitchControl(context);
        control.setChecked(checked, false);
        control.setEnabled(enabled);
        control.layout(0, 0, 52, 32);
        Bitmap bitmap = Bitmap.createBitmap(52, 32, Bitmap.Config.ARGB_8888);
        control.draw(new Canvas(bitmap));
        return bitmap.getPixel(16, 16);
    }
}

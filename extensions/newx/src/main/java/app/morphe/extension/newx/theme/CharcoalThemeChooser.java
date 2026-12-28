package app.morphe.extension.newx.theme;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

import app.morphe.extension.crimera.settings.SettingsNode;
import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.crimera.ui.ButtonView;
import app.morphe.extension.crimera.ui.DialogView;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.newx.ui.Theme;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;

/** Adds selections to the stock Dark mode sheet, without writing stock theme preferences directly. */
public final class CharcoalThemeChooser {
    private static final String THEME = "newx.theme.dark_style";
    private static final String OVERRIDE = "newx.theme.native_dark_picker";
    private static final String LIGHT = "newx.theme.native_light_picker";
    private static final String ACCENTS = "newx.theme.native_accent_picker";
    private static final String[] TITLES = {
            "piko_newx_dark_mode_light", "piko_newx_theme_material_light",
            "piko_newx_dark_theme_amoled", "piko_newx_dark_theme_dim",
            "piko_newx_dark_theme_charcoal", "piko_newx_theme_material_dark"
    };
    private static volatile RevisionState revisionState;
    private static volatile WeakReference<Object> scheduleFlow = new WeakReference<>(null);

    private CharcoalThemeChooser() {}

    /** Compose state factory class and method, replaced by the patch where X renamed them. */
    private static String hostNames() {
        return "androidx.compose.runtime.i|y";
    }

    private static final int ROW_DARK = 0;
    private static final int ROW_LIGHT = 1;

    public static String rowTitle(int which) {
        return StringRef.str(which == ROW_DARK ? "piko_newx_picker_background_title"
                : which == ROW_LIGHT ? "piko_newx_light_background_title" : "piko_newx_accent_choice_title");
    }

    private static int[] choiceRows(int which) {
        if (which == ROW_LIGHT) return DynamicColorPalette.isSupported() ? new int[] {0, 1} : new int[] {0};
        return DynamicColorPalette.isSupported() ? new int[] {2, 3, 4, 5} : new int[] {2, 3, 4};
    }

    private static int selectedIndex(int which) {
        String base = baseStyle();
        if (which != ROW_DARK && which != ROW_LIGHT) {
            return DynamicColorPalette.isSupported() && pendingAccents(base) ? 1 : 0;
        }
        String style = which == ROW_DARK ? darkStyle(base) : lightStyle(base);
        int[] rows = choiceRows(which);
        for (int i = 0; i < rows.length; i++) {
            if (NativeDarkModePolicy.choice(rows[i]).equals(style)) return i;
        }
        return 0;
    }

    private static String[] choiceLabels(int which) {
        if (which != ROW_DARK && which != ROW_LIGHT) {
            return new String[] {StringRef.str("piko_newx_theme_switch_off"), StringRef.str("piko_newx_theme_switch_on")};
        }
        int[] rows = choiceRows(which);
        String[] labels = new String[rows.length];
        for (int i = 0; i < rows.length; i++) labels[i] = title(rows[i]);
        return labels;
    }

    /** Current choice, shown under the row title on X's Appearance screen. */
    public static String rowValue(int which, Object composer) {
        observeSelectionRevision(composer);
        return choiceLabels(which)[selectedIndex(which)];
    }

    public static Function0<Object> rowClick(int which, Object composer) {
        Object unit = nativeUnit(composer);
        WeakReference<Activity> activityRef = new WeakReference<>(activityFrom(composer));
        return () -> {
            Activity activity = activityRef.get();
            if (activity == null || activity.isDestroyed() || activity.isFinishing()) {
                Utils.showToastShort(StringRef.str("piko_newx_theme_picker_unavailable"));
                return unit;
            }
            if (which != ROW_DARK && which != ROW_LIGHT && !DynamicColorPalette.isSupported()) return unit;
            int theme = contextIsDark(activity) ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                    : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
            new android.app.AlertDialog.Builder(activity, theme)
                    .setTitle(rowTitle(which))
                    .setSingleChoiceItems(choiceLabels(which), selectedIndex(which), (dialog, index) -> {
                        dialog.dismiss();
                        saveRowChoice(which, index, activity);
                    })
                    .show();
            return unit;
        };
    }

    private static void saveRowChoice(int which, int index, Activity activity) {
        if (index == selectedIndex(which)) return;
        String key = which == ROW_DARK ? OVERRIDE : which == ROW_LIGHT ? LIGHT : ACCENTS;
        if (!(SettingsRegistry.settingOrNull(key) instanceof StringSetting setting)) return;
        String value = which == ROW_DARK || which == ROW_LIGHT
                ? NativeDarkModePolicy.choice(choiceRows(which)[index])
                : index == 1 ? NativeDarkModePolicy.ON : NativeDarkModePolicy.OFF;
        // Anchor the running palette before any settings write; saved colors apply on restart.
        DynamicColorPalette.darkStyle();
        if (which == ROW_DARK) retainLegacyOverlays();
        setting.save(value);
        changed();
        maybeRestart(activity);
    }

    public static void register() {
        SettingsRegistry.registerChoiceOption(THEME, NativeDarkModePolicy.DESIGN, "piko_newx_theme_charcoal_design", false);
        SettingsRegistry.registerChoiceOption(THEME, NativeDarkModePolicy.DARKER, "piko_newx_dark_theme_charcoal", false);
        SettingsRegistry.registerChoiceOption(THEME, NativeDarkModePolicy.AMOLED, "piko_newx_dark_theme_amoled", false);
        DynamicColorPalette.registerCharcoalStyles();
    }

    public static List<SettingsNode.ChoiceOption> appearanceOptions(SettingsNode.SingleChoice item) {
        if (!THEME.equals(item.id)) return item.options;
        List<SettingsNode.ChoiceOption> existing = new ArrayList<>(item.options.size());
        for (SettingsNode.ChoiceOption option : item.options) {
            if (NativeDarkModePolicy.AMOLED.equals(option.id) || NativeDarkModePolicy.DIM.equals(option.id)
                    || NativeDarkModePolicy.DARKER.equals(option.id)) {
                existing.add(option);
            }
        }
        return existing;
    }

    /** Show the same pending choice in both screens without replacing the stored Appearance value. */
    public static CharSequence appearanceTitle(SettingsNode.SingleChoice item) {
        if (!THEME.equals(item.id)) return null;
        String style = darkStyle(baseStyle());
        for (int i = 2; i < TITLES.length; i++) {
            if (NativeDarkModePolicy.choice(i).equals(style)) return title(i);
        }
        return StringRef.str("piko_newx_dark_theme_amoled");
    }

    public static Object appearanceDialogValue(Object stored, SettingsNode.SingleChoice item) {
        return THEME.equals(item.id) ? darkStyle(baseStyle()) : stored;
    }

    public static boolean appearanceChoiceMatches(String stored, Object option, SettingsNode.SingleChoice item) {
        return !(THEME.equals(item.id) && NativeDarkModePolicy.hasOverride(pickerOverride())) && stored.equals(option);
    }

    public static void beforeAppearanceChoiceSaved(SettingsNode.SingleChoice item) {
        if (THEME.equals(item.id)) {
            DynamicColorPalette.darkStyle();
            retainLegacyOverlays();
        }
    }

    private static void retainLegacyOverlays() {
        String base = baseStyle();
        if (SettingsRegistry.settingOrNull(ACCENTS) instanceof StringSetting accent &&
                NativeDarkModePolicy.INHERIT.equals(accent.get())) {
            accent.save(pendingAccents(base) ? NativeDarkModePolicy.ON : NativeDarkModePolicy.OFF);
        }
        if (SettingsRegistry.settingOrNull(LIGHT) instanceof StringSetting light &&
                NativeDarkModePolicy.INHERIT.equals(light.get())) light.save(NativeDarkModePolicy.lightStyle(base, pickerOverride(), pickerLight()));
    }

    public static void appearanceChoiceSaved(SettingsNode.SingleChoice item) {
        if (!THEME.equals(item.id)) return;
        if (SettingsRegistry.settingOrNull(OVERRIDE) instanceof StringSetting setting
                && NativeDarkModePolicy.hasOverride(setting.get())) setting.save(NativeDarkModePolicy.INHERIT);
        changed();
    }

    public static String title(int row) { return StringRef.str(TITLES[row]); }
    public static String sectionTitle() { return StringRef.str("piko_newx_dark_theme_heading"); }
    public static String deviceTitle() { return StringRef.str("piko_newx_theme_follow_device"); }
    public static String accentsTitle() { return StringRef.str("piko_newx_theme_material"); }
    public static String accentsSummary() { return StringRef.str("piko_newx_theme_accents_summary"); }

    public static long dividerColor() {
        Context context = Utils.getContext();
        int color = context == null ? 0 : app.morphe.extension.newx.ui.Theme.dividerColor(context);
        return ((long) color) << 32;
    }

    public static boolean isRowSelected(Object mode, int row) {
        return mode instanceof Enum<?> current && NativeDarkModePolicy.selected(baseStyle(), pickerOverride(),
                pickerLight(), DynamicColorPalette.isSupported(), current.name(), row);
    }

    public static boolean enabled(int row) {
        return !NativeDarkModePolicy.isMaterialRow(row) || DynamicColorPalette.isSupported();
    }

    public static boolean autoSelected(Object mode) {
        return mode instanceof Enum<?> current && "AUTO".equals(current.name());
    }

    public static boolean accentsSelected(Object composer) {
        observeSelectionRevision(composer);
        return DynamicColorPalette.isSupported() && pendingAccents(baseStyle());
    }

    public static void bindScheduleFlow(Object flow) {
        if (scheduleFlow.get() != flow) scheduleFlow = new WeakReference<>(flow);
    }

    private static Enum<?> schedule(WeakReference<Object> captured) {
        if (captured != scheduleFlow || captured.get() == null) return null;
        Object flow = captured.get();
        if (flow == null) return null;
        try {
            Object result = flow.getClass().getMethod("getValue").invoke(flow);
            return result instanceof Enum<?> ? (Enum<?>) result : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static Object modeValue(Enum<?> current, String name) {
        for (Object option : current.getDeclaringClass().getEnumConstants()) {
            if (option instanceof Enum<?> mode && name.equals(mode.name())) return option;
        }
        return null;
    }

    private static boolean contextIsDark(Context context) {
        return context != null && (context.getResources().getConfiguration().uiMode &
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    public static Function1<Object, Object> deviceClick(Object composer, Function1<Object, Object> stock) {
        Object unit = nativeUnit(composer);
        WeakReference<Object> captured = scheduleFlow;
        return value -> {
            Enum<?> current = schedule(captured);
            if (current == null || !(value instanceof Boolean requested) || requested == autoSelected(current)) return unit;
            Object target = modeValue(current, requested ? "AUTO" : NativeDarkModePolicy.manualMode(!contextIsDark(Utils.getContext())));
            if (target != null) stock.invoke(target);
            return unit;
        };
    }

    public static Function1<Object, Object> accentsClick(Object composer) {
        Object unit = nativeUnit(composer);
        WeakReference<Activity> activityRef = new WeakReference<>(activityFrom(composer));
        return value -> {
            if (!DynamicColorPalette.isSupported() || !(value instanceof Boolean requested) ||
                    !(SettingsRegistry.settingOrNull(ACCENTS) instanceof StringSetting setting) ||
                    requested == pendingAccents(baseStyle())) return unit;
            DynamicColorPalette.darkStyle();
            setting.save(requested ? NativeDarkModePolicy.ON : NativeDarkModePolicy.OFF);
            changed();
            maybeRestart(activityRef.get());
            return unit;
        };
    }

    public static Function0<Object> paletteClick(Object composer, Function1<Object, Object> stock, int row) {
        Object unit = nativeUnit(composer);
        WeakReference<Object> captured = scheduleFlow;
        WeakReference<Activity> activityRef = new WeakReference<>(activityFrom(composer));
        return () -> {
            Enum<?> current = schedule(captured);
            if (current == null || !enabled(row)) return unit;
            boolean light = NativeDarkModePolicy.isLightRow(row);
            String key = light ? LIGHT : OVERRIDE;
            if (!(SettingsRegistry.settingOrNull(key) instanceof StringSetting setting)) return unit;
            String value = NativeDarkModePolicy.choice(row);
            Object target = autoSelected(current) ? current : modeValue(current, NativeDarkModePolicy.manualMode(light));
            if (target == null) return unit;
            if (!value.equals(setting.get())) {
                // Anchor the running palette before any settings write; saved colors apply on restart.
                DynamicColorPalette.darkStyle();
                if (!light) retainLegacyOverlays();
                setting.save(value);
                changed();
            }
            if (target != current) stock.invoke(target);
            maybeRestart(activityRef.get());
            return unit;
        };
    }

    private static void changed() {
        RevisionState revision = revisionState;
        if (revision != null) revision.changed();
    }

    private static void maybeRestart(Activity activity) {
        String base = baseStyle();
        if (DynamicColorPalette.launchLightStyle().equals(lightStyle(base)) &&
                DynamicColorPalette.darkStyle().equals(darkStyle(base)) &&
                DynamicColorPalette.isScheduledAccentEnabled() == (DynamicColorPalette.isSupported() && pendingAccents(base))) return;
        if (activity != null && !activity.isDestroyed() && !activity.isFinishing()) promptForRestart(activity);
        else Utils.showToastShort(StringRef.str("piko_newx_restart_summary"));
    }

    private static Object nativeUnit(Object composer) {
        try {
            Class<?> unit = Class.forName("kotlin.Unit", false, composer.getClass().getClassLoader());
            Field singleton;
            try { singleton = unit.getField("a"); }
            catch (NoSuchFieldException ignored) { singleton = unit.getField("INSTANCE"); }
            return singleton.get(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    static String darkStyle(String base) {
        return NativeDarkModePolicy.effectiveBackground(NativeDarkModePolicy.darkStyle(base, pickerOverride()),
                false, DynamicColorPalette.isSupported());
    }

    static String lightStyle(String base) {
        return NativeDarkModePolicy.effectiveBackground(NativeDarkModePolicy.lightStyle(base, pickerOverride(), pickerLight()),
                true, DynamicColorPalette.isSupported());
    }

    static String baseStyle() {
        return DynamicColorPalette.normalizeThemeStyle(SettingsRegistry.getStringOrDefault(THEME, "contrast"));
    }

    static String pickerOverride() {
        return SettingsRegistry.getStringOrDefault(OVERRIDE, NativeDarkModePolicy.INHERIT);
    }

    static String pickerLight() { return SettingsRegistry.getStringOrDefault(LIGHT, NativeDarkModePolicy.INHERIT); }
    static String pickerAccents() { return SettingsRegistry.getStringOrDefault(ACCENTS, NativeDarkModePolicy.INHERIT); }
    private static boolean pendingAccents(String base) {
        return NativeDarkModePolicy.accents(base, pickerOverride(), pickerAccents());
    }

    private static void observeSelectionRevision(Object composer) {
        if (composer == null) return;
        try {
            RevisionState revision = revisionState;
            if (revision == null) revisionState = revision = new RevisionState(composer.getClass().getClassLoader());
            revision.get.invoke(revision.state); // Compose tracks this read even if native ON doesn't change.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Saved choice still reads correctly on reopening if host state observation is unavailable.
        }
    }

    private static final class RevisionState {
        final Object state;
        final Method get;
        final Method set;
        int counter;

        RevisionState(ClassLoader loader) throws ReflectiveOperationException {
            String[] host = hostNames().split("\\|");
            Method create = Class.forName(host[0], false, loader).getMethod(host[1], Object.class);
            get = create.getReturnType().getMethod("getValue");
            set = create.getReturnType().getMethod("setValue", Object.class);
            state = create.invoke(null, 0);
        }

        void changed() {
            try { set.invoke(state, ++counter); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        }
    }

    /** The activity behind the composition's view. Local names differ between builds, so find it by value. */
    private static Activity activityFrom(Object composer) {
        try {
            Method read = null;
            for (Method method : composer.getClass().getMethods()) {
                if ("m".equals(method.getName()) && method.getParameterTypes().length == 1
                        && method.getParameterTypes()[0].getName().startsWith("androidx.compose.runtime.")) {
                    read = method;
                }
            }
            if (read == null) return null;
            Class<?> locals = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt",
                    false, composer.getClass().getClassLoader());
            for (Field field : locals.getFields()) {
                if (!read.getParameterTypes()[0].isAssignableFrom(field.getType())) continue;
                Object value;
                try { value = read.invoke(composer, field.get(null)); }
                catch (java.lang.reflect.InvocationTargetException ignored) { continue; }
                if (!(value instanceof android.view.View)) continue;
                Object context = ((android.view.View) value).getContext();
                for (int depth = 0; depth < 12; depth++) {
                    if (context instanceof Activity) return (Activity) context;
                    if (!(context instanceof ContextWrapper)) return null;
                    context = ((ContextWrapper) context).getBaseContext();
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Native selection still works if no activity can show the optional restart dialog.
        }
        return null;
    }

    private static void promptForRestart(Activity activity) {
        DialogView dialog = new DialogView(activity)
                .setTitle(StringRef.str("piko_newx_restart_title"))
                .setSubtitle(StringRef.str("piko_newx_restart_summary"));
        dialog.getDialog().setCanceledOnTouchOutside(true);
        Context accentContext = Theme.accentPreviewContext(activity, pendingAccents(baseStyle()));
        ButtonView cancel = new ButtonView(accentContext, ButtonView.ButtonStyle.TEXT,
                StringRef.str("piko_newx_settings_cancel"));
        cancel.setOnClickListener(ignored -> dialog.dismiss());
        ButtonView restart = new ButtonView(accentContext, ButtonView.ButtonStyle.FILLED,
                StringRef.str("piko_newx_restart_now"));
        restart.setOnClickListener(ignored -> {
            dialog.dismiss();
            String base = baseStyle();
            ThemedLaunchPreview.beforeRestart(activity, lightStyle(base), darkStyle(base));
            Utils.restartApp(activity);
        });
        dialog.addButton(cancel).addButton(restart).show();
    }
}

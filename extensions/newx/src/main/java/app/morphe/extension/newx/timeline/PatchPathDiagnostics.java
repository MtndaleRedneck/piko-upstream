package app.morphe.extension.newx.timeline;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.Arrays;

import app.morphe.extension.crimera.settings.SettingsRegistry;

import app.morphe.extension.crimera.settings.SettingsActionHandler;

/** Opt-in local path diagnostics. No content, identifiers, logs on disk, or automatic sharing. */
public final class PatchPathDiagnostics implements SettingsActionHandler {
    private static final String[] NAMES = {
        "Timeline shared renderer", "Timeline list site", "Scroll toggle on", "Scroll toggle off",
        "Following", "Ranked Following", "For You", "Other timeline", "Missing timeline kind",
        "Scroll bridge entry", "Compose access ready", "Local View missing", "Observer registered",
        "Observer reused", "Bridge reflection/linkage failed", "Observer remembered",
        "Observer disposed", "Placement callback", "Scroll draw callback", "Missing coords or measure",
        "Nonvertical/reversed list", "Host or coords detached", "Empty measured window",
        "Empty viewport", "No measured visible rows", "No scrollable range", "Metrics ready",
        "Motion wake", "View update queued", "View update invalid", "Overlay View created",
        "Overlay add returned", "Overlay child attached", "Overlay bounds", "Android awaken accepted",
        "Android awaken rejected", "Native foreground draw", "Native drawable", "View operation failed",
        "Metrics reflection/linkage failed", "Host detached", "Grid feed hook", "Grid feed accepted",
        "Post primary renderer entry", "Post grid hook", "Post grid toggle on", "Post grid guard accepted",
        "Post grid guard rejected", "Post quote shared renderer", "Post media terminal",
        "Post quote media callback", "Standard media renderer", "Post detail root witness",
        "Home scaffold i", "Home scaffold j", "URT list renderer", "Standard post renderer", "Alternate inline renderer",
        "Home re-tap allowed", "Home re-tap blocked", "Compose FAB bind", "Compose regular bar", "Compose glass bar",
        "Quill drawable", "Quill nav asset", "Quill floating asset", "Classic navigation icon",
        "Glass decision", "Actual glass renderer", "Actual regular renderer", "Post media inputs",
        "Native carousel renderer", "Native tile pair renderer", "Native tile mosaic renderer", "Native loaded-list scrollbar metrics",
        "Alternate Post native media entry", "Alternate Post carousel inputs", "Alternate Post grid accepted",
        "Reverse bar simple accumulator", "Reverse bar snap accumulator",
        "Post bottom bar regular policy", "Post bottom bar glass endpoint", "Reverse Home top bar sync"
    };
    private static final int[] COUNTS = new int[NAMES.length];
    private static final long[] A = new long[NAMES.length], B = new long[NAMES.length], C = new long[NAMES.length];
    private static final boolean[] HAS_SAMPLE = new boolean[NAMES.length];
    private static final int[] FIRST = new int[NAMES.length];
    private static final long CAPTURE_MS = 10 * 60_000L;
    private static final String RECORDED_FIELDS = "Records the on/off/not-installed state of the Classic and Force glass patches, "
            + "path counts and first-seen order, and the last bounded sample at each path: tab and media "
            + "layout categories and counts, patch decisions and outcomes, and scrollbar size, position, "
            + "visibility and attachment. No posts, account details, or identifiers. Nothing is sent automatically.";
    private static int order;
    private static volatile Capture active;
    private static volatile boolean previousExpired;

    private static final class Capture implements Runnable, Application.ActivityLifecycleCallbacks {
        final long deadline = SystemClock.elapsedRealtime() + CAPTURE_MS;
        final Handler handler = new Handler(Looper.getMainLooper());
        final Application app;
        boolean expired;
        String reverseHomeFailure;

        Capture(Application app) { this.app = app; }

        @Override public void onActivityResumed(Activity activity) { current(); }
        @Override public void onActivityCreated(Activity activity, Bundle state) {}
        @Override public void onActivityStarted(Activity activity) {}
        @Override public void onActivityPaused(Activity activity) {}
        @Override public void onActivityStopped(Activity activity) {}
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
        @Override public void onActivityDestroyed(Activity activity) {}

        @Override public void run() {
            synchronized (COUNTS) {
                if (active != this) return;
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining > 0 && handler.postDelayed(this, remaining)) return;
                expireLocked(this);
            }
        }
    }

    private static Capture current() {
        Capture capture = active;
        if (capture == null || SystemClock.elapsedRealtime() < capture.deadline) return capture;
        synchronized (COUNTS) {
            if (active == capture) expireLocked(capture);
        }
        return null;
    }

    public static boolean isRecording() { return current() != null; }
    public static void hit(int stage) {
        Capture capture = current();
        if (capture == null) return;
        synchronized (COUNTS) {
            if (current() == capture && stage >= 0 && stage < COUNTS.length) count(stage);
        }
    }
    public static void sample(int stage, long a, long b, long c) {
        Capture capture = current();
        if (capture == null) return;
        synchronized (COUNTS) {
            if (current() != capture || stage < 0 || stage >= COUNTS.length) return;
            count(stage);
            A[stage] = a; B[stage] = b; C[stage] = c; HAS_SAMPLE[stage] = true;
        }
    }
    private static void count(int stage) {
        if (COUNTS[stage] == 0) FIRST[stage] = ++order;
        if (COUNTS[stage] < Integer.MAX_VALUE) COUNTS[stage]++;
    }
    public static void timeline(Object kind, boolean enabled) {
        if (!isRecording()) return;
        hit(1); hit(enabled ? 2 : 3);
        if (!(kind instanceof Enum<?> value)) { hit(8); return; }
        hit(switch (value.name()) {
            case "FOLLOWING" -> 4;
            case "RANKED_FOLLOWING" -> 5;
            case "FOR_YOU", "RANKED", "HOME" -> 6;
            default -> 7;
        });
    }
    public static void timelineRoot() { hit(0); }
    public static void feedGridHook() { hit(41); }
    public static void feedGridAccept() { hit(42); }
    public static void postRoot() { hit(43); }
    public static void postGridHook() { hit(44); }
    public static void postGridEnabled() { hit(45); }
    public static void postGridAccept() { hit(46); }
    public static void postGridReject() { hit(47); }
    public static void quoteRoot() { hit(48); }
    public static void quoteMedia() { hit(49); }
    public static void quoteCallback() { hit(50); }
    public static void stockMedia() { hit(51); }
    public static void postDetailWitness() { hit(52); }

    public static void homeScaffoldI() { hit(53); }
    public static void homeScaffoldJ() { hit(54); }
    public static void listRenderer() { hit(55); }
    public static void standardPost() { hit(56); }
    public static void alternateInline() { hit(57); }

    private static final String[] SETTINGS = {
        "disable_bottom_home_retap", "classic_compose_bar", "classic_compose_quill",
        "classic_navigation_icons", "timeline_photo_mosaic", "following_scroll_indicator", "force_glass_navigation",
        "reverse_bar_auto_hide", "hide_glass_bar_on_post"
    };
    public static void homeRetap(boolean blocked) { hit(blocked ? 59 : 58); }
    public static void composeFab(int kind, boolean enabled, int outcome) { sample(60, kind, enabled ? 1 : 0, outcome); }
    public static void composeBar(boolean glass, int kind, int count, int outcome) { sample(glass ? 62 : 61, kind, count, outcome); }
    public static void quill(int site, boolean enabled, int outcome) { sample(63 + site, enabled ? 1 : 0, outcome, 0); }
    public static void navIcon(int style, int selected, int encodedOutcome) { sample(66, style, selected, encodedOutcome); }
    public static void glassDecision(int saved, boolean original, boolean chosen) {
        sample(67, saved, original ? 1 : 0, chosen ? 1 : 0);
    }
    public static void glassBarEntry() { hit(68); }
    public static void regularBarEntry() { hit(69); }
    public static void quoteInputs(Object list, Object style) {
        if (!isRecording()) return;
        sample(70, list instanceof java.util.List<?> rows ? Math.min(rows.size(), 5) : -1,
                style == null ? -1 : switch (style.getClass().getName()) {
                    case "com.x.ui.common.media.t1" -> 1;
                    case "com.x.ui.common.media.s1" -> 2;
                    default -> 0;
                }, 0);
    }
    public static void homeTopChrome(boolean visible, boolean applied, boolean measured) {
        sample(82, visible ? 1 : 0, applied ? 1 : 0, measured ? 1 : 0);
    }
    public static void regularPostBottomBar(boolean post, boolean original, boolean chosen) {
        sample(80, post ? 1 : 0, original ? 1 : 0, chosen ? 1 : 0);
    }
    public static void glassPostBottomBar(boolean nativeHardHide, boolean postHideRequested, boolean removed) {
        sample(81, nativeHardHide ? 1 : 0, postHideRequested ? 1 : 0, removed ? 1 : 0);
    }
    public static void reverseHomeFailure(String stage, Throwable failure) {
        Capture capture = current();
        if (capture == null) return;
        synchronized (COUNTS) {
            if (current() != capture || capture.reverseHomeFailure != null) return;
            Throwable cause = failure;
            for (int i = 0; i < 3 && cause instanceof java.lang.reflect.InvocationTargetException; i++) {
                Throwable target = cause.getCause();
                if (target == null || target == cause) break;
                cause = target;
            }
            var text = new StringBuilder("Reverse Home fallback (").append(stage).append("): ")
                    .append(cause.getClass().getName());
            // Exception text can contain app or account data. Copy only a host linkage symbol
            // when its entire message is a known class/member form; never include arbitrary text.
            String message = cause.getMessage();
            if (message != null && message.length() <= 120 &&
                    (cause instanceof LinkageError || cause instanceof ReflectiveOperationException) &&
                    (message.equals("INSTANCE") || message.matches("(?:kotlin|androidx|com\\.x)\\.[a-zA-Z0-9_$.]+(?:\\(\\))?"))) {
                text.append(": ").append(message);
            } else if (message != null && !message.isEmpty()) {
                text.append(": message omitted");
            }
            int frames = 0;
            for (StackTraceElement frame : cause.getStackTrace()) {
                String owner = frame.getClassName();
                if (!(owner.startsWith("app.morphe.extension.newx.timeline.") || owner.startsWith("com.x.")
                        || owner.startsWith("androidx.compose."))) continue;
                text.append("\n  at ").append(owner).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
                if (++frames == 4) break;
            }
            capture.reverseHomeFailure = text.toString();
        }
    }
    public static void reverseBarDelta(boolean snap, int state, int incoming, int routed) {
        sample(snap ? 79 : 78, state, incoming, routed);
    }
    public static void alternatePostMediaEntry() { hit(75); }
    public static void alternatePostMediaInputs(Object media) {
        if (!isRecording()) return;
        sample(76, media instanceof java.util.List<?> items ? Math.min(items.size(), 5) : -1, 0, 0);
    }
    public static void alternatePostMediaAccepted() { hit(77); }
    public static void nativePhotoCarousel() { hit(71); }
    public static void nativePhotoTilePair() { hit(72); }
    public static void nativePhotoTileMosaic() { hit(73); }

    public static int tabBucket(Object value) {
        String name = value instanceof Enum<?> e ? e.name() : value instanceof String s ? s : "";
        return switch (name) {
            case "HOME" -> 1; case "EXPLORE" -> 2; case "GROK" -> 3;
            case "NOTIFICATIONS" -> 4; case "DM" -> 5;
            case "COMMUNITY", "COMMUNITIES" -> 6; case "SPACES" -> 7;
            default -> 0;
        };
    }

    private static void expireLocked(Capture capture) {
        capture.expired = true;
        previousExpired = true;
        clearLocked(capture);
    }

    private static void clearLocked(Capture capture) {
        active = null;
        capture.reverseHomeFailure = null;
        capture.handler.removeCallbacks(capture);
        capture.app.unregisterActivityLifecycleCallbacks(capture);
        Arrays.fill(COUNTS, 0);
        Arrays.fill(FIRST, 0);
        Arrays.fill(HAS_SAMPLE, false);
        Arrays.fill(A, 0);
        Arrays.fill(B, 0);
        Arrays.fill(C, 0);
        order = 0;
    }

    private static boolean start(Activity activity) {
        synchronized (COUNTS) {
            if (current() != null) return false;
            Capture capture = new Capture(activity.getApplication());
            if (!capture.handler.postDelayed(capture, CAPTURE_MS)) return false;
            capture.app.registerActivityLifecycleCallbacks(capture);
            previousExpired = false;
            active = capture;
            return true;
        }
    }

    private static boolean discard(Capture capture) {
        synchronized (COUNTS) {
            if (current() != capture) return false;
            clearLocked(capture);
            return true;
        }
    }

    private static String finish(Capture capture) {
        synchronized (COUNTS) {
            if (current() != capture) return null;
            // Disable the hot path before building a one-time report, and clear even if it fails.
            active = null;
            try {
                StringBuilder report = new StringBuilder("Piko device path diagnostic v3\n"
                        + "Counts are global call-boundary hits; samples are the last value per path. "
                        + "Use a fresh recording per case. A hit cannot be tied to a particular Post or draw.\n"
                        + "Samples: metrics=raw range/extent/offset; stable=loaded rows/native extent/native offset; "
                        + "overlay=width/height/attached; "
                        + "foreground=shown/window visibility/alpha percent; drawable=enabled/width/alpha; "
                        + "glass=saved/native/chosen; Post=count capped at 5/layout (1 grid, 2 carousel); "
                        + "alternate Post carousel=count capped at 5; reverse bar=choice/incoming sign/routed sign; "
                        + "regular Post bar=typed Post/native hidden/chosen hidden; glass Post endpoint=native hard hide/Post request/removed; Home top=visible/applied/measured; "
                        + "FAB=tab bucket/enabled/outcome; compose bar=tab bucket/tab count/outcome; "
                        + "icon=bar kind/selected/tab bucket * 10 + outcome; quill=enabled/outcome.\n");
                for (String key : SETTINGS) {
                    String setting = "newx.experimental." + key;
                    report.append(key).append('=')
                            .append(!SettingsRegistry.isRegistered(setting) ? "not installed"
                                    : SettingsRegistry.getBooleanOrDefault(setting) ? "on" : "off").append('\n');
                }
                for (int i = 0; i < NAMES.length; i++) {
                    report.append(NAMES[i]).append(": ").append(COUNTS[i]);
                    if (COUNTS[i] > 0) report.append(" first#").append(FIRST[i]);
                    if (HAS_SAMPLE[i]) report.append(" [").append(A[i]).append(',').append(B[i]).append(',').append(C[i]).append(']');
                    report.append('\n');
                }
                if (capture.reverseHomeFailure != null) report.append(capture.reverseHomeFailure).append('\n');
                return report.toString();
            } finally {
                clearLocked(capture);
            }
        }
    }

    private static void toast(Activity activity, String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private static String stoppedMessage(Capture capture) {
        return capture.expired ? "Recording expired. Data discarded" : "This recording has already stopped";
    }

    private static void stopAndCopy(Activity activity, Capture capture) {
        String report = finish(capture);
        if (report == null) {
            toast(activity, stoppedMessage(capture));
            return;
        }
        try {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Piko device diagnostics", report));
                toast(activity, "Recording stopped and report copied");
                return;
            }
        } catch (RuntimeException ignored) {
            // Report was already cleared before Android clipboard access.
        }
        toast(activity, "Recording stopped. Clipboard unavailable; report discarded");
    }

    @Override public void run(Activity activity) {
        Capture capture = current();
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("Piko device diagnostics")
                .setNegativeButton("Cancel", null);
        if (capture == null) {
            dialog.setMessage((previousExpired ? "The last recording expired and its data was discarded.\n\n" : "")
                            + "Start a fresh recording for each feature you want to check. Return here to copy "
                            + "or discard it. Unsaved recording data is discarded after 10 minutes.\n\n" + RECORDED_FIELDS)
                    .setPositiveButton("Start recording", (ignored, button) ->
                            toast(activity, start(activity) ? "Recording started" : "Could not start a new recording"));
        } else {
            dialog.setMessage("Recording. Stop and copy or stop and discard. The recording expires after "
                            + "10 minutes.\n\n" + RECORDED_FIELDS)
                    .setPositiveButton("Stop and copy", (ignored, button) -> stopAndCopy(activity, capture))
                    .setNeutralButton("Stop and discard", (ignored, button) -> toast(activity, discard(capture)
                            ? "Recording stopped and discarded" : stoppedMessage(capture)));
        }
        dialog.show();
    }
}

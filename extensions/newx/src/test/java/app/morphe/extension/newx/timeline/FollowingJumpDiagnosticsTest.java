package app.morphe.extension.newx.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.File;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Utils;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class FollowingJumpDiagnosticsTest {
    private static final Class<?> C = FollowingJumpDiagnostics.class;

    public enum TimelineKind { FOLLOWING, FOR_YOU }
    public enum RequestKind { GAP, PULL_TO_REFRESH }
    public static final class FakeRepository {
        private final TimelineKind kind;
        FakeRepository(TimelineKind kind) { this.kind = kind; }
        public TimelineKind type() { return kind; }
    }

    private static <T> T get(String name) { return ReflectionHelpers.getStaticField(C, name); }
    private static void set(String name, Object value) { ReflectionHelpers.setStaticField(C, name, value); }
    private static int lines() { return ((ArrayDeque<?>) get("RING")).size(); }
    private static File saved() {
        return new File(RuntimeEnvironment.getApplication().getNoBackupFilesDir(), "piko-following-jump-v1");
    }

    private static void drain() throws Exception {
        ((ScheduledThreadPoolExecutor) get("WORK")).submit(() -> {}).get(4, TimeUnit.SECONDS);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    private static Activity activity() { return Robolectric.buildActivity(Activity.class).create().get(); }

    private static void turn(boolean start) throws Exception {
        ReflectionHelpers.callStaticMethod(C, "turn", ClassParameter.from(Activity.class, activity()),
                ClassParameter.from(boolean.class, start));
        drain();
    }

    private static void export() throws Exception {
        ReflectionHelpers.callStaticMethod(C, "export", ClassParameter.from(Activity.class, activity()));
        drain();
    }

    private static boolean save() {
        return ReflectionHelpers.callStaticMethod(C, "save",
                ClassParameter.from(Context.class, RuntimeEnvironment.getApplication()));
    }

    /** What a new process would know. */
    private static void restart() {
        ((ArrayDeque<?>) get("RING")).clear();
        ((ArrayDeque<?>) get("EARLY")).clear();
        set("earlyDropped", 0L);
        set("loaded", false);
        set("unreadable", false);
        set("on", false);
        set("loadQueued", false);
        set("lastTab", "");
        set("saveQueued", false);
        set("dropped", 0L);
        set("inputTotal", 0f);
        set("lastInputAt", 0L);
        ReflectionHelpers.setStaticField(C, "frames", newSample());
        ReflectionHelpers.setStaticField(C, "bars", newSample());
    }

    private static Object newSample() {
        try {
            var type = Class.forName(C.getName() + "$Sample");
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void load() throws Exception {
        FollowingJumpDiagnostics.resume("FOLLOWING");
        drain();
    }

    private static void record() throws Exception {
        load();
        turn(true);
    }

    private static void frame(int first) {
        var metrics = new TimelineThumbGeometry.Metrics(10000, 100, first * 10);
        FollowingJumpDiagnostics.frame(first, 0, "post-" + first, first + 3, "post-" + (first + 3), 50, 50,
                0, 2000, metrics, metrics);
    }

    private static long wallShift;

    private static void advance(long millis) { ShadowSystemClock.advanceBy(Duration.ofMillis(millis)); }

    @Before public void context() {
        // Wall clock that moves with the simulated one, through sleep too, unless a test corrects it.
        wallShift = 1_800_000_000_000L;
        FollowingJumpDiagnostics.wall = () -> wallShift + android.os.SystemClock.elapsedRealtime();
        advance(1_000);
        set("clockOffset", 0L);
        ReflectionHelpers.setStaticField(Utils.class, "context", RuntimeEnvironment.getApplication());
        restart();
    }

    @After public void discard() throws Exception {
        FollowingJumpDiagnostics.wall = System::currentTimeMillis;
        drain();
        restart();
        new File(saved(), "blocked").delete();
        saved().delete();
        set("repoKind", null);
        ReflectionHelpers.setStaticField(Utils.class, "context", (Context) null);
    }

    @Test public void offByDefaultRecordsNothing() throws Exception {
        load();
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        frame(2);
        drain();
        assertEquals(0, lines());
        assertFalse(saved().exists());
        assertTrue(FollowingJumpDiagnostics.report().contains("Nothing has been recorded yet."));
        ReflectionHelpers.callStaticMethod(C, "show", ClassParameter.from(Activity.class, activity()));
        var dialog = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertEquals("Save report", dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).getText().toString());
    }

    @Test public void startStopAndRestartKeepTheSameState() throws Exception {
        record();
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertTrue(save());
        restart();
        load();
        assertTrue(get("on"));
        assertTrue(FollowingJumpDiagnostics.report().contains("app restarted"));
        turn(false);
        int kept = lines();
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 8);
        frame(9);
        assertEquals(kept, lines());
        restart();
        load();
        assertFalse(get("on"));
        assertTrue(FollowingJumpDiagnostics.report().contains("GAP tapped by you"));
        assertEquals(kept, lines());
    }

    @Test public void stopKeepsAPositionStillHeldBySampling() throws Exception {
        record();
        frame(2);
        frame(3); // inside the sampling interval
        turn(false);
        String report = FollowingJumpDiagnostics.report();
        assertTrue(report.contains("rows 2..5"));
        assertTrue(report.indexOf("rows 3..6") < report.indexOf("recording stopped"));
        assertFalse(report.contains("post-"));
    }

    @Test public void eventsBeforeTheReadAreKeptOnlyWhenRecordingWasOn() throws Exception {
        record();
        restart();
        var release = new CountDownLatch(1);
        ((ScheduledThreadPoolExecutor) get("WORK")).execute(() -> {
            try { release.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
        });
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertFalse(get("loaded"));
        release.countDown();
        drain();
        assertTrue(FollowingJumpDiagnostics.report().contains("GAP tapped by you"));
        turn(false);
        restart();
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 8);
        drain();
        assertFalse(FollowingJumpDiagnostics.report().contains("automatic open"));
    }

    @Test public void aSlowFirstReadKeepsTheNewestLines() throws Exception {
        record();
        long before = lines();
        restart();
        var release = new CountDownLatch(1);
        ((ScheduledThreadPoolExecutor) get("WORK")).execute(() -> {
            try { release.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
        });
        for (int i = 0; i < 8100; i++) FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 8);
        release.countDown();
        drain();
        assertEquals(8000, lines());
        String report = FollowingJumpDiagnostics.report();
        // 101 fell out while loading, then the stored lines and the restart marker made room.
        assertEquals(101 + before + 1, (long) (Long) get("dropped"));
        assertTrue(report.trim().endsWith("GAP automatic open attempted"));
        assertFalse(report.contains("app restarted"));
    }

    @Test public void theRingIsBoundedAndReloadsWhole() throws Exception {
        record();
        for (int i = 0; i < 8100; i++) FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertEquals(8000, lines());
        turn(false);
        restart();
        load();
        assertEquals(8000, lines());
        assertTrue(FollowingJumpDiagnostics.report().contains("oldest lines were dropped"));
    }

    @Test public void anUnreadableFileIsNeverDeletedUnlessReplaced() throws Exception {
        try (var out = new java.io.FileOutputStream(saved())) { out.write(new byte[]{1, 2, 3}); }
        load();
        assertTrue(get("unreadable"));
        assertTrue(FollowingJumpDiagnostics.report().contains("could not be read"));
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertFalse(save());
        assertEquals(3, saved().length());
        turn(true);
        assertTrue(get("on"));
        assertTrue(saved().length() > 3);
    }

    /** A non-empty directory in the log's place lets the temp file be written but not renamed over it. */
    private static File blockReplacement() throws Exception {
        saved().delete();
        assertTrue(saved().mkdirs());
        var blocker = new File(saved(), "blocked");
        assertTrue(blocker.createNewFile());
        return blocker;
    }

    @Test public void aStartThatCannotBeStoredSaysSo() throws Exception {
        load();
        var blocker = blockReplacement();
        turn(true);
        assertEquals("Recording started, but it may not survive closing X", ShadowToast.getTextOfLatestToast());
        assertTrue(get("saveQueued"));
        blocker.delete();
    }

    @Test public void aStopThatFailsAtTheFinalReplacementKeepsTheOldFileAndIsRetried() throws Exception {
        record();
        var working = FollowingJumpDiagnostics.replace;
        FollowingJumpDiagnostics.replace = (from, to) -> false;
        try {
            turn(false);
            assertTrue(String.valueOf(ShadowToast.getTextOfLatestToast()).startsWith("Stopped, but that was not saved"));
            assertTrue(get("saveQueued"));
            try (var input = new java.io.DataInputStream(new java.io.FileInputStream(saved()))) {
                input.readInt();
                assertTrue(input.readBoolean()); // the earlier "on" file is still whole
            }
        } finally {
            FollowingJumpDiagnostics.replace = working;
        }
        Thread.sleep(6_000); // the scheduled retry
        drain();
        restart();
        load();
        assertFalse(get("on"));
        assertTrue(FollowingJumpDiagnostics.report().contains("recording stopped"));
    }

    @Test public void deepSleepIsNotAClockChange() throws Exception {
        record();
        frame(2);
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1)); // uptime stands still, elapsed time does not
        frame(3);
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertFalse(FollowingJumpDiagnostics.report().contains("phone clock changed"));
    }

    @Test public void aClockSetForwardIsNoted() throws Exception {
        record();
        frame(2);
        wallShift += 3_600_000L;
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertTrue(FollowingJumpDiagnostics.report().contains("phone clock changed"));
    }

    @Test public void aCorrectionDuringSleepIsStillNoted() throws Exception {
        record();
        frame(2);
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1));
        wallShift -= 3_600_000L; // same wall reading as before the sleep
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        assertTrue(FollowingJumpDiagnostics.report().contains("phone clock changed"));
    }

    @Test public void aClockSetBackKeepsOrderAndIsNoted() throws Exception {
        record();
        frame(2);
        frame(3); // held
        wallShift -= 3_600_000L; // the clock is corrected back an hour
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        String report = FollowingJumpDiagnostics.report();
        int held = report.indexOf("rows 3..6"), note = report.indexOf("phone clock changed"), tap = report.indexOf("GAP tapped");
        assertTrue(report, held > 0 && held < note && note < tap);
    }

    @Test public void oppositeScrollRequestsDoNotVanish() throws Exception {
        record();
        set("lastInputAt", android.os.SystemClock.elapsedRealtime());
        FollowingJumpDiagnostics.input(false, 9);
        FollowingJumpDiagnostics.input(false, -9);
        String report = FollowingJumpDiagnostics.report();
        assertTrue(report, report.contains("2 time(s) up to here: net 0px, 18px counting both directions"));
    }

    @Test public void aHeldPositionSurvivesAChangeAfterTheWindow() throws Exception {
        record();
        frame(2);
        frame(3); // held
        advance(250);
        frame(4);
        String report = FollowingJumpDiagnostics.report();
        int first = report.indexOf("rows 2..5"), held = report.indexOf("rows 3..6"), next = report.indexOf("rows 4..7");
        assertTrue(report, first > 0 && first < held && held < next);
    }

    @Test public void heldLinesAndTheLastScrollRequestStayInTimeOrder() throws Exception {
        record();
        frame(2);
        FollowingJumpDiagnostics.input(false, 10);
        advance(5);
        frame(3); // held
        advance(5);
        FollowingJumpDiagnostics.input(false, 7); // inside the 250 ms window
        advance(5);
        FollowingJumpDiagnostics.gapEvent("FOLLOWING", 7);
        FollowingJumpDiagnostics.input(false, 5);
        turn(false);
        String report = FollowingJumpDiagnostics.report();
        int held = report.indexOf("rows 3..6"), asked = report.indexOf("net 7px");
        int tap = report.indexOf("GAP tapped"), tail = report.indexOf("net 5px");
        assertTrue(report, held > 0 && held < asked && asked < tap && tap < tail);
        assertTrue(tail < report.indexOf("recording stopped"));
    }

    @Test public void heldSamplesAndRestoredLinesGetAWriteScheduled() throws Exception {
        record();
        frame(2);
        set("saveQueued", false);
        frame(3); // held by the sampling interval
        assertTrue(get("saveQueued"));
        assertTrue(save());
        restart();
        load();
        assertTrue(get("saveQueued"));
    }

    @Test public void onlyFollowingIsRecorded() throws Exception {
        record();
        int before = lines();
        String name = FakeRepository.class.getName();
        FollowingJumpDiagnostics.resume("FOR_YOU");
        FollowingJumpDiagnostics.gapEvent("FOR_YOU", 7);
        FollowingJumpDiagnostics.repository(new FakeRepository(TimelineKind.FOR_YOU), RequestKind.GAP, name, "type");
        assertEquals(before, lines());
        FollowingJumpDiagnostics.repository(new FakeRepository(TimelineKind.FOLLOWING), RequestKind.PULL_TO_REFRESH, name, "type");
        assertTrue(FollowingJumpDiagnostics.report().contains("REQUEST PULL_TO_REFRESH"));
    }

    /** A media store that refuses the file, so the failure does not depend on the test machine. */
    public static class RefusingMediaStore extends android.content.ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public android.database.Cursor query(android.net.Uri u, String[] p, String s, String[] a, String o) { return null; }
        @Override public String getType(android.net.Uri u) { return null; }
        @Override public android.net.Uri insert(android.net.Uri u, android.content.ContentValues v) { return null; }
        @Override public int delete(android.net.Uri u, String s, String[] a) { return 0; }
        @Override public int update(android.net.Uri u, android.content.ContentValues v, String s, String[] a) { return 0; }
    }

    @Test public void aFailedDownloadChangesNothing() throws Exception {
        org.robolectric.Robolectric.setupContentProvider(RefusingMediaStore.class, "media");
        record();
        export();
        assertEquals("Could not save to Downloads. Try again.", ShadowToast.getTextOfLatestToast());
        assertTrue(get("on"));
        assertFalse(get("exporting"));
    }
}

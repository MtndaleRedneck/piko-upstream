package app.morphe.extension.newx.timeline;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;

import app.morphe.extension.crimera.settings.SettingsActionHandler;
import app.morphe.extension.shared.Utils;

/**
 * Opt-in diagnostic only. It observes and never decides anything. Lines hold positions, counts,
 * request kinds and timing. Rows are numbered in the order first seen; post keys stay in memory.
 *
 * <p>One ring of lines and one lock. The on/off flag changes only under that lock, in the same place
 * lines are admitted, and is stored in the same file as the ring. All file work runs on one worker.
 */
public final class FollowingJumpDiagnostics implements SettingsActionHandler {
    private static final long SAMPLE_MS = 200;
    private static final long SAVE_DELAY_MS = 5_000;
    private static final int MAX_LINES = 8_000;
    private static final int MAX_ROWS = 4_000;
    private static final int MAGIC = 0x504a4437;

    private static final ScheduledThreadPoolExecutor WORK = new ScheduledThreadPoolExecutor(1);
    private static final Object LOCK = new Object();
    private static final AtomicLong arrivals = new AtomicLong();
    private static volatile Method repoKind;
    /** The final step of a save; replaceable so a test can make exactly that step fail. */
    static volatile BiPredicate<File, File> replace = File::renameTo;

    // Everything below is guarded by LOCK.
    private static final ArrayDeque<Entry> RING = new ArrayDeque<>();
    /** Events seen before the stored state is known; kept only if it says recording is on. */
    private static final ArrayDeque<Entry> EARLY = new ArrayDeque<>();
    private static final Map<Object, Integer> ROWS = new LinkedHashMap<>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Object, Integer> eldest) { return size() > MAX_ROWS; }
    };
    private static boolean loaded;
    private static boolean unreadable;
    private static boolean on;
    private static boolean loadQueued;
    private static boolean saveQueued;
    private static boolean exporting;
    private static int interval;
    private static int nextRow;
    private static long dropped;
    private static long earlyDropped;
    private static Sample frames = new Sample();
    private static Sample bars = new Sample();
    private static String lastTab = "";
    private static long lastInputAt;
    /** Wall time minus monotonic time, to notice that the phone's clock was changed. */
    private static long clockOffset;
    /** Replaceable so a test can move the wall clock. */
    static volatile LongSupplier wall = System::currentTimeMillis;
    private static long inputAt;
    private static long inputOrder;
    private static int inputSteps;
    private static float inputGross;
    private static float inputTotal;

    /** order breaks ties between lines seen in the same millisecond; it is not stored. */
    private record Entry(long at, String text, long order) {
        Entry(long at, String text) {
            this(at, text, arrivals.incrementAndGet());
        }
    }

    /** At most one line per SAMPLE_MS; the last change is held so a gesture's end is never lost. */
    private static final class Sample {
        String text = "";
        long at;
        Entry held;
        long heldTick;
    }

    private static boolean following(String timeline) {
        return "FOLLOWING".equals(timeline) || "RANKED_FOLLOWING".equals(timeline);
    }

    /** Caller holds LOCK. Never touches storage; a first call only queues the read. */
    private static boolean listening() {
        if (loaded) return on;
        if (unreadable) return false;
        if (!loadQueued) {
            Context context = Utils.getContext();
            if (context == null) return false;
            loadQueued = true;
            WORK.execute(() -> load(context));
        }
        return true;
    }

    private static File logFile(Context context) {
        return new File(context.getNoBackupFilesDir(), "piko-following-jump-v1");
    }

    /** Worker only. A file that cannot be read is left alone, never deleted or written over. */
    private static void load(Context context) {
        synchronized (LOCK) {
            if (loaded) return;
        }
        File file = logFile(context);
        var stored = new ArrayList<Entry>();
        boolean storedOn = false, failed = false;
        long lost = 0;
        try (var input = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (input.readInt() != MAGIC) throw new IOException("format");
            storedOn = input.readBoolean();
            lost = input.readLong();
            int size = input.readInt();
            if (size < 0 || size > MAX_LINES) throw new IOException("size");
            for (int i = 0; i < size; i++) stored.add(new Entry(input.readLong(), input.readUTF()));
        } catch (IOException | RuntimeException ignored) {
            // Only a confirmed absence counts as "no log yet"; anything uncertain is left alone.
            failed = !Files.notExists(file.toPath());
        }
        synchronized (LOCK) {
            loadQueued = false;
            unreadable = failed;
            if (!failed) {
                loaded = true;
                on = storedOn;
                dropped = lost;
                for (Entry entry : stored) append(entry);
                if (on) {
                    append(new Entry(EARLY.isEmpty() ? System.currentTimeMillis() : EARLY.peekFirst().at,
                            "app restarted (post numbers start over)"));
                    dropped += earlyDropped;
                    for (Entry entry : EARLY) append(entry);
                    saveSoon();
                }
            }
            if (!on) {
                // A sample held from before the stored state was known must not surface later.
                frames = new Sample();
                bars = new Sample();
                clearInput();
            }
            EARLY.clear();
            earlyDropped = 0;
        }
    }

    /** Worker only. Writes the flag and the ring as they are now. */
    private static boolean save(Context context) {
        boolean storedOn;
        long lost;
        List<Entry> lines;
        synchronized (LOCK) {
            if (!loaded) return false;
            flush();
            storedOn = on;
            lost = dropped;
            lines = new ArrayList<>(RING);
        }
        // Written aside, synced, then renamed over the log, so every failing step is seen.
        File file = logFile(context);
        File next = new File(file.getPath() + ".tmp");
        try {
            try (var output = new FileOutputStream(next);
                 var data = new DataOutputStream(new BufferedOutputStream(output))) {
                data.writeInt(MAGIC);
                data.writeBoolean(storedOn);
                data.writeLong(lost);
                data.writeInt(lines.size());
                for (Entry entry : lines) {
                    data.writeLong(entry.at);
                    data.writeUTF(entry.text);
                }
                data.flush();
                output.getFD().sync();
            }
            return replace.test(next, file);
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /** Caller holds LOCK. */
    private static void saveSoon() {
        Context context = Utils.getContext();
        if (saveQueued || context == null) return;
        saveQueued = true;
        WORK.schedule(() -> {
            synchronized (LOCK) { saveQueued = false; }
            if (!save(context)) retrySave();
        }, SAVE_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    /** A failed write leaves memory ahead of the file, so try again. */
    private static void retrySave() {
        synchronized (LOCK) {
            if (loaded) saveSoon();
        }
    }

    /** Caller holds LOCK. */
    private static void append(Entry entry) {
        if (RING.size() >= MAX_LINES) {
            RING.removeFirst();
            dropped++;
        }
        RING.addLast(entry);
    }

    /** Caller holds LOCK, after listening() said yes. Anything still pending is older, so it goes first. */
    private static void admit(Entry entry) {
        flush();
        store(entry);
    }

    /** Caller holds LOCK. */
    private static void store(Entry entry) {
        if (loaded) {
            append(entry);
            saveSoon();
        } else {
            // Same rule as the ring: the newest lines win, and what falls out is counted.
            if (EARLY.size() >= MAX_LINES) {
                EARLY.removeFirst();
                earlyDropped++;
            }
            EARLY.addLast(entry);
        }
    }

    /** Caller holds LOCK. */
    private static void clearInput() {
        inputTotal = 0;
        inputGross = 0;
        inputSteps = 0;
    }

    /** Caller holds LOCK. Stores held samples and the unwritten scroll requests, oldest first. */
    private static void flush() {
        var pending = new ArrayList<Entry>(3);
        if (inputSteps != 0) {
            pending.add(new Entry(inputAt, "touch/fling scroll asked " + inputSteps + " time(s) up to here: net "
                    + Math.round(inputTotal) + "px, " + Math.round(inputGross)
                    + "px counting both directions (it may not have moved)", inputOrder));
            clearInput();
        }
        for (Sample sample : new Sample[]{frames, bars}) {
            if (sample.held == null) continue;
            sample.at = sample.heldTick;
            pending.add(sample.held);
            sample.held = null;
        }
        pending.sort(Comparator.comparingLong(Entry::order)); // arrival order, never wall time
        for (Entry entry : pending) store(entry);
    }

    /** Milliseconds since boot including sleep, for every limit and window. Wall time is only what gets printed. */
    private static long ticks() {
        return SystemClock.elapsedRealtime();
    }

    /** Caller holds LOCK. */
    private static void noteClock() {
        long offset = wall.getAsLong() - ticks();
        boolean changed = clockOffset != 0 && Math.abs(offset - clockOffset) > 2_000;
        clockOffset = offset;
        if (changed) {
            admit(new Entry(System.currentTimeMillis(),
                    "phone clock changed; times from here use the new clock, line order is still true"));
        }
    }

    /** Caller holds LOCK, after listening() said yes. */
    private static void sample(Sample sample, String text) {
        if (text.equals(sample.text)) return;
        sample.text = text;
        noteClock();
        long now = ticks();
        if (now - sample.at >= SAMPLE_MS) {
            admit(new Entry(System.currentTimeMillis(), text)); // stores a still-held change first
            sample.at = now;
        } else {
            sample.held = new Entry(System.currentTimeMillis(), text);
            sample.heldTick = now;
            if (loaded) saveSoon();
        }
    }

    /** Caller holds LOCK, after listening() said yes. Actions keep the latest positions ahead of them. */
    private static void event(String text) {
        noteClock();
        admit(new Entry(System.currentTimeMillis(), text));
    }

    static void resume(String timeline) {
        try {
            if (timeline == null) return;
            synchronized (LOCK) {
                if (!following(timeline)) {
                    // Nothing about other timelines is kept; the next Following bind starts afresh.
                    lastTab = "";
                    return;
                }
                if (!listening() || timeline.equals(lastTab)) return;
                lastTab = timeline;
                frames.text = bars.text = "";
                event("tab " + timeline);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Diagnostics must never interfere with the feature that calls them.
        }
    }

    static void repository(Object repo, Object request, String repoName, String getter) {
        try {
            if (repo == null || getter.isEmpty() || !(request instanceof Enum<?> kind)
                    || !repo.getClass().getName().equals(repoName)) return;
            int started;
            synchronized (LOCK) {
                if (!listening()) return;
                started = interval;
            }
            Method method = repoKind;
            if (method == null || method.getDeclaringClass() != repo.getClass()) {
                method = repo.getClass().getMethod(getter);
                if (!method.getReturnType().isEnum()) return;
                repoKind = method;
            }
            if (method.invoke(repo) instanceof Enum<?> tab && following(tab.name())) {
                synchronized (LOCK) {
                    if (listening() && started == interval) event("REQUEST " + kind.name());
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // A missing or changed native accessor only makes the event unobservable.
        }
    }

    static void gapDropped(String timeline, String reason) {
        try {
            if (!following(timeline)) return;
            synchronized (LOCK) {
                if (listening()) event("GAP saved spot not used: " + reason);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Never break gap handling.
        }
    }

    static void gapEvent(String timeline, int stage) {
        try {
            if (!following(timeline)) return;
            synchronized (LOCK) {
                if (!listening()) return;
                event(switch (stage) {
                    case 6 -> "GAP saved position set before layout (result not checked)";
                    case 7 -> "GAP tapped by you";
                    case 8 -> "GAP automatic open attempted";
                    default -> "GAP anchor captured";
                });
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Never break gap handling.
        }
    }

    static void frame(int first, int firstPx, Object firstKey, int last, Object lastKey, int total, int content,
                      int start, int end, TimelineThumbGeometry.Metrics list, TimelineThumbGeometry.Metrics thumb) {
        try {
            synchronized (LOCK) {
                if (!listening()) return;
                sample(frames, "list rows " + first + ".." + last + " of " + content + " (+" + (total - content)
                        + " non-post) top=post#" + row(firstKey) + "@" + firstPx + "px bottom=post#" + row(lastKey)
                        + " view=" + start + ".." + end + " position=" + numbers(list) + " scrollbar=" + numbers(thumb));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Never break scrollbar drawing.
        }
    }

    private static String numbers(TimelineThumbGeometry.Metrics m) {
        return m == null ? "none" : m.offset + "+" + m.extent + "/" + m.range;
    }

    /** Caller holds LOCK. */
    private static int row(Object key) {
        if (key == null) return 0;
        Integer known = ROWS.get(key);
        if (known == null) ROWS.put(key, known = ++nextRow);
        return known;
    }

    /** The scrollbar rectangle Android just asked the thumb to paint, in window-root pixels. */
    static void drawn(int top, int bottom, int left, int right, int trackTop, int trackBottom, int alpha) {
        try {
            synchronized (LOCK) {
                if (!listening()) return;
                sample(bars, "scrollbar drawn y=" + top + ".." + bottom + " x=" + left + ".." + right
                        + " track=" + trackTop + ".." + trackBottom
                        + (alpha >= 250 ? "" : alpha <= 0 ? " invisible" : " fading"));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Never break scrollbar drawing.
        }
    }

    static void hidden() {
        try {
            synchronized (LOCK) {
                if (listening()) sample(bars, "scrollbar hidden");
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Never break scrollbar drawing.
        }
    }

    /** A finger or fling scroll delta, or a jump requested by the app itself. */
    static void input(boolean programmatic, float delta) {
        try {
            synchronized (LOCK) {
                if (!listening()) return;
                if (programmatic) {
                    event("APP asked the list to jump to a row");
                    return;
                }
                noteClock();
                inputTotal += delta;
                inputGross += Math.abs(delta);
                inputSteps++;
                inputAt = System.currentTimeMillis();
                inputOrder = arrivals.incrementAndGet();
                long now = ticks();
                if (now - lastInputAt < 250) {
                    if (loaded) saveSoon();
                    return;
                }
                lastInputAt = now;
                flush();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Never change the native scroll result.
        }
    }

    private static String coverage() {
        return TimelineGapBridge.refreshObservable() ? ""
                : "On this X version the type of each refresh or gap request can't be recorded; recognized taps and gap steps still may be. ";
    }

    @Override public void run(Activity activity) {
        Context context = activity.getApplicationContext();
        WORK.execute(() -> {
            load(context);
            activity.runOnUiThread(() -> show(activity));
        });
    }

    private static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        boolean recording, broken;
        synchronized (LOCK) {
            recording = loaded && on;
            broken = unreadable;
        }
        var dialog = new AlertDialog.Builder(activity).setTitle("Following jump recorder")
                .setNegativeButton("Cancel", null);
        if (recording) {
            dialog.setMessage(coverage() + "Recording is on. Right after Following jumps, come here and tap Save report; it goes to your Downloads folder. Stop keeps the log.")
                    .setPositiveButton("Save report", (d, b) -> export(activity))
                    .setNeutralButton("Stop", (d, b) -> turn(activity, false));
        } else {
            dialog.setMessage(coverage() + (broken
                            ? "The saved log could not be read. Try again later, or start a new recording, which replaces it. "
                            : "")
                            + "Keep Restore scrollbar turned on. Records list and scrollbar positions, scrolling, refresh and gap actions and their timing, plus your screen size, density and Android version. Fast position changes are sampled, so some in-between ones are skipped. No post text, links or account details. The log stays on this phone and newer lines push out the oldest.")
                    .setPositiveButton("Start recording", (d, b) -> turn(activity, true))
                    .setNeutralButton("Save report", (d, b) -> export(activity));
        }
        dialog.show();
    }

    /** Start or Stop. Takes effect at the tap, under the same lock that admits lines. */
    private static void turn(Activity activity, boolean start) {
        Context context = activity.getApplicationContext();
        var screen = activity.getResources().getDisplayMetrics();
        synchronized (LOCK) {
            if (!loaded && !(start && unreadable)) return;
            if (loaded) flush();
            loaded = true;
            unreadable = false;
            on = start;
            interval++;
            frames = new Sample();
            bars = new Sample();
            lastTab = "";
            clearInput();
            append(new Entry(System.currentTimeMillis(), start
                    ? "recording started, screen " + screen.widthPixels + "x" + screen.heightPixels + " density "
                    + screen.density + " Android " + Build.VERSION.RELEASE
                    : "recording stopped"));
        }
        WORK.execute(() -> {
            boolean stored = save(context);
            if (!stored) retrySave();
            toast(activity, start
                    ? stored ? "Recording started" : "Recording started, but it may not survive closing X"
                    : stored ? "Recording stopped" : "Stopped, but that was not saved. If recording is on after X restarts, tap Stop again.");
        });
    }

    private static void export(Activity activity) {
        Context context = activity.getApplicationContext();
        synchronized (LOCK) {
            if (exporting) return;
            exporting = true;
        }
        WORK.execute(() -> {
            try {
                String name = "piko-jump-report-"
                        + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
                toast(activity, writeDownload(context, name, report())
                        ? "Saved to Downloads: " + name
                        : "Could not save to Downloads. Try again.");
            } finally {
                synchronized (LOCK) { exporting = false; }
            }
        });
    }

    static String report() {
        long lost;
        boolean broken;
        List<Entry> lines;
        synchronized (LOCK) {
            if (loaded) flush();
            broken = unreadable;
            lost = dropped;
            lines = new ArrayList<>(RING);
        }
        var clock = new SimpleDateFormat("EEE HH:mm:ss.SSS", Locale.US);
        var out = new StringBuilder("Following jump report v3\n" + coverage()
                + "px are screen pixels; position and scrollbar are offset+length/total estimates over loaded rows.\n"
                + "'drawn' is what the app asked Android to paint; a scroll 'asked' of the list may not have moved it. Positions are sampled about every 0.2s, so in-between changes can be skipped. Lines are observations, not proof of cause.\n");
        if (lost > 0) out.append(lost).append(" oldest lines were dropped to stay within the limit.\n");
        if (broken) out.append("The saved log could not be read, so its lines are missing here.\n");
        else if (lines.isEmpty()) out.append("Nothing has been recorded yet.\n");
        out.append('\n');
        for (Entry e : lines) out.append(clock.format(new Date(e.at))).append(' ').append(e.text).append('\n');
        return out.toString();
    }

    private static boolean writeDownload(Context context, String name, String text) {
        ContentResolver resolver = context.getContentResolver();
        Uri uri = null;
        try {
            var values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
            if (uri == null) return false;
            try (OutputStream output = resolver.openOutputStream(uri, "w")) {
                if (output == null) throw new IOException("no stream");
                output.write(text.getBytes(StandardCharsets.UTF_8));
            }
            var done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, done, null, null) != 1) throw new IOException("not published");
            return true;
        } catch (IOException | RuntimeException ignored) {
            if (uri != null) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException alsoIgnored) { /* Nothing more to do. */ }
            }
            return false;
        }
    }

    private static void toast(Activity activity, String message) {
        activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
    }
}

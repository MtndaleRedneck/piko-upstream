package app.morphe.extension.newx.misc;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Process;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.crimera.settings.SettingsActionHandler;

/** One opt-in, bounded, local report. It does not change how Android handles the crash. */
public final class StartupCrashReport implements Thread.UncaughtExceptionHandler {
    private static final String REPORT_NAME = "piko-startup-crash.txt";
    private static final String TRUNCATED = "[Report truncated]\n";
    private static final String OMITTED = "[symbol omitted]";
    private static final int MAX_BYTES = 96 * 1024;
    private static final int SAVE_REQUEST = 0x5352;
    private static final int MAX_CAUSES = 12;
    private static final long CAPTURE_WINDOW_MS = 30_000;
    private static final long MAX_REPORT_AGE_MS = 24 * 60 * 60 * 1000L;

    private final Thread.UncaughtExceptionHandler previous;
    private final AtomicFile report;
    private final long openedAt;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private static volatile StartupCrashReport installed;

    private StartupCrashReport(AtomicFile report, Thread.UncaughtExceptionHandler previous, long openedAt) {
        this.report = report;
        this.previous = previous;
        this.openedAt = openedAt;
    }

    public static synchronized void install(Context context) {
        if (installed != null) return;
        try {
            if (Process.isIsolated() || !context.getPackageName().equals(Application.getProcessName())) return;
            Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            // Don't install if there is no existing Android handler to pass the failure to.
            if (previous == null || previous instanceof StartupCrashReport) return;
            AtomicFile file = reportFile(context);
            StartupCrashReport handler = new StartupCrashReport(file, previous, SystemClock.elapsedRealtime());
            Thread.setDefaultUncaughtExceptionHandler(handler);
            installed = handler;
            // Keep a recent report for recovery. An older one is removed on the next eligible launch or save.
            try (FileInputStream ignored = openRetainedReport(file)) {
                // Reading the private AtomicFile restores any previous complete copy before checking age.
            } catch (IOException | SecurityException ignored) {
                // Diagnostics must never prevent initialization.
            }
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (Throwable ignored) {
            // A failed diagnostic install must not strand the host application.
        }
    }

    public static void completeStartup() {
        StartupCrashReport handler = installed;
        if (handler != null) handler.open.set(false);
        // Leave the inert forwarding wrapper in place. Replacing the process-wide handler here
        // could overwrite another handler installed by the app or an independent patch.
    }

    @Override
    public void uncaughtException(Thread thread, Throwable failure) {
        try {
            long sinceOpen = SystemClock.elapsedRealtime() - openedAt;
            if (sinceOpen >= 0 && sinceOpen < CAPTURE_WINDOW_MS && open.compareAndSet(true, false)) {
                byte[] contents = format(failure).getBytes(StandardCharsets.US_ASCII);
                synchronized (StartupCrashReport.class) {
                    FileOutputStream output = report.startWrite();
                    boolean committed = false;
                    try {
                        output.write(contents);
                        report.finishWrite(output);
                        committed = true;
                    } finally {
                        if (!committed) report.failWrite(output);
                    }
                }
            }
        } catch (Throwable ignored) {
            // Report writing is best effort. Pass the original uncaught failure unchanged.
        } finally {
            previous.uncaughtException(thread, failure);
        }
    }

    static String format(Throwable failure) {
        StringBuilder result = new StringBuilder("Piko startup crash report\nIncludes exception types and stack symbols; exception messages and file names are omitted.\n\n");
        IdentityHashMap<Throwable, Boolean> seen = new IdentityHashMap<>();
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
            if (seen.put(cause, Boolean.TRUE) != null) {
                append(result, "[Cause cycle omitted]\n");
                return result.toString();
            }
            String title = (depth == 0 ? "Exception: " : "Caused by: ") + symbol(cause.getClass().getName(), false);
            String hint = hint(cause);
            if (!append(result, title + (hint == null ? "" : " [" + hint + "]") + '\n')) return result.toString();
            for (StackTraceElement frame : cause.getStackTrace()) {
                String position = frame.isNativeMethod() ? "Native Method" :
                        frame.getLineNumber() >= 0 ? "Line " + frame.getLineNumber() : "Unknown Source";
                // File names can come from manually forged stack frames. Class/method and line
                // number locate a real app frame without copying an arbitrary file name.
                if (!append(result, "  at " + symbol(frame.getClassName(), false) + '.'
                        + symbol(frame.getMethodName(), true) + '(' + position + ")\n")) return result.toString();
            }
            cause = cause.getCause();
        }
        if (cause != null) append(result, "[More causes omitted]\n");
        return result.toString();
    }

    private static boolean append(StringBuilder report, String line) {
        if (line.length() + report.length() + TRUNCATED.length() <= MAX_BYTES) {
            report.append(line);
            return true;
        }
        report.append(TRUNCATED);
        return false;
    }

    private static String symbol(String value, boolean method) {
        if (method && ("<init>".equals(value) || "<clinit>".equals(value))) return value;
        if (value == null || value.isEmpty() || value.length() > 256) return OMITTED;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                    || c == '_' || c == '$' || c == '-' || !method && c == '.')) return OMITTED;
        }
        return value;
    }

    private static String hint(Throwable failure) {
        if (failure instanceof NoSuchFieldError) return "Field linkage failed";
        if (failure instanceof NoSuchMethodError) return "Method linkage failed";
        if (failure instanceof VerifyError) return "Bytecode verification failed";
        if (failure instanceof NoClassDefFoundError) return "Class linkage failed";
        if (failure instanceof ExceptionInInitializerError) return "Class initialization failed";
        if (failure instanceof IllegalAccessError) return "Access check failed";
        if (failure instanceof UnsatisfiedLinkError) return "Native linkage failed";
        return null;
    }

    private static AtomicFile reportFile(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), REPORT_NAME));
    }

    private static synchronized FileInputStream openRetainedReport(AtomicFile file) throws IOException {
        FileInputStream input = file.openRead();
        long modified = file.getBaseFile().lastModified();
        long now = System.currentTimeMillis();
        if (modified <= 0 || modified > now || now - modified >= MAX_REPORT_AGE_MS) {
            try {
                input.close();
            } finally {
                file.delete();
            }
            throw new FileNotFoundException("No current startup report");
        }
        return input;
    }

    public static final class SaveAction implements SettingsActionHandler {
        @Override
        public void run(Activity activity) {
            try (FileInputStream ignored = openRetainedReport(reportFile(activity))) {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TITLE, REPORT_NAME);
                activity.startActivityForResult(intent, SAVE_REQUEST);
            } catch (FileNotFoundException ignored) {
                toast(activity, "No startup crash report saved.");
            } catch (Exception ignored) {
                toast(activity, "Couldn't open the startup crash report.");
            }
        }
    }

    public static boolean handleActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != SAVE_REQUEST) return false;
        if (resultCode != Activity.RESULT_OK) return true;
        Uri destination = data == null ? null : data.getData();
        if (destination == null || !"content".equals(destination.getScheme())) {
            toast(activity, "No save location chosen.");
            return true;
        }
        try (FileInputStream input = openRetainedReport(reportFile(activity))) {
            byte[] contents = new byte[MAX_BYTES + 1];
            int length = 0;
            for (int count; length < contents.length && (count = input.read(contents, length, contents.length - length)) > 0;) {
                length += count;
            }
            if (length > MAX_BYTES) throw new IOException("Oversize report");
            // Don't truncate the chosen document until the private source has passed its bounds check.
            try (OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
                if (output == null) throw new IOException("No output stream");
                output.write(contents, 0, length);
                output.flush();
            }
        } catch (Exception ignored) {
            toast(activity, "Couldn't save the startup crash report.");
            return true;
        }
        toast(activity, "Startup crash report saved.");
        return true;
    }

    private static void toast(Activity activity, String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
}

package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.util.Log;
import java.util.concurrent.*;

/**
 * JobScheduler: SMS sync, backups, smart alerts. WorkManager: periodic widget refresh.
 * This bounded lane: short receiver, billing and PIN work. SMS jobs use their own serial lane.
 * Rejection is returned to the caller so broadcast/service lifetimes can always be completed.
 */
final class AppTasks {
    private static final ThreadPoolExecutor EXECUTOR = new ThreadPoolExecutor(2, 2, 30,
        TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), Executors.defaultThreadFactory());
    private static final ThreadPoolExecutor JOB_EXECUTOR = new ThreadPoolExecutor(1, 1, 30,
        TimeUnit.SECONDS, new ArrayBlockingQueue<>(16), Executors.defaultThreadFactory());
    static boolean execute(Runnable task) {
        try { EXECUTOR.execute(task); return true; }
        catch (RejectedExecutionException busy) { SafeLog.failure("background-capacity", busy); return false; }
    }
    static boolean executeBackgroundJob(Runnable task) {
        try { JOB_EXECUTOR.execute(task); return true; }
        catch (RejectedExecutionException busy) { SafeLog.failure("job-capacity", busy); return false; }
    }
}

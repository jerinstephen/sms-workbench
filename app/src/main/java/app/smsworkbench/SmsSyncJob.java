package app.smsworkbench;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import java.util.concurrent.*;

/** JobScheduler owns retries; one process-wide lane serializes stopped/restarted services. */
public final class SmsSyncJob extends JobService {
    private static final int ID = 31982;
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 30,
        TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), Executors.defaultThreadFactory());
    private FutureTask<Void> running;
    private long generation;

    static void schedule(Context context) {
        var scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(ID) != null) return;
        scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, SmsSyncJob.class))
            .setMinimumLatency(1500).setOverrideDeadline(8000).build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        final long run = ++generation; // Lifecycle and completion callbacks run on the main thread.
        if (running != null) running.cancel(true);
        WORKER.purge();
        running = new FutureTask<>(() -> {
            boolean retry = false;
            try {
                new WorkbenchStore(this).syncNewSms();
                if (BuildConfig.DEBUG) android.util.Log.i("SmsWorkbenchReview", "PASS SmsSyncJob completed sync");
                if (!Thread.currentThread().isInterrupted()) SmartAlerts.refreshIfDue(this);
            } catch (Exception unavailable) { retry = true; }
            final boolean needsRetry = retry;
            new android.os.Handler(getMainLooper()).post(() -> {
                if (generation == run && running != null && !running.isCancelled()) {
                    running = null;
                    jobFinished(params, needsRetry);
                }
            });
            return null;
        });
        try { WORKER.execute(running); }
        catch (RejectedExecutionException busy) {
            running.cancel(false);
            running = null;
            jobFinished(params, true);
        }
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        ++generation;
        if (running != null) running.cancel(true);
        running = null;
        WORKER.purge();
        return true;
    }
}

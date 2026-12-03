package app.smsworkbench;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;

/** One scheduled sync; stopped reads are interrupted and checkpoint writes are transactional. */
public final class SmsSyncJob extends JobService {
    private static final int ID = 31982;
    private Thread running;
    static void schedule(Context context) {
        var scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(ID) != null) return;
        scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, SmsSyncJob.class))
            .setMinimumLatency(1500).setOverrideDeadline(8000).build());
    }
    @Override public boolean onStartJob(JobParameters params) {
        Thread task = new Thread(() -> {
            boolean retry = false;
            try { new WorkbenchStore(this).syncNewSms(); SmartAlerts.refreshIfDue(this); }
            catch (Exception unavailable) { retry = true; }
            final boolean needsRetry = retry;
            final Thread completed = Thread.currentThread();
            new android.os.Handler(getMainLooper()).post(() -> {
                if (running == completed) {
                    running = null;
                    jobFinished(params, needsRetry);
                }
            });
        }, "sms-incremental-sync");
        running = task;
        task.start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {
        if (running != null) running.interrupt();
        running = null;
        return true;
    }
}

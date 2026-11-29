package app.smsworkbench;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;

public final class SmsSyncJob extends JobService {
    static void schedule(Context context) {
        var scheduler = context.getSystemService(JobScheduler.class);
        scheduler.schedule(new JobInfo.Builder(31982,new ComponentName(context,SmsSyncJob.class))
            .setMinimumLatency(1500).setOverrideDeadline(8000).build());
    }
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean retry = false;
            try { new WorkbenchStore(this).syncNewSms(); SmartAlerts.refresh(this); }
            catch (Exception unavailable) { retry = true; }
            jobFinished(params,retry);
        },"sms-incremental-sync").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }
}

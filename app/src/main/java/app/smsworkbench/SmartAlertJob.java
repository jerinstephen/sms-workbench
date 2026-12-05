package app.smsworkbench;

import android.app.job.*;
import android.content.*;

/** Android may batch this periodic refresh while the phone is idle. */
public final class SmartAlertJob extends JobService {
    private static final int ID=31983;
    static void schedule(Context context) {
        var prefs=new NotificationPreferences(context);
        var scheduler=context.getSystemService(JobScheduler.class);
        if(!prefs.enabled("Smart") && !prefs.enabled("Trips") && !prefs.enabled("Weekly")) { scheduler.cancel(ID); return; }
        if(scheduler.getPendingJob(ID)!=null) return;
        scheduler.schedule(new JobInfo.Builder(ID,new ComponentName(context,SmartAlertJob.class))
            .setPersisted(true).setPeriodic(3_600_000L,900_000L).build());
    }
    private long generation;
    @Override public boolean onStartJob(JobParameters params) {
        long run = ++generation;
        if (!AppTasks.executeBackgroundJob(() -> {
            boolean retry=false;
            try { SmartAlerts.evaluate(this,new WorkbenchStore(this).readFinanceState().data()); }
            catch(Exception unavailable) { retry=true; }
            boolean needsRetry = retry;
            new android.os.Handler(getMainLooper()).post(() -> {
                if (generation == run) jobFinished(params, needsRetry);
            });
        })) jobFinished(params, true);
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { ++generation; return true; }
}

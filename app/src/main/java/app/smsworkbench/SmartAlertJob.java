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
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(()-> {
            boolean retry=false;
            try { SmartAlerts.evaluate(this,new WorkbenchStore(this).readFinanceState().data()); }
            catch(Exception unavailable) { retry=true; }
            jobFinished(params,retry);
        },"workbench-alert-job").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }
}

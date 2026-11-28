package app.smsworkbench;

import android.app.job.*;
import android.content.*;

public final class WidgetRefreshJob extends JobService {
    static void enqueue(Context context) {
        var job = new JobInfo.Builder(31983,new ComponentName(context,WidgetRefreshJob.class))
            .setOverrideDeadline(1000).build();
        context.getSystemService(JobScheduler.class).enqueue(job,new JobWorkItem(new Intent()));
    }

    private JobParameters active;

    @Override public boolean onStartJob(JobParameters params) {
        active = params;
        drain(params);
        return active == params;
    }

    private void drain(JobParameters params) {
        var items = new java.util.ArrayList<JobWorkItem>();
        JobWorkItem item;
        while ((item = params.dequeueWork()) != null) items.add(item);
        if (items.isEmpty()) {
            active = null;
            jobFinished(params,false);
            return;
        }
        SpendingWidget.refreshOnMain(this, () -> new android.os.Handler(getMainLooper()).post(() -> {
            if (active != params) return;
            for (var completed : items) params.completeWork(completed);
            drain(params);
        }));
    }

    @Override public boolean onStopJob(JobParameters params) {
        active = null;
        return true;
    }
}

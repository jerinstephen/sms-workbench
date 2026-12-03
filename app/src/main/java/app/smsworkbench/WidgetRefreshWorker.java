package app.smsworkbench;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Unique WorkManager job for hourly countdown updates and midnight daily-pace rollover snapshots. */
public final class WidgetRefreshWorker extends Worker {
    static final String KEY_MODE = "mode";
    static final String MODE_HOURLY = "hourly";
    static final String MODE_ROLLOVER = "rollover";

    public WidgetRefreshWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull @Override public Result doWork() {
        Context app = getApplicationContext();
        String mode = getInputData().getString(KEY_MODE);
        if (MODE_ROLLOVER.equals(mode)) {
            WidgetStateLoader.recordRolloverPaceSnapshots(app);
            WidgetUpdater.scheduleNextRollover(app);
        }
        WidgetUpdater.refreshBlocking(app);
        return Result.success();
    }
}

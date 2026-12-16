package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;

import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Central entry point refreshing placed Home Widgets via WidgetStateRepository and WorkManager. */
final class WidgetUpdater {
    private static final String WORK_HOURLY = "workbench_widget_hourly_refresh";
    private static final String WORK_ROLLOVER = "workbench_widget_midnight_rollover";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static volatile boolean scheduled;
    private static boolean queued;

    private WidgetUpdater() {}

    static synchronized void updateAll(Context context) {
        if (context == null || queued) return;
        Context app = context.getApplicationContext();
        queued = true;
        WORKER.execute(() -> {
            synchronized (WidgetUpdater.class) { queued = false; }
            ensureScheduled(app);
            refreshBlocking(app);
        });
    }

    static void onSystemBoundary(Context app, BroadcastReceiver.PendingResult pending) {
        WORKER.execute(() -> {
            try {
                scheduled = false;
                ensureScheduled(app);
                refreshBlocking(app);
            } finally {
                if (pending != null) pending.finish();
            }
        });
    }

    static void ensureScheduled(Context context) {
        Context app = context.getApplicationContext();
        if (scheduled) return;
        try {
            WorkManager wm = WorkManager.getInstance(app);
            PeriodicWorkRequest hourly = new PeriodicWorkRequest.Builder(WidgetRefreshWorker.class, 1, TimeUnit.HOURS)
                .setInputData(new Data.Builder().putString(WidgetRefreshWorker.KEY_MODE, WidgetRefreshWorker.MODE_HOURLY).build())
                .build();
            wm.enqueueUniquePeriodicWork(WORK_HOURLY, ExistingPeriodicWorkPolicy.KEEP, hourly);
            scheduleNextRollover(app);
            scheduled = true;
        } catch (IllegalStateException | SecurityException ignored) { /* Optional background scheduling can be unavailable; a later refresh retries. */
            // Avoid failing inside unit/Robolectric contexts without initialized WorkManager.
        }
    }

    static void scheduleNextRollover(Context context) {
        try {
            Context app = context.getApplicationContext();
            ZoneId zone = ZoneId.systemDefault();
            long now = System.currentTimeMillis();
            long nextMidnight = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 5_000L;
            long delayMs = Math.max(10_000L, nextMidnight - now);
            OneTimeWorkRequest rollover = new OneTimeWorkRequest.Builder(WidgetRefreshWorker.class)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(new Data.Builder().putString(WidgetRefreshWorker.KEY_MODE, WidgetRefreshWorker.MODE_ROLLOVER).build())
                .build();
            WorkManager.getInstance(app).enqueueUniqueWork(WORK_ROLLOVER, ExistingWorkPolicy.REPLACE, rollover);
        } catch (IllegalStateException | SecurityException ignored) { /* Optional background scheduling can be unavailable; a later refresh retries. */}
    }

    static void refreshBlocking(Context app) {
        var manager = AppWidgetManager.getInstance(app);
        if (manager == null) return;
        int[] ids = manager.getAppWidgetIds(new ComponentName(app, MoneyWidget.class));
        if (ids.length > 0) WidgetRenderer.publishMoney(app, manager, ids);
    }
}

package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Central entry point refreshing placed Home Widgets via WidgetStateRepository and WorkManager. */
final class WidgetUpdater {
    private static final String WORK_HOURLY = "workbench_widget_hourly_refresh";
    private static final String WORK_ROLLOVER = "workbench_widget_midnight_rollover";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean scheduled;
    private static final Object QUEUE_LOCK = new Object();
    private static final Set<WidgetType> PENDING_TYPES = EnumSet.noneOf(WidgetType.class);
    private static boolean pendingPlanForceRecompute;
    private static boolean workerRunning;

    private WidgetUpdater() {}

    static void updateAll(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        ensureScheduled(app);
        enqueue(app, EnumSet.allOf(WidgetType.class), false);
    }

    static void update(Context context, WidgetType... types) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        ensureScheduled(app);
        Set<WidgetType> filter = types == null || types.length == 0
            ? EnumSet.allOf(WidgetType.class)
            : EnumSet.of(types[0], types);
        enqueue(app, filter, false);
    }

    static void refreshCommitments(Context context, boolean forceRecompute) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        ensureScheduled(app);
        enqueue(app, EnumSet.of(WidgetType.PLAN_4X2), forceRecompute);
    }

    private static void enqueue(Context app, Set<WidgetType> types, boolean forcePlan) {
        boolean shouldSchedule;
        synchronized (QUEUE_LOCK) {
            PENDING_TYPES.addAll(types);
            if (forcePlan) pendingPlanForceRecompute = true;
            shouldSchedule = !workerRunning;
            if (shouldSchedule) workerRunning = true;
        }
        if (shouldSchedule) {
            WORKER.execute(() -> drainQueue(app));
        }
    }

    private static void drainQueue(Context app) {
        while (true) {
            Set<WidgetType> batch;
            boolean forcePlan;
            synchronized (QUEUE_LOCK) {
                if (PENDING_TYPES.isEmpty()) {
                    workerRunning = false;
                    return;
                }
                batch = EnumSet.copyOf(PENDING_TYPES);
                PENDING_TYPES.clear();
                forcePlan = pendingPlanForceRecompute;
                pendingPlanForceRecompute = false;
            }
            refreshFilteredBlocking(app, batch, forcePlan);
        }
    }

    static void onSystemBoundary(Context app, BroadcastReceiver.PendingResult pending) {
        WORKER.execute(() -> {
            try {
                scheduled = false;
                ensureScheduled(app);
                WidgetStateLoader.recordRolloverPaceSnapshots(app);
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
        refreshFilteredBlocking(app, EnumSet.allOf(WidgetType.class), false);
    }

    static void refreshFilteredBlocking(Context app, Set<WidgetType> filter) {
        refreshFilteredBlocking(app, filter, false);
    }

    static void refreshFilteredBlocking(Context app, Set<WidgetType> filter, boolean forcePlanRecompute) {
        AppWidgetManager manager = AppWidgetManager.getInstance(app);
        if (manager == null) return;
        if (filter != null && filter.size() == 1 && filter.contains(WidgetType.PLAN_4X2)) {
            int[] planIds = widgetIds(manager, app, MonthlyOutlookWidget.class);
            if (planIds.length > 0) {
                var state = WidgetStateLoader.loadPlanState(app, forcePlanRecompute);
                PlanWidgetRenderer.updateBalanceWidget(app, manager, state);
            }
            return;
        }
        if (forcePlanRecompute) CommitmentsRepository.invalidateMemory();
        // Pre-warm canonical repository state and record today's DailyPace snapshot on the worker thread.
        WidgetStateLoader.LoadedData loaded = WidgetStateLoader.load(app);
        PaceWidgetRenderer.updatePaceFamily(app, manager, loaded.states(), filter);
        NeedsYouWidgetRenderer.updateNeedsYou(app, manager, loaded.states(), filter);
        PauseWidgetRenderer.updatePauseFamily(app, manager, loaded.states(), filter);
        PlanWidgetRenderer.updatePlanFamily(app, manager, loaded.states(), filter);
        InsightsWidgetRenderer.updateInsightsFamily(app, manager, loaded, filter);
        WeekStreakWidgetRenderer.updateWeekStreak(app, manager, loaded.states(), filter);
        LogCashWidgetRenderer.updateLogCash(app, manager, loaded.states(), filter);
        SpendingWidget.refreshLegacyBlocking(app, loaded.store(), loaded.data(), loaded.input().histories());
    }

    static int[] widgetIds(AppWidgetManager manager, Context context, Class<?> provider) {
        if (manager == null) return new int[0];
        return manager.getAppWidgetIds(new ComponentName(context, provider));
    }
}

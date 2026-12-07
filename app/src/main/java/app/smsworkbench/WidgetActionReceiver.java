package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.time.ZoneId;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Handles idempotent one-tap widget mutations (Needs You flow classification, Waiting List Skip/Bought, Quick Cash)
 * on a background thread via goAsync(), then refreshes widgets and toasts feedback.
 */
public final class WidgetActionReceiver extends BroadcastReceiver {
    static final String ACTION_NEEDS_YOU_PRIMARY = "app.smsworkbench.WIDGET_NEEDS_YOU_PRIMARY";
    static final String ACTION_NEEDS_YOU_SECONDARY = "app.smsworkbench.WIDGET_NEEDS_YOU_SECONDARY";
    static final String ACTION_WAIT_SKIP = "app.smsworkbench.WIDGET_WAIT_SKIP";
    static final String ACTION_WAIT_BOUGHT = "app.smsworkbench.WIDGET_WAIT_BOUGHT";
    static final String ACTION_LOG_CASH = "app.smsworkbench.WIDGET_LOG_CASH";
    static final String ACTION_REFRESH_COMMITMENTS = "app.smsworkbench.WIDGET_REFRESH_COMMITMENTS";

    static final String EXTRA_FP = "fp";
    static final String EXTRA_PAIR_FP = "pair_fp";
    static final String EXTRA_KIND = "kind";
    static final String EXTRA_ID = "id";
    static final String EXTRA_AMOUNT_PAISE = "amount_paise";
    static final String EXTRA_LABEL = "label";

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        String action = intent.getAction();
        WORKER.execute(() -> {
            try {
                if (ACTION_REFRESH_COMMITMENTS.equals(action)) {
                    var manager = android.appwidget.AppWidgetManager.getInstance(app);
                    var state = WidgetStateLoader.loadPlanState(app, true);
                    PlanWidgetRenderer.updateBalanceWidget(app, manager, state);
                    if (!GateActivity.pinEnabled(app)) {
                        showToast(app, CommitmentsRepository.lastRefreshFailed()
                            ? "Refresh Failed; Kept Saved Balance"
                            : "Refreshed Balance After Commitments");
                    }
                    return;
                }
                // A widget may still hold a broadcast PendingIntent created before PIN setup.
                if (GateActivity.pinEnabled(app)) {
                    WidgetUpdater.updateAll(app);
                    showToast(app, "Unlock Workbench and tap the widget again");
                    return;
                }
                handleAction(app, action, intent);
            } finally {
                if (pending != null) pending.finish();
            }
        });
    }

    /** Only the PIN-gated activity may use this entry point while PIN protection is enabled. */
    static void handleAuthenticatedAction(Context app, Intent intent, Runnable finished) {
        WORKER.execute(() -> {
            try {
                handleAction(app, intent.getAction(), intent);
            } finally {
                MAIN.post(finished);
            }
        });
    }

    private static void handleAction(Context app, String action, Intent intent) {
        if (ACTION_NEEDS_YOU_PRIMARY.equals(action) || ACTION_NEEDS_YOU_SECONDARY.equals(action)) {
            boolean primary = ACTION_NEEDS_YOU_PRIMARY.equals(action);
            handleNeedsYou(app, primary, intent);
        } else if (ACTION_WAIT_SKIP.equals(action) || ACTION_WAIT_BOUGHT.equals(action)) {
            boolean skip = ACTION_WAIT_SKIP.equals(action);
            handleWaitItem(app, skip, intent.getStringExtra(EXTRA_ID));
        } else if (ACTION_LOG_CASH.equals(action)) {
            long amountPaise = intent.getLongExtra(EXTRA_AMOUNT_PAISE, 0L);
            String label = intent.getStringExtra(EXTRA_LABEL);
            handleLogCash(app, amountPaise, label);
        }
    }

    private static void handleNeedsYou(Context app, boolean primary, Intent intent) {
        String fp = intent.getStringExtra(EXTRA_FP);
        String pairFp = intent.getStringExtra(EXTRA_PAIR_FP);
        String kind = intent.getStringExtra(EXTRA_KIND);
        if (fp == null || fp.isEmpty()) {
            WidgetUpdater.updateAll(app);
            return;
        }
        try {
            var store = new WorkbenchStore(app);
            var state = store.readFinanceState();
            if (state == null || state.data() == null || state.data().inbox() == null) return;
            DailyLedger daily = state.data().daily() != null ? state.data().daily() : DailyLedger.EMPTY;
            if (NeedsYouResolver.isAlreadyResolved(daily, fp)) {
                WidgetUpdater.updateAll(app);
                return;
            }
            Ledger.Message target = null;
            for (var m : state.data().inbox().messages()) {
                if (fp.equals(m.fingerprint())) {
                    target = m;
                    break;
                }
            }
            if (target == null) {
                WidgetUpdater.updateAll(app);
                return;
            }

            FlowType chosenFlow;
            String appliedPair = null;
            String toastText;
            if (NeedsYouResolver.Kind.SUGGESTED_TRANSFER.name().equals(kind)) {
                chosenFlow = primary ? FlowType.TRANSFER : FlowType.SPEND;
                appliedPair = primary && pairFp != null && !pairFp.isEmpty() ? pairFp : null;
                toastText = primary ? "Marked as Transfer" : "Confirmed as Spending";
            } else if (NeedsYouResolver.Kind.UNLABELED_LARGE.name().equals(kind)) {
                chosenFlow = primary ? FlowType.EXCLUDED : FlowType.SPEND;
                toastText = primary ? "Marked as Not Spending" : "Confirmed as Spending";
            } else {
                chosenFlow = primary ? FlowType.NOT_ME : FlowType.SPEND;
                toastText = primary ? "Flagged as Not Mine" : "Confirmed as Spending";
            }

            store.applyFlowChange(Collections.singletonList(target), chosenFlow, appliedPair, null, ZoneId.systemDefault());
            WidgetUpdater.updateAll(app);
            showToast(app, toastText);
        } catch (Exception failure) { SafeLog.failure("WidgetActionReceiver-site-141", failure);
            WidgetUpdater.updateAll(app);
        }
    }

    private static void handleWaitItem(Context app, boolean skip, String id) {
        if (id == null || id.isEmpty()) {
            WidgetUpdater.updateAll(app);
            return;
        }
        try {
            boolean foundWaiting = false;
            for (var item : WaitListStore.waiting(app)) {
                if (id.equals(item.id())) {
                    foundWaiting = true;
                    break;
                }
            }
            if (!foundWaiting) {
                WidgetUpdater.updateAll(app);
                return;
            }
            if (skip) {
                WaitListStore.markSkipped(app, id);
            } else {
                WaitListStore.markBought(app, id);
            }
            var manager = app.getSystemService(NotificationManager.class);
            if (manager != null) manager.cancel("wait:" + id, id.hashCode());
            WidgetUpdater.updateAll(app);
            showToast(app, skip ? "Skipped — Added to Savings" : "Marked as Bought");
        } catch (Exception failure) { SafeLog.failure("WidgetActionReceiver-site-172", failure);
            WidgetUpdater.updateAll(app);
        }
    }

    private static void handleLogCash(Context app, long amountPaise, String label) {
        if (amountPaise <= 0L) {
            WidgetUpdater.updateAll(app);
            return;
        }
        try {
            new WorkbenchStore(app).addManualCashExpense(amountPaise, ManualCash.DEFAULT_CATEGORY, label, ZoneId.systemDefault());
            WidgetUpdater.updateAll(app);
            showToast(app, "Logged " + MoneyFormat.wholePaise(amountPaise) + " Cash");
        } catch (Exception failure) { SafeLog.failure("WidgetActionReceiver-site-186", failure);
            WidgetUpdater.updateAll(app);
        }
    }

    static void showToast(Context app, String text) {
        if (text == null || text.isEmpty()) return;
        MAIN.post(() -> Toast.makeText(app, text, Toast.LENGTH_SHORT).show());
    }
}

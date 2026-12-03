package app.smsworkbench;

import android.app.Notification;
import android.content.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Debug-only integration check: durable receipts, real Room queries and Android notification builders. */
public final class WeeklyAllowanceRegressionReceiver extends BroadcastReceiver {
    private static void check(boolean ok, String label) { if (!ok) throw new AssertionError(label); }
    private static void money(BigDecimal actual, BigDecimal expected, String label) {
        check(actual.compareTo(expected) == 0, label + ": " + actual + " != " + expected);
    }

    private static void oneNotice(android.app.NotificationManager manager, String fingerprint, String label) throws Exception {
        long end = android.os.SystemClock.elapsedRealtime() + 2_000;
        long count;
        do {
            count = Arrays.stream(manager.getActiveNotifications()).filter(n -> fingerprint.equals(n.getNotification().extras.getString("workbench_fingerprint"))).count();
            if (count == 1) return;
            Thread.sleep(25);
        } while (android.os.SystemClock.elapsedRealtime() < end);
        check(false, label + " (count=" + count + ")");
    }

    @Override public void onReceive(Context context, Intent intent) {
        var result = goAsync();
        new Thread(() -> {
            try {
                var store = new WorkbenchStore(context);
                var original = store.read();
                var prefs = new NotificationPreferences(context);
                var priorPrefs = new HashMap<>(prefs.prefs.getAll());
                var receipts = context.getSharedPreferences("weekly_allowance_receipts", 0);
                var priorReceipts = new HashMap<>(receipts.getAll());
                var zone = ZoneId.systemDefault();
                long now = System.currentTimeMillis();
                var first = new Ledger.Message("HDFCBK", "INR 100.25 debited via UPI to Cafe Ref 998877665541.", now - 2000, 1, false, "Food");
                var second = new Ledger.Message("HDFCBK", "INR 200.25 debited via UPI to Cafe Ref 998877665542.", now - 1000, 1, false, "Food");
                try {
                    WeeklyAllowanceNotifications.clear(context);
                    var initialFinance = store.readFinanceState();
                    check(initialFinance == store.readFinanceState(), "Repeated home refresh reuses the finance snapshot");
                    store.putDailyOnly(d -> d.with(WeeklyAllowance.AMOUNT, "100000000.50")
                        .with(WeeklyAllowance.CATEGORIES, "Food"));
                    var updatedFinance = store.readFinanceState();
                    check(updatedFinance.data().inbox() == initialFinance.data().inbox(), "Allowance edit does not hydrate SMS again");
                    check(updatedFinance.data().daily().get(WeeklyAllowance.AMOUNT).equals("100000000.50"), "Cached snapshot sees the saved allowance");
                    prefs.featureSet("totals", false);
                    prefs.featureSet("comparison", false);
                    prefs.featureSet("weekly_allowance", true);
                    FinanceAlerts.createChannel(context, false);
                    var base = store.weeklyAllowance(List.of(), null, zone, now).snapshot();
                    String one = NotificationFactory.summary(context, first).total();
                    check(one.equals(new WeeklyAllowance.Snapshot(base.start(), base.allowance(), base.spent().add(new BigDecimal("100.25"))).status()), "First debit is included before import");
                    var afterTwo = new WeeklyAllowance.Snapshot(base.start(), base.allowance(), base.spent().add(new BigDecimal("300.50")));
                    check(NotificationFactory.summary(context, second).total().equals(afterTwo.status()), "Consecutive debits accumulate");
                    check(NotificationFactory.summary(context, second).total().equals(afterTwo.status()), "Duplicate broadcast counted once");
                    String encrypted = receipts.getString("receipts", "");
                    check(!encrypted.contains("Cafe") && !encrypted.contains("HDFCBK"), "Pending receipts are encrypted");
                    WorkbenchStore.clearCacheForBenchmark();
                    var cold = new WorkbenchStore(context);
                    money(WeeklyAllowanceNotifications.snapshot(context, cold, zone, now).snapshot().spent(), afterTwo.spent(), "Cold process reads durable pending receipts");
                    cold.mergeIncoming(List.of(first, second));
                    money(WeeklyAllowanceNotifications.snapshot(context, cold, zone, now).snapshot().spent(), afterTwo.spent(), "Import does not double count receipts");
                    money(cold.weeklyAllowance(List.of(), null, zone, now).snapshot().spent(), afterTwo.spent(), "Home SQL and notification totals agree");
                    cold.putDailyOnly(d -> d.with("flow:" + second.fingerprint(), "TRANSFER")
                        .with("flowsrc:" + second.fingerprint(), "USER"));
                    var corrected = cold.weeklyAllowance(List.of(), null, zone, now).snapshot();
                    money(corrected.spent(), base.spent().add(new BigDecimal("100.25")), "Correcting a transfer restores allowance");
                    check(NotificationFactory.summary(context, second).total().isEmpty(), "No allowance message for a transfer");

                    prefs.featureSet("cards", false);
                    prefs.privacy("all");
                    var summary = NotificationFactory.summary(context, first);
                    var fallback = NotificationFactory.transaction(context, first, false, summary);
                    check(fallback.extras.getCharSequence(Notification.EXTRA_TEXT).toString().equals(corrected.status()), "Standard notification exposes remaining amount");
                    check(fallback.visibility == Notification.VISIBILITY_SECRET, "Weekly totals retain lockscreen privacy");
                    check(!fallback.publicVersion.extras.toString().contains(corrected.status()), "Public notice hides weekly amounts");
                    prefs.prefs.edit().remove("awareness_cards").commit();
                    check(NotificationFactory.transaction(context, first, false, summary).contentView == null, "Default notifications use the phone's native template");
                    var manager = context.getSystemService(android.app.NotificationManager.class);
                    var insight = new AlertHistory.Entry("unusual:" + first.fingerprint(), "Smart", "Unusual debit", "Review this purchase", first.fingerprint(), now, false);
                    try {
                        check(FinanceAlerts.postTransaction(context, first, false, summary), "Post purchase");
                        check(FinanceAlerts.mergeUnusualDebit(context, insight), "Merge insight after purchase");
                        var active = manager.getActiveNotifications();
                        oneNotice(manager, first.fingerprint(), "One alert for purchase and insight");
                        var combined = Arrays.stream(active).filter(n -> first.fingerprint().equals(n.getNotification().extras.getString("workbench_fingerprint"))).findFirst().orElseThrow().getNotification();
                        check(combined.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString().contains("Unusual debit"), "Combined alert explains unusual debit");
                        check(combined.extras.getCharSequence(Notification.EXTRA_TEXT).toString().equals(corrected.status()), "Merge retains allowance");
                        manager.cancel(FinanceAlerts.FINANCE_CHANNEL, FinanceAlerts.transactionId(first));
                        var before = new android.os.Bundle();
                        before.putString("workbench_fingerprint", first.fingerprint());
                        before.putString("workbench_insight", "Unusual debit · Tap to review");
                        var smart = new Notification.Builder(context, FinanceAlerts.FINANCE_CHANNEL)
                            .setSmallIcon(R.drawable.nav_spending).setContentTitle("Unusual debit").addExtras(before).build();
                        check(FinanceAlerts.postUnusualDebit(context, insight, smart), "Post insight before purchase");
                        check(FinanceAlerts.postTransaction(context, first, false, summary), "Purchase replaces standalone insight");
                        oneNotice(manager, first.fingerprint(), "Reverse arrival order leaves one alert");
                    } finally {
                        manager.cancel(FinanceAlerts.FINANCE_CHANNEL, FinanceAlerts.transactionId(first));
                        manager.cancel("smart:Smart", insight.id().hashCode());
                    }
                    prefs.featureSet("cards", true);
                    check(NotificationFactory.transaction(context, first, false, summary).contentView != null, "Styled notification builds with weekly total");
                    prefs.featureSet("weekly_allowance", false);
                    check(NotificationFactory.summary(context, first).total().isEmpty(), "Weekly-notification opt out works independently of monthly totals");
                    cold.putDailyOnly(d -> d.with(WeeklyAllowance.AMOUNT, ""));
                    check(WeeklyAllowanceNotifications.line(context, first).isEmpty(), "Turning off allowance suppresses weekly notification");
                } finally {
                    store.putInbox(original.inbox());
                    store.putDaily(d -> original.daily());
                    restore(prefs.prefs, priorPrefs);
                    restore(receipts, priorReceipts);
                }
                android.util.Log.i("SmsWorkbenchWeekly", "PASS pending receipts, cold cache, SQL parity, transfer correction, notification styles, privacy and opt out; original data restored");
            } catch (Throwable failure) {
                android.util.Log.e("SmsWorkbenchWeekly", "FAIL", failure);
            } finally { result.finish(); }
        }, "weekly-allowance-regression").start();
    }

    private static void restore(SharedPreferences prefs, Map<String, ?> values) {
        var edit = prefs.edit().clear();
        values.forEach((key, value) -> {
            if (value instanceof String) edit.putString(key, (String)value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean)value);
            else if (value instanceof Integer) edit.putInt(key, (Integer)value);
            else if (value instanceof Long) edit.putLong(key, (Long)value);
        });
        edit.commit();
    }
}

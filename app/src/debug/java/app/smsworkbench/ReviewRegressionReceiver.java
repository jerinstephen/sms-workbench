package app.smsworkbench;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.*;
import java.util.*;

/** Debug-only integration checks against the real Room database and Android notification builders. */
public final class ReviewRegressionReceiver extends BroadcastReceiver {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    @Override public void onReceive(Context context, Intent intent) {
        var pending = goAsync();
        new Thread(() -> {
            try {
                PhoneSmsConsent.setConnected(context, true);
                var store = new WorkbenchStore(context);
                if (intent.getBooleanExtra("schedule_job", false)) {
                    SmsSyncJob.schedule(context);
                    android.util.Log.i("SmsWorkbenchReview", "READY scheduled SMS job");
                    return;
                }
                if (intent.getBooleanExtra("pause_before_write", false)) {
                    store.syncNewSms(new PhoneInbox.Progress() {
                        public void onProgress(int done, int total, List<Ledger.Message> rows) {}
                        public boolean isPaused() { return false; }
                        public void onStage(String stage) {
                            if (stage.equals("Saving Bank Alerts")) {
                                android.util.Log.i("SmsWorkbenchReview", "READY process-death boundary");
                                try { Thread.sleep(60_000); }
                                catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                            }
                        }
                    });
                    return;
                }
                if (intent.getBooleanExtra("interrupt_sync", false)) {
                    var db = WorkbenchDatabase.open(context);
                    byte[] checkpoint = db.get("sync/provider-id");
                    int count = store.read().inbox().messages().size();
                    boolean interrupted = false;
                    try {
                        store.syncNewSms(new PhoneInbox.Progress() {
                            public void onProgress(int done, int total, List<Ledger.Message> rows) {}
                            public boolean isPaused() { return false; }
                            public void onStage(String stage) {
                                if (stage.equals("Saving Bank Alerts")) Thread.currentThread().interrupt();
                            }
                        });
                    } catch (java.io.InterruptedIOException expected) { interrupted = true; }
                    finally { Thread.interrupted(); }
                    check(interrupted, "Interrupted between provider read and archive write");
                    check(Arrays.equals(checkpoint, db.get("sync/provider-id")), "Interrupted sync checkpoint unchanged");
                    WorkbenchStore.clearCacheForBenchmark();
                    check(new WorkbenchStore(context).read().inbox().messages().size() == count, "No partial archive persisted");
                    var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
                    try {
                        var foreground = workers.submit(() -> new WorkbenchStore(context).syncNewSms(new PhoneInbox.Progress() {
                            public void onProgress(int done, int total, List<Ledger.Message> rows) {}
                            public boolean isPaused() { return false; }
                        }));
                        var background = workers.submit(() -> new WorkbenchStore(context).syncNewSms());
                        foreground.get(60, java.util.concurrent.TimeUnit.SECONDS);
                        background.get(60, java.util.concurrent.TimeUnit.SECONDS);
                    } finally { workers.shutdownNow(); }
                    WorkbenchStore.clearCacheForBenchmark();
                    var imported = new WorkbenchStore(context).read().inbox().messages();
                    check(imported.size() > count, "Retry persisted new messages");
                    var fingerprints = new HashSet<String>();
                    for (var message : imported) check(fingerprints.add(message.fingerprint()), "No duplicate transaction");
                    var provider = PhoneInbox.read(context.getContentResolver());
                    for (var message : provider) check(fingerprints.contains(message.fingerprint()), "No provider message lost");
                    store.syncNewSms();
                    check(store.read().inbox().messages().size() == imported.size(), "Repeated sync imports once");
                    android.util.Log.i("SmsWorkbenchReview", "PASS interruption, cold read, concurrent foreground/background retry; messages=" + imported.size());
                    return;
                }
                if (intent.getBooleanExtra("migrate_checkpoint", false)) {
                    var db = WorkbenchDatabase.open(context);
                    long last = new java.io.DataInputStream(new java.io.ByteArrayInputStream(db.get("sync/provider-id"))).readLong();
                    db.parts().remove("sync/provider-id");
                    context.getSharedPreferences("phone_sms", 0).edit().putLong("last_provider_id", last).commit();
                    store.syncNewSms(); // Includes the no-new-SMS branch.
                    check(new java.io.DataInputStream(new java.io.ByteArrayInputStream(db.get("sync/provider-id"))).readLong() == last, "Legacy checkpoint migrated to Room");
                    check(!context.getSharedPreferences("phone_sms", 0).contains("last_provider_id"), "Legacy checkpoint cleared");
                    store.syncNewSms();
                    android.util.Log.i("SmsWorkbenchReview", "PASS idempotent legacy checkpoint migration with no new SMS");
                    return;
                }
                if (intent.getBooleanExtra("sync", false)) {
                    long before = WorkbenchStore.revision();
                    store.syncNewSms();
                    long after = WorkbenchStore.revision();
                    store.syncNewSms();
                    check(after == WorkbenchStore.revision(), "Unchanged provider does not rewrite archive");
                    if (intent.getBooleanExtra("expect_unchanged", false)) check(before == after, "Restart does not reimport provider SMS");
                    var db = WorkbenchDatabase.open(context);
                    check(db.parts().exists("sync/provider-id"), "Durable provider checkpoint exists");
                    check(!context.getSharedPreferences("phone_sms", 0).contains("last_provider_id"), "Legacy checkpoint absent after sync");
                    if (intent.getBooleanExtra("verify_provider", false)) {
                        var imported = new HashSet<String>();
                        for (var message : store.read().inbox().messages()) imported.add(message.fingerprint());
                        for (var message : PhoneInbox.read(context.getContentResolver()))
                            check(imported.contains(message.fingerprint()), "Seeded provider message persisted");
                    }
                    long checkpoint = new java.io.DataInputStream(new java.io.ByteArrayInputStream(db.get("sync/provider-id"))).readLong();
                    android.util.Log.i("SmsWorkbenchReview", "PASS incremental SMS sync checkpoint=" + checkpoint + " before=" + before + " after=" + after);
                    return;
                }
                var full = new ArrayList<>(store.read().inbox().messages());
                full.sort(Comparator.comparingLong((Ledger.Message m) -> m.date).reversed().thenComparing(Ledger.Message::fingerprint));
                for (int offset : new int[]{0, 40, Math.max(0, full.size()-20)}) {
                    var page = store.readMessagePage(offset, 40);
                    var expected = full.subList(Math.min(offset, full.size()), Math.min(offset+40, full.size()));
                    check(page.size() == expected.size(), "Page size");
                    for (int i=0; i<page.size(); i++) check(page.get(i).fingerprint().equals(expected.get(i).fingerprint()), "Page parity");
                }
                var db = WorkbenchDatabase.open(context);
                byte[] before = db.get("sync/provider-id");
                try {
                    db.runInTransaction(() -> {
                        db.put("sync/provider-id", new byte[]{99});
                        db.put("regression/rollback", new byte[]{1});
                        throw new IllegalStateException("Simulated interruption");
                    });
                } catch (IllegalStateException expected) { }
                check(Arrays.equals(before, db.get("sync/provider-id")), "Checkpoint rollback");
                check(!db.parts().exists("regression/rollback"), "Data rollback");
                var config = new android.content.res.Configuration(context.getResources().getConfiguration());
                config.fontScale = 1.5f;
                var accessible = context.createConfigurationContext(config);
                var copy = PendingIntent.getActivity(context, 900,
                    new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
                var prefs = new NotificationPreferences(context);
                boolean oldVisible = prefs.feature("otp_visible", true);
                String oldPrivacy = prefs.privacy();
                try {
                    FinanceAlerts.createChannel(context, true);
                    FinanceAlerts.createChannel(context, false);
                    prefs.featureSet("otp_visible", true);
                    prefs.privacy("show");
                    var notice = NotificationFactory.otp(accessible,
                        new NotificationFactory.Otp("Test OTP", "Verification", "001234", System.currentTimeMillis()+60000), copy);
                    check("001234".contentEquals(notice.extras.getCharSequence(Notification.EXTRA_TEXT)), "Visible OTP preserves leading zeros");
                    check(notice.visibility == Notification.VISIBILITY_SECRET, "OTP lockscreen privacy");
                    check(!notice.publicVersion.extras.toString().contains("001234"), "Redacted public version");
                    prefs.featureSet("otp_visible", false);
                    var hidden = NotificationFactory.otp(accessible,
                        new NotificationFactory.Otp("Test OTP", "Verification", "001234", System.currentTimeMillis()+60000), copy);
                    check(!hidden.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("001234"), "OTP display opt out");
                    var payment = new Ledger.Message("HDFCBK", "Payment of INR 55161.00 received on your HDFC credit card ending 9084. Available credit limit INR 711999.77", System.currentTimeMillis(), 1, false);
                    check(payment.transaction() != null, "Repayment recognized");
                    var paid = NotificationFactory.transaction(accessible, payment, true, Awareness.Summary.EMPTY);
                    check(!paid.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains("−"), "Repayment has no purchase sign");
                    check(paid.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains("Excluded from purchase spending"), "Repayment explanation");
                    check(paid.actions.length == 1, "Repayment has details, no categorization");
                } finally { prefs.featureSet("otp_visible", oldVisible); prefs.privacy(oldPrivacy); }
                long now = System.currentTimeMillis();
                var purchase = new Ledger.Message("HDFCBK", "INR 500.00 spent on HDFC credit card ending 9084 at Fictional Shop.", now-60000, 1, false);
                var refund = new Ledger.Message("HDFCBK", "Refund of INR 200.00 credited to HDFC credit card ending 9084 from Fictional Shop.", now, 1, false);
                check(refund.transaction() != null && refund.transaction().kind == FinanceSms.Kind.REFUND, "Refund recognized");
                var refundState = new Archive.State(Arrays.asList(purchase, refund), Collections.emptySet());
                var refundData = new WorkbenchData(refundState, Collections.emptyList(), DailyLedger.EMPTY);
                check(RefundMatchController.candidates(refundData, refund).size() == 1, "Eligible original purchase offered");
                var matched = new WorkbenchData(refundState, Collections.emptyList(), DailyLedger.EMPTY.with(
                    "review:Refund:"+purchase.fingerprint()+":"+refund.fingerprint(), "confirmed"));
                check(RefundMatchController.candidates(matched, refund).isEmpty(), "Already matched refund cannot be reused");
                check(matched.adjustments().expense(purchase).compareTo(new java.math.BigDecimal("300.00")) == 0, "Matched refund nets purchase spending");
                var original = store.read();
                var zone = java.time.ZoneId.systemDefault();
                var projector = new HomeSummaryController();
                projector.refresh(store, zone);
                var added = new Ledger.Message("HDFCBK", "INR 743.21 debited from a/c XX1234 via UPI to Fictional Shop Ref 987654321012", System.currentTimeMillis(), 1, false);
                try {
                    store.mergeIncoming(Collections.singletonList(added));
                    check(store.summaryNeedsRefresh(), "Summary invalidated atomically");
                    var changed = store.changedSummaryMonths();
                    check(changed != null && changed.contains(java.time.YearMonth.now(zone)), "Only touched month recorded");
                    var summary = projector.refresh(store, zone);
                    var actual = store.read();
                    var all = new FinancialProjection(actual.inbox(), actual.adjustments(), actual.daily(), store, false, zone);
                    check(summary.totals().equals(all.totals), "Incremental totals equal full projection");
                    check(summary.analytics().keySet().equals(all.analytics.keySet()), "Incremental analytics months");
                    for (var month : all.analytics.keySet()) {
                        check(summary.analytics().get(month).total.expenses.compareTo(all.analytics.get(month).total.expenses) == 0, "Incremental expense parity");
                        check(summary.analytics().get(month).total.income.compareTo(all.analytics.get(month).total.income) == 0, "Incremental income parity");
                    }
                    check(!store.summaryNeedsRefresh(), "Summary marked current after save");
                } finally { store.putInbox(original.inbox()); projector.refresh(store, zone); }
                android.util.Log.i("SmsWorkbenchReview", "PASS real SQLite pagination, transactional rollback, incremental summary parity, refund matching, OTP privacy and repayment notification");
            } catch (Throwable failure) { android.util.Log.e("SmsWorkbenchReview", "FAIL", failure); }
            finally { pending.finish(); }
        }, "review-regressions").start();
    }
}

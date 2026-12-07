package app.smsworkbench;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.util.Collections;
import java.util.Locale;

/**
 * Debug-only receiver to seed synthetic inboxes for startup and memory benchmarking.
 */
public final class PerfBenchmarkReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!"app.smsworkbench.PERF_SEED".equals(intent.getAction())) return;
        final int count = intent.getIntExtra("count", 2000);
        final boolean clear = intent.getBooleanExtra("clear", true);
        final PendingResult pending = goAsync();
        final Context appContext = context.getApplicationContext();
        new Thread(() -> {
            long t0 = System.nanoTime();
            try {
                if (clear) {
                    WorkbenchStore.clearCacheForBenchmark();
                    WorkbenchDatabase.open(appContext).clearAllTables();
                }
                var messages = SyntheticInboxGenerator.generate(count, System.currentTimeMillis());
                var store = new WorkbenchStore(appContext);
                var data = store.putInbox(new Archive.State(messages, Collections.emptySet()));
                var zone = java.time.ZoneId.systemDefault();
                var financial = store.financialMessages(data.inbox().messages(), data.daily(), data.adjustments(), zone);
                var totals = new java.util.TreeMap<java.time.YearMonth, java.util.Map<String, java.math.BigDecimal>>();
                for (var m : financial) {
                    var parts = data.daily().allocations(data.adjustments(), m);
                    if (parts.isEmpty()) continue;
                    var ym = java.time.YearMonth.from(java.time.Instant.ofEpochMilli(m.date).atZone(zone));
                    var buckets = totals.computeIfAbsent(ym, k -> new java.util.HashMap<>());
                    parts.forEach((k, v) -> buckets.merge(k, v, java.math.BigDecimal::add));
                }
                var analytics = MonthAnalytics.index(financial, zone, data.adjustments());
                var balances = BankBalances.history(financial, zone, data.daily());
                var cards = CardAccounts.index(financial, zone, data.adjustments());
                var plan = PaydayPlan.today(data.daily(), financial, data.adjustments(), java.time.LocalDate.now(zone), zone, balances);
                var derived = store.derivedFinancialRows(financial, data.daily(), data.adjustments(), zone);
                int autoCount = 0;
                for (var r : derived) {
                    if (r.categorySource() != null && !AutoCategorizer.SOURCE_USER.equals(r.categorySource())
                            && !AutoCategorizer.SOURCE_RULE.equals(r.categorySource())) {
                        autoCount++;
                    }
                }
                store.saveHomeActions(HomeActionSummary.compute(WorkbenchStore.revision(), financial, data.daily(), data.adjustments(), zone));
                store.saveHomeSummary(store.computeHomeSummary(
                    data.inbox().messages().size(), autoCount, data.daily(), data.adjustments(),
                    zone, totals, analytics, balances, cards, plan));
                if (clear && PhoneSmsConsent.canRead(appContext)) {
                    try (var cursor = appContext.getContentResolver().query(
                            android.provider.Telephony.Sms.CONTENT_URI,
                            new String[]{android.provider.Telephony.Sms._ID},
                            null, null, android.provider.Telephony.Sms._ID + " DESC")) {
                        if (cursor != null && cursor.moveToFirst()) {
                            store.markProviderIdForBenchmark(cursor.getLong(0));
                        }
                    } catch (Throwable ignored) {}
                }
                WorkbenchStore.clearCacheForBenchmark();
                long elapsedMs = Math.round((System.nanoTime() - t0) / 1e6);
                Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                    "perf_seed count=%d write_ms=%d", count, elapsedMs));
            } catch (Exception e) {
                Log.e("SmsWorkbenchPerf", "perf_seed failed", e);
            } finally {
                pending.finish();
            }
        }, "perf-seed").start();
    }
}

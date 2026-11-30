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
                store.putInbox(new Archive.State(messages, Collections.emptySet()));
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

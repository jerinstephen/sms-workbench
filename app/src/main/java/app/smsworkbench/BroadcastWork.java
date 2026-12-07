package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.content.BroadcastReceiver;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

/** Eight seconds includes queue time. Exactly one owner finishes, including rejection/timeout. */
final class BroadcastWork {
    static void execute(BroadcastReceiver.PendingResult pending, Runnable action) {
        var finished = new AtomicBoolean();
        var clock = new Handler(Looper.getMainLooper());
        Runnable finish = () -> { if (finished.compareAndSet(false, true)) pending.finish(); };
        var task = new FutureTask<Void>(() -> {
            try { if (!finished.get()) action.run(); }
            catch (RuntimeException failure) { SafeLog.failure("broadcast-work", failure); }
            finally { finish.run(); }
            return null;
        });
        Runnable timeout = () -> { finish.run(); task.cancel(true); };
        clock.postDelayed(timeout, 8000);
        if (!AppTasks.execute(() -> {
            try { task.run(); }
            finally { clock.removeCallbacks(timeout); }
        })) { clock.removeCallbacks(timeout); finish.run(); }
    }
}

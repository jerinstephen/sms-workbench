package app.smsworkbench;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Refreshes widgets and reschedules WorkManager on date, timezone, clock, or boot changes. */
public final class WidgetSystemReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        WidgetUpdater.onSystemBoundary(app, pending);
    }
}

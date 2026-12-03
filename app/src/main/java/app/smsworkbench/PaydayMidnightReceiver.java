package app.smsworkbench;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class PaydayMidnightReceiver extends BroadcastReceiver {
    static final String ACTION_MIDNIGHT = "app.smsworkbench.PAYDAY_MIDNIGHT";

    @Override public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        WidgetUpdater.onSystemBoundary(context.getApplicationContext(), goAsync());
    }

    static void scheduleNext(Context context) {
        WidgetUpdater.ensureScheduled(context);
    }
}

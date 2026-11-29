package app.smsworkbench;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.time.LocalDate;
import java.time.ZoneId;

public final class PaydayMidnightReceiver extends BroadcastReceiver {
    static final String ACTION_MIDNIGHT = "app.smsworkbench.PAYDAY_MIDNIGHT";

    @Override public void onReceive(Context context, Intent intent) {
        SpendingWidget.refresh(context);
        scheduleNext(context);
    }

    static void scheduleNext(Context context) {
        var alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        long nextMidnight = LocalDate.now(ZoneId.systemDefault()).plusDays(1)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 5_000L;
        var intent = new Intent(context, PaydayMidnightReceiver.class).setAction(ACTION_MIDNIGHT);
        var pending = PendingIntent.getBroadcast(context, 51, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC, nextMidnight, pending);
    }
}

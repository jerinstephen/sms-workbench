package app.smsworkbench;

import android.app.*;
import android.content.*;
import java.time.ZoneId;

public final class BillNotifier extends BroadcastReceiver {
    private static final String OPEN = "app.smsworkbench.BILL_REMINDERS";

    private static PendingIntent alarm(Context context) {
        return PendingIntent.getBroadcast(context, 717, new Intent(context, BillNotifier.class).setAction(OPEN),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context context, WorkbenchData data) {
        var alarms = context.getSystemService(AlarmManager.class);
        if (alarms == null) return;
        if (!FinanceAlerts.optedIn(context, false) || !FinanceAlerts.canNotify(context, false)) {
            alarms.cancel(alarm(context));
            return;
        }
        var zone = ZoneId.systemDefault();
        long next = Long.MAX_VALUE, now = System.currentTimeMillis();
        for (var message : data.inbox().messages()) {
            var reminder = DueReminder.from(message, data.daily());
            if (reminder == null || reminder.closed(data.daily()) || data.daily().on("notified", reminder.id())) continue;
            long due = reminder.scheduleAt(data.daily(), zone);
            if (due >= now - 86_400_000L) next = Math.min(next, due);
        }
        if (next == Long.MAX_VALUE) alarms.cancel(alarm(context));
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Math.max(next, now + 1000), alarm(context));
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!OPEN.equals(intent.getAction())) return;
        var result = goAsync();
        new Thread(() -> {
            try {
                if (!FinanceAlerts.optedIn(context, false) || !FinanceAlerts.canNotify(context, false)) return;
                var store = new WorkbenchStore(context);
                var data = store.read();
                long now = System.currentTimeMillis();
                var due = new java.util.HashSet<String>();
                for (var message : data.inbox().messages()) {
                    var reminder = DueReminder.from(message, data.daily());
                    if (reminder == null || reminder.closed(data.daily()) || data.daily().on("notified", reminder.id())) continue;
                    long at = reminder.scheduleAt(data.daily(), ZoneId.systemDefault());
                    if (at <= now && at >= now - 86_400_000L) due.add(reminder.id());
                }
                if (!due.isEmpty()) {
                    data = store.putDaily(state -> {
                        var next = state;
                        for (String id : due) next = next.with("notified:" + id, "1");
                        return next;
                    });
                    var open = new Intent(context, MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    var launch = PendingIntent.getActivity(context, 717, open, PendingIntent.FLAG_IMMUTABLE);
                    FinanceAlerts.createChannel(context, false);
                    var builder = new Notification.Builder(context, FinanceAlerts.deliveryChannel(context,false))
                        .setSmallIcon(android.R.drawable.ic_popup_reminder)
                        .setContentTitle("Workbench reminder")
                        .setContentText("Open Spending to review what’s due.")
                        .setContentIntent(launch).setAutoCancel(true);
                    NotificationFactory.privacy(context,builder,"Bill reminder",false);
                    var notice=builder.build();
                    AlertHistory.add(context,"bills:"+java.time.LocalDate.now(),"Smart","Bills to review",due.size()+" reminders are due","");
                    context.getSystemService(NotificationManager.class).notify("bills", 717, notice);
                }
                schedule(context, data);
            } catch (Exception error) {
                android.util.Log.w("Workbench", "Reminder could not be updated.");
            } finally { result.finish(); }
        }, "workbench-reminders").start();
    }
}

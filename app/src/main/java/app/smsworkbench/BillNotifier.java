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

    private static boolean enabled(Context context) {
        return new NotificationPreferences(context).feature("reminders",FinanceAlerts.optedIn(context,false))
            && FinanceAlerts.appNotificationsEnabled(context);
    }

    private static PendingIntent open(Context context, String command, String id) {
        var intent = new Intent(context,MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING)
            .setData(new android.net.Uri.Builder().scheme("workbench").authority("notice").appendPath(command).appendPath(id).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context context, WorkbenchData data) {
        var alarms = context.getSystemService(AlarmManager.class);
        if (alarms == null) return;
        if (!enabled(context)) {
            alarms.cancel(alarm(context));
            return;
        }
        var zone = ZoneId.systemDefault();
        long next = Long.MAX_VALUE, now = System.currentTimeMillis();
        for (var message : data.inbox().messages()) {
            var reminder = DueReminder.from(message, data.daily());
            if (reminder == null || reminder.closed(data.daily()) || data.daily().on("notified", reminder.id())) continue;
            long due = reminder.notifyAt(data.daily(), zone);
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
                if (!enabled(context)) return;
                var store = new WorkbenchStore(context);
                var data = store.read();
                long now = System.currentTimeMillis();
                var due = new java.util.HashSet<String>();
                var histories = BankBalances.history(data.inbox().messages(),ZoneId.systemDefault(),data.daily());
                var balance = histories.isEmpty() ? null : PaydayPlan.balanceOf(histories);
                var manager = context.getSystemService(NotificationManager.class);
                var channel = new NotificationChannel("bill_reminders","Bill reminders",NotificationManager.IMPORTANCE_DEFAULT);
                manager.createNotificationChannel(channel);
                if (manager.getNotificationChannel("bill_reminders").getImportance() == NotificationManager.IMPORTANCE_NONE) return;
                for (var message : data.inbox().messages()) {
                    var reminder = DueReminder.from(message, data.daily());
                    if (reminder == null || reminder.closed(data.daily()) || data.daily().on("notified", reminder.id())) continue;
                    long at = reminder.notifyAt(data.daily(), ZoneId.systemDefault());
                    if (at > now || at < now - 86_400_000L) continue;
                    String id = reminder.id();
                    String title = reminder.paise() > 0 ? "Bill due " + reminder.at().toLocalDate() : "Upcoming reminder";
                    String detail = reminder.paise() > 0 ? Trip.money(reminder.paise()) + " due · based on SMS detected" : "Open to review the details";
                    var gap = DueReminder.shortfall(reminder.paise(),balance);
                    if (gap.signum() > 0 && new NotificationPreferences(context).feature("shortfall",true))
                        detail += " · Estimated balance is " + Trip.money(CategorySplit.paise(gap)) + " below the amount due";
                    var notice = new Notification.Builder(context,"bill_reminders").setSmallIcon(android.R.drawable.ic_popup_reminder)
                        .setContentTitle(title).setContentText(detail).setStyle(new Notification.BigTextStyle().bigText(detail))
                        .setAutoCancel(true).setLocalOnly(true).setContentIntent(open(context,"details",id))
                        .addAction(new Notification.Action.Builder(null,reminder.paise() > 0 ? "Mark paid" : "Mark done",open(context,"paid",id)).build())
                        .addAction(new Notification.Action.Builder(null,"Snooze",open(context,"snooze",id)).build());
                    NotificationFactory.privacy(context,notice,"Bill reminder",false);
                    if (FinanceAlerts.post(context,"bill:"+id,717,notice.build())) {
                        due.add(id);
                        AlertHistory.add(context,"bill:"+id,"Money",title,detail,id);
                    }
                }
                if (!due.isEmpty()) data = store.putDaily(state -> {
                    var resultState = state;
                    for (String id : due) resultState = resultState.with("notified:"+id,"1");
                    return resultState;
                });
                schedule(context, data);
            } catch (Exception error) {
                android.util.Log.w("Workbench", "Reminder could not be updated.");
            } finally { result.finish(); }
        }, "workbench-reminders").start();
    }
}

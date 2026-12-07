package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.*;
import android.content.*;

public final class WaitListReceiver extends BroadcastReceiver {
    static final String ACTION_REMIND = "app.smsworkbench.WAIT_REMIND";
    static final String ACTION_BOUGHT = "app.smsworkbench.WAIT_BOUGHT";
    static final String ACTION_SKIP = "app.smsworkbench.WAIT_SKIP";
    static final String ACTION_SNOOZE = "app.smsworkbench.WAIT_SNOOZE";
    private static final String CHANNEL = "wait_list_reminders";

    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String id = intent.getStringExtra("id");
        String action = intent.getAction();
        if (id == null || action == null) return;
        Context app = context.getApplicationContext();
        PendingResult pending = goAsync();
        BroadcastWork.execute(pending, () -> handleAction(app, action, id));
    }

    private static void handleAction(Context context, String action, String id) {
        var manager = context.getSystemService(NotificationManager.class);
        if (ACTION_BOUGHT.equals(action)) {
            WaitListStore.markBought(context, id);
            if (manager != null) manager.cancel("wait:" + id, id.hashCode());
            WidgetUpdater.updateAll(context);
            return;
        }
        if (ACTION_SKIP.equals(action)) {
            WaitListStore.markSkipped(context, id);
            if (manager != null) manager.cancel("wait:" + id, id.hashCode());
            WidgetUpdater.updateAll(context);
            return;
        }
        if (ACTION_SNOOZE.equals(action)) {
            if (manager != null) manager.cancel("wait:" + id, id.hashCode());
            WaitListStore.snooze(context, id, System.currentTimeMillis());
            return;
        }
        if (!ACTION_REMIND.equals(action)) return;

        var prefs = new NotificationPreferences(context);
        if (prefs.quiet()) {
            WaitListStore.scheduleReminder(context, id, System.currentTimeMillis() + 3_600_000L);
            return;
        }
        WaitListStore.Item target = null;
        for (var item : WaitListStore.read(context)) {
            if (item.id().equals(id) && "waiting".equalsIgnoreCase(item.status())) {
                target = item;
                break;
            }
        }
        if (target == null || manager == null || !FinanceAlerts.appNotificationsEnabled(context)) return;

        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "24-Hour Wait List", NotificationManager.IMPORTANCE_DEFAULT));
        var open = PendingIntent.getActivity(context, id.hashCode(),
            new Intent(context, MainActivity.class).setAction(PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String body = target.name() + " · " + MoneyFormat.compactPaise(target.amountPaise());
        var builder = new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.nav_spending)
            .setContentTitle("Still Want It?")
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setLocalOnly(true)
            .setColor(new ThemePreferences(context).resolve(context).accent())
            .addAction(actionBtn(context, id, ACTION_BOUGHT, "Bought", 1))
            .addAction(actionBtn(context, id, ACTION_SKIP, "Skip", 2))
            .addAction(actionBtn(context, id, ACTION_SNOOZE, "Snooze", 3));
        NotificationFactory.privacy(context, builder, "24-Hour Wait List", false);
        FinanceAlerts.post(context, "wait:" + id, id.hashCode(), builder.build());
    }

    private static Notification.Action actionBtn(Context context, String id, String action, String label, int offset) {
        var intent = new Intent(context, WaitListReceiver.class).setAction(action).putExtra("id", id);
        var pi = PendingIntent.getBroadcast(context, id.hashCode() + offset, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, label, pi).build();
    }
}

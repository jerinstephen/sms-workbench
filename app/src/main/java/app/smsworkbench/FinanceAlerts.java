package app.smsworkbench;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Telephony;
import java.util.Objects;

public final class FinanceAlerts extends BroadcastReceiver {
    static final String OPEN_SPENDING = "app.smsworkbench.OPEN_SPENDING";
    static final String OTP_CHANNEL = "otp_sms";
    private static final String SETTINGS = "finance_alerts";
    private static final String FINANCE_CHANNEL = "financial_sms";

    private static String channel(boolean otp) { return otp ? OTP_CHANNEL : FINANCE_CHANNEL; }

    private static String preference(boolean otp) { return otp ? "otp_enabled" : "enabled"; }

    static boolean optedIn(Context context, boolean otp) {
        return context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(preference(otp), false);
    }

    static void setOptIn(Context context, boolean otp, boolean enabled) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit()
            .putBoolean(preference(otp), enabled).apply();
        if (!enabled) {
            var manager = context.getSystemService(NotificationManager.class);
            for (var notice : manager.getActiveNotifications()) {
                if (channel(otp).equals(notice.getNotification().getChannelId())) {
                    manager.cancel(notice.getTag(), notice.getId());
                }
            }
        }
    }

    static boolean canReceive(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canNotify(Context context, boolean otp) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        var channel = manager.getNotificationChannel(channel(otp));
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void createChannel(Context context, boolean otp) {
        var manager = context.getSystemService(NotificationManager.class);
        var channel = new NotificationChannel(channel(otp), otp ? "OTP SMS" : "Financial SMS",
            otp ? NotificationManager.IMPORTANCE_LOW : NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription(otp ? "Copy codes from recognized verification texts" : "Recognized financial texts and bill notices");
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        manager.createNotificationChannel(channel);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction()) || !canReceive(context)) return;
        boolean otpEnabled = optedIn(context, true) && canNotify(context, true);
        boolean financeEnabled = optedIn(context, false) && canNotify(context, false);
        if (!otpEnabled && !financeEnabled) return;
        var parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (parts == null || parts.length == 0 || parts[0] == null) return;
        var body = new StringBuilder();
        for (var part : parts) {
            if (part == null || part.getMessageBody() == null) return;
            body.append(part.getMessageBody());
        }
        String message = body.toString();
        int id = Objects.hash(parts[0].getOriginatingAddress(), parts[0].getTimestampMillis(), message);
        if (OtpCode.isOtp(message)) {
            String code = otpEnabled ? OtpCode.fromSms(message) : null;
            if (code != null) sendOtp(context, code, id);
        } else if (financeEnabled && !new InboxRules(context).on("mute", InboxRules.senderId(parts[0].getOriginatingAddress()))) {
            var parsed = FinanceSms.parse(1, message);
            if (parsed != null) sendFinancial(context, parsed, id);
        }
    }

    private void sendOtp(Context context, String code, int id) {
        var copy = new Intent(context, OtpCopyActivity.class)
            .setData(android.net.Uri.parse("workbench://otp/" + java.util.UUID.randomUUID()))
            .putExtra(OtpCopyActivity.CODE, code)
            .putExtra(OtpCopyActivity.RECEIVED, SystemClock.elapsedRealtime())
            .putExtra(OtpCopyActivity.NOTIFICATION_ID, id);
        var launch = PendingIntent.getActivity(context, id, copy,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_ONE_SHOT);
        var action = new Notification.Action.Builder(null, "Copy OTP", launch);
        if (Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
        var notice = new Notification.Builder(context, OTP_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Verification code received")
            .setContentText("Tap Copy OTP to use the code.")
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setLocalOnly(true)
            .setTimeoutAfter(OtpCopyActivity.LIFETIME_MS)
            .setOnlyAlertOnce(true)
            .addAction(action.build())
            .build();
        post(context, OTP_CHANNEL, id, notice);
    }

    private void sendFinancial(Context context, FinanceSms.Transaction parsed, int id) {
        var open = new Intent(context, MainActivity.class).setAction(OPEN_SPENDING)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        var launch = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        var notice = new Notification.Builder(context, FINANCE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("Financial SMS detected")
            .setContentText(parsed.kind.label + " · Open Workbench to review")
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(launch)
            .build();
        post(context, FINANCE_CHANNEL, id, notice);
    }

    private void post(Context context, String channel, int id, Notification notice) {
        try {
            context.getSystemService(NotificationManager.class).notify(channel, id, notice);
        } catch (SecurityException ignored) {
            // Android may revoke notification access between the check and delivery.
        }
    }
}

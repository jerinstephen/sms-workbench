package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;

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
    static final String FINANCE_CHANNEL = "financial_sms";

    static String channel(boolean otp) { return otp ? OTP_CHANNEL : FINANCE_CHANNEL; }
    static String deliveryChannel(Context context, boolean otp) {
        if (!new NotificationPreferences(context).quiet()) return channel(otp);
        String id=otp?"quiet_otp":"quiet_money";
        var quiet=new NotificationChannel(id,otp?"OTP during quiet hours":"Transactions during quiet hours",NotificationManager.IMPORTANCE_LOW);
        quiet.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        context.getSystemService(NotificationManager.class).createNotificationChannel(quiet);
        return id;
    }

    private static String preference(boolean otp) { return otp ? "otp_enabled" : "enabled"; }

    static boolean optedIn(Context context, boolean otp) {
        return context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(preference(otp), false);
    }

    static void setOptIn(Context context, boolean otp, boolean enabled) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit()
            .putBoolean(preference(otp), enabled).apply();
        if (!enabled) {
            if (!otp) {
                LiveDebitTotals.clear(context);
                WeeklyAllowanceNotifications.clear(context);
            }
            var manager = context.getSystemService(NotificationManager.class);
            for (var notice : manager.getActiveNotifications()) {
                if (channel(otp).equals(notice.getNotification().getChannelId()) || (otp?"quiet_otp":"quiet_money").equals(notice.getNotification().getChannelId())) {
                    manager.cancel(notice.getTag(), notice.getId());
                }
            }
        }
    }

    static boolean canReceive(Context context) {
        return BuildConfig.PHONE_SMS && context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean appNotificationsEnabled(Context context) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled();
    }

    static boolean channelEnabled(Context context, boolean otp) {
        var manager = context.getSystemService(NotificationManager.class);
        var channel = manager.getNotificationChannel(channel(otp));
        return channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static boolean canNotify(Context context, boolean otp) {
        return appNotificationsEnabled(context) && channelEnabled(context, otp);
    }

    static void createChannel(Context context, boolean otp) {
        var manager = context.getSystemService(NotificationManager.class);
        var channel = new NotificationChannel(channel(otp), otp ? "OTP" : "Transactions",
            NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(otp ? "Copy codes from recognized verification texts" : "Recognized financial texts and bill notices");
        channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        manager.createNotificationChannel(channel);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction()) || !canReceive(context)) return;
        if (PhoneSmsConsent.canRead(context)) SmsSyncJob.schedule(context);
        boolean otpEnabled = !BuildConfig.FINANCE_ONLY && optedIn(context, true) && canNotify(context, true);
        boolean financeEnabled = optedIn(context, false) && canNotify(context, false);
        boolean location = !BuildConfig.FINANCE_ONLY && ExpenseLocation.enabled(context) && ExpenseLocation.allowed(context);
        if (!otpEnabled && !financeEnabled && !location) return;
        var parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (parts == null || parts.length == 0 || parts[0] == null) return;
        String sender = parts[0].getOriginatingAddress();
        String senderId = InboxRules.senderId(sender);
        if (senderId.isEmpty() || new InboxRules(context).on("mute", senderId)) return;
        var body = new StringBuilder();
        for (var part : parts) {
            if (part == null || !Objects.equals(sender, part.getOriginatingAddress()) || part.getMessageBody() == null) return;
            body.append(part.getMessageBody());
        }
        String message = body.toString();
        if (BuildConfig.FINANCE_ONLY && !BankSmsScope.includes(new Ledger.Message(
                sender, message, parts[0].getTimestampMillis(), 1, false))) return;
        int id = Objects.hash(sender, parts[0].getTimestampMillis(), message);
        if (OtpCode.isOtp(message)) {
            if (otpEnabled) sendOtp(context, OtpCode.fromSms(message), id, senderId, false,message);
        } else {
            var parsed = FinanceSms.parse(1, message);
            if (parsed == null) return;
            long timestamp = parts[0].getTimestampMillis();
            var pending = goAsync();
            BroadcastWork.execute(pending, () -> {
                if (financeEnabled) sendFinancial(context, parsed, message, sender, id, timestamp);
                if (!Thread.currentThread().isInterrupted() && location && parsed.kind == FinanceSms.Kind.EXPENSE)
                    ExpenseLocation.capture(context, sender, message, timestamp);
            });
        }
    }

    static boolean testOtp(Context context) {
        if (!optedIn(context, true) || !canReceive(context) || !canNotify(context, true)) return false;
        return sendOtp(context, "001234", 0, "HDFC", true,"OTP for Flipkart of INR 4,999.00");
    }

    private static boolean sendOtp(Context context, String code, int id, String sender, boolean test,String body) {
        var notice = new Notification.Builder(context, OTP_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle(test ? "Test verification code" : "Verification code ready")
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setLocalOnly(true)
            .setTimeoutAfter(OtpCode.ACTION_LIFETIME_MS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true);
        String tag = test ? "otp_sample" : OTP_CHANNEL;
        if (code == null) {
            var inbox = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.TAB_EXTRA, "Inbox");
            notice.setContentText("Open Workbench to review the SMS.").setContentIntent(
                PendingIntent.getActivity(context, 0, inbox, PendingIntent.FLAG_IMMUTABLE));
        } else {
            var copy = new Intent(context, OtpCopyActivity.class).setAction(OtpCopyActivity.COPY)
                .setData(android.net.Uri.parse("workbench://otp/" + java.util.UUID.randomUUID()))
                .putExtra(OtpCopyActivity.CODE, code)
                .putExtra(OtpCopyActivity.RECEIVED, SystemClock.elapsedRealtime())
                .putExtra(OtpCopyActivity.NOTIFICATION_ID, id)
                .putExtra(OtpCopyActivity.NOTIFICATION_TAG, tag)
                .putExtra(OtpCopyActivity.SENDER, sender);
            var launch = PendingIntent.getActivity(context, id, copy,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
            String bank = BankBalances.bankFor(new Ledger.Message(sender,body,System.currentTimeMillis(),1,false));
            var data = new NotificationFactory.Otp((bank == null || bank.isEmpty() ? "Verification" : bank)+" OTP",
                "Verification requested",code,System.currentTimeMillis()+60000);
            boolean posted = post(context,tag,id,NotificationFactory.otp(context,data,launch));
            if (posted) AlertHistory.add(context,"otp:"+id,"OTP","OTP received",data.context(),"");
            if (posted) NotificationFactory.tick(context,tag,id,data,launch);
            return posted;
        }
        return post(context, tag, id, notice.build());
    }

    private void sendFinancial(Context context, FinanceSms.Transaction parsed, String message, String sender, int id,long timestamp) {
        var sms = new Ledger.Message(sender,message,timestamp,1,false);
        AlertHistory.add(context,"money:"+sms.fingerprint(),"Money",NotificationFactory.money(parsed.amount)+" · "+parsed.kind.label,
            sender+" · "+CategoryReview.merchant(message),sms.fingerprint());
        boolean card = CardAccounts.isCreditCard(message) || Trip.classify(message)==Trip.Method.CARD;
        if (!optedIn(context,false)) return;
        var summary = parsed.kind == FinanceSms.Kind.EXPENSE ? NotificationFactory.summary(context,sms) : Awareness.Summary.EMPTY;
        postTransaction(context, sms, card, summary);
    }

    static int transactionId(Ledger.Message sms) { return Objects.hash(sms.sender, sms.date, sms.body); }
    private static final java.util.LinkedHashMap<String, String> transactionInsights = new java.util.LinkedHashMap<>();

    /** Serialize both arrival orders so a transaction and its insight occupy one notification. */
    static synchronized boolean postTransaction(Context context, Ledger.Message sms, boolean card, Awareness.Summary summary) {
        var manager = context.getSystemService(NotificationManager.class);
        var builder = Notification.Builder.recoverBuilder(context, NotificationFactory.transaction(context, sms, card, summary));
        String insight = transactionInsights.getOrDefault(sms.fingerprint(), "");
        var duplicates = new java.util.ArrayList<android.service.notification.StatusBarNotification>();
        for (var active : manager.getActiveNotifications()) {
            var extras = active.getNotification().extras;
            if (!sms.fingerprint().equals(extras.getString("workbench_fingerprint"))) continue;
            String note = extras.getString("workbench_insight", "");
            if (!note.isEmpty()) insight = note;
            if (!FINANCE_CHANNEL.equals(active.getTag()) || active.getId() != transactionId(sms)) duplicates.add(active);
        }
        if (!insight.isEmpty()) addInsight(builder, insight);
        if (!post(context, FINANCE_CHANNEL, transactionId(sms), builder.build())) return false;
        // NotificationManager posts asynchronously; the earlier smart notice may not be visible in the scan yet.
        manager.cancel("smart:Smart", ("unusual:" + sms.fingerprint()).hashCode());
        for (var duplicate : duplicates) manager.cancel(duplicate.getTag(), duplicate.getId());
        return true;
    }

    private static void addInsight(Notification.Builder builder, String insight) {
        var extras = new android.os.Bundle();
        extras.putString("workbench_insight", insight);
        builder.addExtras(extras).setSubText(insight).setOnlyAlertOnce(true);
    }

    static synchronized boolean mergeUnusualDebit(Context context, AlertHistory.Entry insight) {
        var manager = context.getSystemService(NotificationManager.class);
        for (var active : manager.getActiveNotifications()) {
            if (!FINANCE_CHANNEL.equals(active.getTag())
                    || !insight.target().equals(active.getNotification().extras.getString("workbench_fingerprint"))) continue;
            var builder = Notification.Builder.recoverBuilder(context, active.getNotification());
            addInsight(builder, "Unusual debit · Tap to review");
            return post(context, active.getTag(), active.getId(), builder.build());
        }
        return false;
    }

    static synchronized boolean postUnusualDebit(Context context, AlertHistory.Entry insight, Notification notice) {
        transactionInsights.put(insight.target(), "Unusual debit · Tap to review");
        while (transactionInsights.size() > 64) transactionInsights.remove(transactionInsights.keySet().iterator().next());
        if (mergeUnusualDebit(context, insight)) return true;
        return post(context, "smart:" + insight.type(), insight.id().hashCode(), notice);
    }


    static void refreshPrivacy(Context context) {
        var manager=context.getSystemService(NotificationManager.class);
        for (var notice:manager.getActiveNotifications()) {
            boolean otp=OTP_CHANNEL.equals(notice.getNotification().getChannelId()) || "quiet_otp".equals(notice.getNotification().getChannelId());
            var builder=Notification.Builder.recoverBuilder(context,notice.getNotification());
            NotificationFactory.privacy(context,builder,otp?"OTP received":"Transaction alert",otp);
            try { manager.notify(notice.getTag(),notice.getId(),builder.build()); } catch(SecurityException revoked) { /* Permission or component access may be revoked; preserve the existing fallback. */ }
        }
    }

    static boolean post(Context context, String tag, int id, Notification notice) {
        try {
            var manager=context.getSystemService(NotificationManager.class);
            if (GateActivity.pinEnabled(context) && !OTP_CHANNEL.equals(notice.getChannelId()) && !"quiet_otp".equals(notice.getChannelId())) {
                var hidden = new Notification.Builder(context,notice.getChannelId()).setSmallIcon(R.drawable.nav_spending)
                    .setContentTitle("Workbench alert").setContentText("Unlock Workbench to review")
                    .setContentIntent(notice.contentIntent).setAutoCancel(true).setLocalOnly(true).setOnlyAlertOnce(true);
                NotificationFactory.privacy(context,hidden,"Workbench alert",false);
                notice=hidden.build();
            }
            manager.notify(tag, id, notice);
            if (NotificationFactory.GROUP.equals(notice.getGroup())) {
                var summary=new Notification.Builder(context,notice.getChannelId()).setSmallIcon(R.drawable.nav_spending)
                    .setContentTitle("SMS Workbench").setContentText("Money notifications").setGroup(NotificationFactory.GROUP)
                    .setGroupSummary(true).setOnlyAlertOnce(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                    .setVisibility(Notification.VISIBILITY_PRIVATE);
                if (OTP_CHANNEL.equals(notice.getChannelId()) || "quiet_otp".equals(notice.getChannelId())) summary.setTimeoutAfter(60000);
                NotificationFactory.privacy(context,summary,"SMS Workbench",false);
                manager.notify("money-summary",809,summary.build());
            }
            return true;
        } catch (SecurityException ignored) { /* Permission or component access may be revoked; preserve the existing fallback. */
            // Android may revoke notification access between the check and delivery.
            return false;
        }
    }
}

package app.smsworkbench;

import android.Manifest;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;

public final class SmsSyncJob extends JobService {
    static final String CHANNEL = "sms_sync";
    static final String COMPLETED = "sync_completed";
    private static final int JOB = 31982;
    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("phone_sms",Context.MODE_PRIVATE);
    }

    static void schedule(Context context) { enqueue(context,false); }

    static void enqueue(Context context, boolean notify) {
        if (!PhoneSmsConsent.canRead(context)) return;
        var scheduler = context.getSystemService(JobScheduler.class);
        var job = new JobInfo.Builder(JOB,new ComponentName(context,SmsSyncJob.class))
            .setMinimumLatency(300).setOverrideDeadline(5000).build();
        scheduler.enqueue(job,new JobWorkItem(new Intent().putExtra("notify",notify)));
    }

    public static final class Upgrade extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) enqueue(context,false);
        }
    }

    static synchronized void showCompletion(Context context) {
        var prefs = prefs(context);
        if (!prefs.getBoolean("sync_notice_pending",false)) return;
        var manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Inbox sync",NotificationManager.IMPORTANCE_DEFAULT));
        var open = PendingIntent.getActivity(context,31982,new Intent(context,MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE);
        manager.notify(JOB,new Notification.Builder(context,CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim).setContentTitle("SMS sync complete")
            .setContentText("Your saved inbox is up to date.").setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build());
        prefs.edit().remove("sync_notice_pending").apply();
    }

    private volatile JobParameters active;
    @Override public boolean onStartJob(JobParameters params) {
        active = params;
        new Thread(() -> {
            boolean retry = false;
            try {
                while (active == params) {
                    var work = params.dequeueWork();
                    if (work == null) break;
                    if (PhoneSmsConsent.canRead(this)) {
                        var prefs = prefs(this);
                        boolean first = prefs.getInt("synced_version",0) != BuildConfig.VERSION_CODE;
                        new WorkbenchStore(this).syncNewSms();
                        if (active != params) return;
                        if (PhoneSmsConsent.canRead(this)) {
                            var edit = prefs.edit().putInt("synced_version",BuildConfig.VERSION_CODE)
                                .putLong(COMPLETED,prefs.getLong(COMPLETED,0)+1);
                            if (first || work.getIntent().getBooleanExtra("notify",false)) edit.putBoolean("sync_notice_pending",true);
                            edit.apply();
                            showCompletion(this);
                        }
                    }
                    if (active != params) return;
                    params.completeWork(work);
                }
            } catch (Exception error) { retry = true; }
            if (active == params) jobFinished(params,retry);
        },"sms-incremental-sync").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {
        if (active == params) active = null;
        return true;
    }
}

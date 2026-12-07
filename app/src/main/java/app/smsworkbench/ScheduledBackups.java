package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.app.job.*;
import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ScheduledBackups extends JobService {
    private static final int JOB = 0x535742;
    private static final String KEY = "workbench-automatic-backup";
    private final java.util.Map<Integer, AtomicBoolean> jobs = new java.util.HashMap<>();

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("scheduled_backup", Context.MODE_PRIVATE);
    }

    static void configure(Context context, Uri directory, String passphrase) throws Exception {
        var prefs = preferences(context);
        String previous = prefs.getString("tree", "");
        byte[] raw = passphrase.getBytes(StandardCharsets.UTF_8);
        byte[] encrypted;
        try { encrypted = DeviceSecrets.encrypt(KEY, raw); }
        finally { Arrays.fill(raw, (byte) 0); }
        var scheduler = context.getSystemService(JobScheduler.class);
        var request = new JobInfo.Builder(JOB, new ComponentName(context, ScheduledBackups.class))
            .setPersisted(true).setPeriodic(86_400_000L).setRequiresBatteryNotLow(true).build();
        if (scheduler == null || scheduler.schedule(request) != JobScheduler.RESULT_SUCCESS) {
            throw new IOException("Android could not schedule the backup.");
        }
        if (!prefs.edit().putString("tree", directory.toString()).putString("key", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString("status", "Waiting for the first verified backup.").commit()) {
            scheduler.cancel(JOB);
            throw new IOException("Could not save the backup settings.");
        }
        if (!previous.isEmpty() && !previous.equals(directory.toString())) release(context, previous);
    }

    static void disable(Context context) {
        var prefs = preferences(context);
        String previous = prefs.getString("tree", "");
        prefs.edit().remove("tree").remove("key").putString("status", "Scheduled backups are off.").apply();
        var scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null) scheduler.cancel(JOB);
        release(context, previous);
    }

    private static void release(Context context, String previous) {
        if (previous.isEmpty()) return;
        try {
            context.getContentResolver().releasePersistableUriPermission(Uri.parse(previous),
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException ignored) { /* Permission or component access may be revoked; preserve the existing fallback. */}
    }

    @Override public boolean onStartJob(JobParameters params) {
        var stop = new AtomicBoolean();
        jobs.put(params.getJobId(), stop);
        if (!AppTasks.executeBackgroundJob(() -> {
            boolean failed = false;
            try { export(this, stop); }
            catch (Exception error) {
                failed = true;
                if (!stop.get()) preferences(this).edit().putString("status", "Last attempt failed. Android may retry.").apply();
            }
            boolean retry = failed;
            new android.os.Handler(getMainLooper()).post(() -> {
                if (jobs.get(params.getJobId()) != stop) return;
                jobs.remove(params.getJobId());
                if (!stop.get()) jobFinished(params, retry);
            });
        })) {
            jobs.remove(params.getJobId());
            jobFinished(params, true);
        }
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        var stop = jobs.remove(params.getJobId());
        if (stop != null) stop.set(true);
        return !preferences(this).getString("tree", "").isEmpty();
    }

    private static void export(Context context, AtomicBoolean stop) throws Exception {
        var prefs = preferences(context);
        String destination = prefs.getString("tree", "");
        String key = prefs.getString("key", "");
        if (destination.isEmpty() || key.isEmpty() || stop.get()) return;
        byte[] bytes = DeviceSecrets.decrypt(KEY, Base64.decode(key, Base64.NO_WRAP));
        var characters = StandardCharsets.UTF_8.decode(java.nio.ByteBuffer.wrap(bytes));
        char[] password = new char[characters.remaining()];
        characters.get(password);
        Arrays.fill(bytes, (byte) 0);
        if (characters.hasArray()) Arrays.fill(characters.array(), '\0');
        var resolver = context.getContentResolver();
        Uri child = null;
        boolean verified = false;
        try {
            byte[] plain = new WorkbenchStore(context).readForBackup().encode();
            byte[] ciphertext = Vault.encrypt(plain, password);
            if (stop.get() || !destination.equals(prefs.getString("tree", ""))) return;
            Uri tree = Uri.parse(destination);
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            String name = "sms-workbench-" + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
                + "-" + UUID.randomUUID().toString().substring(0, 8) + ".swb";
            child = DocumentsContract.createDocument(resolver, folder, "application/octet-stream", name);
            if (child == null) throw new IOException("The backup folder is unavailable.");
            try (var output = resolver.openOutputStream(child, "wt")) {
                if (output == null) throw new IOException("The backup file is unavailable.");
                output.write(ciphertext);
            }
            byte[] restored;
            try (var input = resolver.openInputStream(child)) { restored = Vault.decrypt(Archive.readBounded(input), password); }
            WorkbenchData.decode(restored);
            if (!MessageDigest.isEqual(plain, restored)) throw new IOException("The saved backup failed verification.");
            verified = !stop.get() && destination.equals(prefs.getString("tree", ""));
            if (verified) prefs.edit().putLong("verified_at", System.currentTimeMillis()).putString("status", "Last backup verified.").apply();
        } finally {
            Arrays.fill(password, '\0');
            if (child != null && !verified) {
                try { DocumentsContract.deleteDocument(resolver, child); } catch (Exception failure) { SafeLog.failure("ScheduledBackups-site-130", failure);}
            }
        }
    }
}

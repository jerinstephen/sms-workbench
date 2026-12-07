package app.smsworkbench;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Resumable migration service converting legacy encrypted parts rows into plain storage. */
final class LegacyMigrationService {
    private static final String PREFS = "workbench_migration";
    private static final String KEY_DONE = "plain_done";

    private LegacyMigrationService() {}

    static boolean needsPlainMigration(Context context) {
        return !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false);
    }

    static void migrateLegacyEncryptedToPlain(
            Context context,
            WorkbenchDatabase db,
            Object lock,
            WorkbenchStore.MigrationProgress progress
    ) throws Exception {
        var prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY_DONE, false)) return;
        final List<String> owners;
        synchronized (lock) {
            owners = db.parts().owners();
        }
        int total = owners.size();
        final int batchSize = 250;
        for (int start = 0; start < total; start += batchSize) {
            while (progress != null && progress.isPaused()) {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            final int batchStart = start;
            final int batchEnd = Math.min(total, start + batchSize);
            synchronized (lock) {
                db.runInTransaction(() -> {
                    for (int i = batchStart; i < batchEnd; i++) {
                        String owner = owners.get(i);
                        var parts = db.parts().read(owner);
                        if (parts.isEmpty()) continue;
                        var bytes = new ByteArrayOutputStream();
                        for (var row : parts) bytes.write(row.payload);
                        byte[] raw = bytes.toByteArray();
                        if (!DeviceSecrets.encrypted(raw)) continue;
                        byte[] clear = DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, raw);
                        if (owner.startsWith("sms:") && Archive.decodeRows(clear).messages().size() != 1) {
                            throw new IOException("Row verification failed for " + owner);
                        }
                        db.put(owner, clear);
                        if (!Arrays.equals(db.get(owner), clear)) {
                            throw new IOException("Plain write verification failed for " + owner);
                        }
                    }
                    return null;
                });
            }
            if (progress != null) progress.onProgress(batchEnd, total);
        }
        prefs.edit().putBoolean(KEY_DONE, true).apply();
    }
}

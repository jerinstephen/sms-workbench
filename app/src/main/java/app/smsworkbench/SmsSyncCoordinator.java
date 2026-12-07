package app.smsworkbench;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/** Coordinates SMS provider checkpoint persistence and progress forwarding during sync. */
final class SmsSyncCoordinator {
    private SmsSyncCoordinator() {}

    static long readOrMigrateProviderIdLocked(Context context, WorkbenchDatabase db) throws Exception {
        var prefs = context.getSharedPreferences("phone_sms", Context.MODE_PRIVATE);
        // Commit Room first; a crash before clearing prefs safely repeats migration.
        if (!db.parts().exists("sync/provider-id") && prefs.contains("last_provider_id")) {
            long legacy = prefs.getLong("last_provider_id", -1);
            db.runInTransaction(() -> { saveProviderId(db, legacy); return null; });
        }
        long last = db.parts().exists("sync/provider-id")
            ? new DataInputStream(new ByteArrayInputStream(db.get("sync/provider-id"))).readLong()
            : -1L;
        if (prefs.contains("last_provider_id") && !prefs.edit().remove("last_provider_id").commit()) {
            throw new IOException("Could not finish checkpoint migration.");
        }
        return last;
    }

    static long readProviderId(WorkbenchDatabase db) throws Exception {
        return db.parts().exists("sync/provider-id")
            ? new DataInputStream(new ByteArrayInputStream(db.get("sync/provider-id"))).readLong()
            : -1L;
    }

    static void saveProviderId(WorkbenchDatabase db, long id) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) { out.writeLong(id); }
        db.put("sync/provider-id", bytes.toByteArray());
    }

    static PhoneInbox.Progress createProgressRelay(
            PhoneInbox.Progress direct,
            java.util.function.Supplier<PhoneInboxScanner.Progress> activeUiSupplier
    ) {
        return new PhoneInbox.Progress() {
            @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                if (direct != null) direct.onProgress(processed, total, snapshot);
                else {
                    var ui = activeUiSupplier.get();
                    if (ui != null) ui.onProgress(processed, total, snapshot);
                }
            }

            @Override public boolean isPaused() {
                if (direct != null) return direct.isPaused();
                var ui = activeUiSupplier.get();
                return ui != null && ui.isPaused();
            }

            @Override public void onStage(String stage) {
                if (direct != null) direct.onStage(stage);
                else {
                    var ui = activeUiSupplier.get();
                    if (ui != null) ui.onStage(stage);
                }
            }
        };
    }
}

package app.smsworkbench;

import android.content.Context;
import android.util.Base64;
import java.time.ZoneId;
import java.util.*;

/** Keeps encrypted receipts until inbox import catches up, including across process restarts. */
final class WeeklyAllowanceNotifications {
    private static final String FILE = "weekly_allowance_receipts";
    private static final java.util.concurrent.atomic.AtomicLong clearEpoch = new java.util.concurrent.atomic.AtomicLong();

    static void clear(Context context) {
        clearEpoch.incrementAndGet();
        context.getSharedPreferences(FILE, 0).edit().clear().putLong("updated_at", System.currentTimeMillis()).apply();
    }

    static long changedAt(Context context) {
        return context.getSharedPreferences(FILE, 0).getLong("updated_at", 0);
    }

    private static List<Ledger.Message> read(Context context) throws Exception {
        String sealed = context.getSharedPreferences(FILE, 0).getString("receipts", "");
        if (sealed.isEmpty()) return List.of();
        return Archive.decodeRows(DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY,
            Base64.decode(sealed, Base64.NO_WRAP))).messages();
    }

    static synchronized WorkbenchStore.WeeklyAllowanceState snapshot(Context context, WorkbenchStore store,
                                                                     ZoneId zone, long nowMs) throws Exception {
        List<Ledger.Message> pending;
        try { pending = read(context); }
        catch (Exception invalid) { clear(context); pending = List.of(); }
        return store.weeklyAllowance(pending, null, zone, nowMs);
    }

    static synchronized String line(Context context, Ledger.Message sms) {
        long epoch = clearEpoch.get();
        var prefs = context.getSharedPreferences(FILE, 0);
        try {
            var pending = new ArrayList<>(read(context));
            pending.add(sms);
            var state = new WorkbenchStore(context).weeklyAllowance(pending, sms, ZoneId.systemDefault(), System.currentTimeMillis());
            if (!state.snapshot().enabled()) {
                clear(context);
                return "";
            }
            byte[] encoded = Archive.encodeRows(new Archive.State(state.pending(), Set.of()));
            String next = Base64.encodeToString(DeviceSecrets.encrypt(DeviceSecrets.INBOX_KEY, encoded), Base64.NO_WRAP);
            if (epoch != clearEpoch.get()) return "";
            // A receiver may finish and the process may exit immediately after posting the notice.
            if (!prefs.edit().putString("receipts", next).putLong("updated_at", System.currentTimeMillis()).commit()) return "";
            if (epoch != clearEpoch.get()) { clear(context); return ""; }
            return state.includesReceipt() ? state.snapshot().status() : "";
        } catch (Exception unavailable) {
            clear(context);
            return "";
        }
    }
}

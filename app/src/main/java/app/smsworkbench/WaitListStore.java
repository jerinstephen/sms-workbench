package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import org.json.JSONArray;
import java.util.*;

/** Room-backed store for Pause before buying items (migrating legacy wait_list prefs seamlessly). */
final class WaitListStore {
    private static final String PREFS = "wait_list";
    private static final Object LOCK = new Object();
    static final long WAIT_MILLIS = 24L * 3_600_000L;

    record Item(String id, String name, long amountPaise, long createdAt, long remindAt, String status) {}

    private static void ensureMigratedLocked(Context context) {
        var prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean("room_migrated", false)) return;
        var db = WorkbenchDatabase.open(context);
        long existingLegacySkipped = prefs.getLong("skipped_paise", 0L);
        long migratedSkipped = 0L;
        try {
            var arr = new JSONArray(prefs.getString("items", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                var o = arr.getJSONObject(i);
                var row = new WorkbenchDatabase.PauseItemRow();
                row.id = o.getString("id");
                row.name = o.getString("name");
                row.amountPaise = o.getLong("amountPaise");
                row.createdAt = o.getLong("createdAt");
                row.remindAt = o.getLong("remindAt");
                row.status = o.optString("status", "waiting").toUpperCase(Locale.ROOT);
                db.spending().upsertPauseItem(row);
                if ("SKIPPED".equals(row.status)) migratedSkipped += row.amountPaise;
            }
        } catch (Exception failure) { SafeLog.failure("WaitListStore-site-38", failure);}
        long baseline = Math.max(0L, existingLegacySkipped - migratedSkipped);
        prefs.edit()
            .putBoolean("room_migrated", true)
            .putLong("legacy_skipped_baseline", baseline)
            .putLong("skipped_paise", baseline + db.spending().sumSkippedPausePaise())
            .apply();
    }

    static List<Item> read(Context context) {
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            var rows = WorkbenchDatabase.open(context).spending().allPauseItems();
            var list = new ArrayList<Item>(rows.size());
            for (var r : rows) {
                list.add(new Item(r.id, r.name, r.amountPaise, r.createdAt, r.remindAt, r.status));
            }
            return list;
        }
    }

    static List<Item> waiting(Context context) {
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            var rows = WorkbenchDatabase.open(context).spending().waitingPauseItems();
            var list = new ArrayList<Item>(rows.size());
            for (var r : rows) {
                list.add(new Item(r.id, r.name, r.amountPaise, r.createdAt, r.remindAt, r.status));
            }
            return list;
        }
    }

    static Item add(Context context, String name, long amountPaise, long now) {
        String label = name == null || name.trim().isEmpty() ? "Planned Purchase" : name.trim();
        var item = new Item(UUID.randomUUID().toString(), label, Math.max(0L, amountPaise), now, now + WAIT_MILLIS, "WAITING");
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            upsertLocked(context, item);
            syncSkippedMirrorLocked(context);
        }
        scheduleReminder(context, item.id(), item.remindAt());
        return item;
    }

    static Item recordSkippedNow(Context context, String name, long amountPaise, long now) {
        String label = name == null || name.trim().isEmpty() ? "Skipped Purchase" : name.trim();
        var item = new Item(UUID.randomUUID().toString(), label, Math.max(0L, amountPaise), now, now, "SKIPPED");
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            upsertLocked(context, item);
            syncSkippedMirrorLocked(context);
        }
        return item;
    }

    static void undoSkippedNow(Context context, String id) {
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            var db = WorkbenchDatabase.open(context);
            for (var r : db.spending().allPauseItems()) {
                if (r.id.equals(id)) {
                    r.status = "CANCELLED";
                    db.spending().upsertPauseItem(r);
                    break;
                }
            }
            syncSkippedMirrorLocked(context);
        }
    }

    static long skippedTotalPaise(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong("skipped_paise", 0L);
    }

    static long skippedTotalPaiseSync(Context context) {
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            return syncSkippedMirrorLocked(context);
        }
    }

    static void markBought(Context context, String id) {
        updateStatus(context, id, "BOUGHT");
    }

    static void markSkipped(Context context, String id) {
        updateStatus(context, id, "SKIPPED");
    }

    static void snooze(Context context, String id, long now) {
        long next = now + WAIT_MILLIS;
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            var db = WorkbenchDatabase.open(context);
            for (var r : db.spending().allPauseItems()) {
                if (r.id.equals(id)) {
                    r.remindAt = next;
                    r.status = "WAITING";
                    db.spending().upsertPauseItem(r);
                    syncSkippedMirrorLocked(context);
                    scheduleReminder(context, id, next);
                    return;
                }
            }
        }
    }

    private static void updateStatus(Context context, String id, String status) {
        synchronized (LOCK) {
            ensureMigratedLocked(context);
            var db = WorkbenchDatabase.open(context);
            for (var r : db.spending().allPauseItems()) {
                if (r.id.equals(id)) {
                    r.status = status;
                    db.spending().upsertPauseItem(r);
                    break;
                }
            }
            syncSkippedMirrorLocked(context);
        }
    }

    private static void upsertLocked(Context context, Item item) {
        var row = new WorkbenchDatabase.PauseItemRow();
        row.id = item.id();
        row.name = item.name();
        row.amountPaise = item.amountPaise();
        row.createdAt = item.createdAt();
        row.remindAt = item.remindAt();
        row.status = item.status();
        WorkbenchDatabase.open(context).spending().upsertPauseItem(row);
    }

    private static long syncSkippedMirrorLocked(Context context) {
        var prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long baseline = prefs.getLong("legacy_skipped_baseline", 0L);
        long total = baseline + WorkbenchDatabase.open(context).spending().sumSkippedPausePaise();
        prefs.edit().putLong("skipped_paise", total).apply();
        WidgetUpdater.update(context, WidgetType.WAITING_LIST_4X2, WidgetType.SAVED_BY_WAITING_2X2);
        return total;
    }

    static void scheduleReminder(Context context, String id, long atMillis) {
        var alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        var intent = new Intent(context, WaitListReceiver.class)
            .setAction(WaitListReceiver.ACTION_REMIND)
            .putExtra("id", id);
        var pending = PendingIntent.getBroadcast(context, id.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending);
    }
}

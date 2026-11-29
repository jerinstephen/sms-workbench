package app.smsworkbench;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

final class WaitListStore {
    private static final String PREFS = "wait_list";
    static final long WAIT_MILLIS = 24L * 3_600_000L;

    record Item(String id, String name, long amountPaise, long createdAt, long remindAt, String status) {}

    static List<Item> read(Context context) {
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("items", "[]");
        var list = new ArrayList<Item>();
        try {
            var arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                var o = arr.getJSONObject(i);
                list.add(new Item(
                    o.getString("id"),
                    o.getString("name"),
                    o.getLong("amountPaise"),
                    o.getLong("createdAt"),
                    o.getLong("remindAt"),
                    o.optString("status", "waiting")
                ));
            }
        } catch (Exception ignored) {}
        return list;
    }

    private static void save(Context context, List<Item> items) {
        var arr = new JSONArray();
        for (var item : items) {
            try {
                arr.put(new JSONObject()
                    .put("id", item.id())
                    .put("name", item.name())
                    .put("amountPaise", item.amountPaise())
                    .put("createdAt", item.createdAt())
                    .put("remindAt", item.remindAt())
                    .put("status", item.status()));
            } catch (Exception ignored) {}
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("items", arr.toString()).apply();
    }

    static Item add(Context context, String name, long amountPaise, long now) {
        String label = name == null || name.trim().isEmpty() ? "Planned purchase" : name.trim();
        var item = new Item(UUID.randomUUID().toString(), label, Math.max(0L, amountPaise), now, now + WAIT_MILLIS, "waiting");
        var items = read(context);
        items.add(0, item);
        save(context, items);
        scheduleReminder(context, item.id(), item.remindAt());
        return item;
    }

    static long skippedTotalPaise(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("skipped_paise", 0L);
    }

    static void markBought(Context context, String id) {
        updateStatus(context, id, "bought", false);
    }

    static void markSkipped(Context context, String id) {
        updateStatus(context, id, "skipped", true);
    }

    static void snooze(Context context, String id, long now) {
        var items = read(context);
        long next = now + WAIT_MILLIS;
        for (int i = 0; i < items.size(); i++) {
            var it = items.get(i);
            if (it.id().equals(id)) {
                items.set(i, new Item(it.id(), it.name(), it.amountPaise(), it.createdAt(), next, "waiting"));
                save(context, items);
                scheduleReminder(context, id, next);
                return;
            }
        }
    }

    private static void updateStatus(Context context, String id, String status, boolean addToSkipped) {
        var items = read(context);
        long added = 0L;
        for (int i = 0; i < items.size(); i++) {
            var it = items.get(i);
            if (it.id().equals(id)) {
                if (addToSkipped && "waiting".equals(it.status())) added = it.amountPaise();
                items.set(i, new Item(it.id(), it.name(), it.amountPaise(), it.createdAt(), it.remindAt(), status));
                break;
            }
        }
        save(context, items);
        if (added > 0L) {
            var prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            prefs.edit().putLong("skipped_paise", prefs.getLong("skipped_paise", 0L) + added).apply();
        }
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

package app.smsworkbench;

import android.content.Context;
import org.json.*;
import java.util.*;

/** Device-local metadata only: verification codes and SMS bodies must never enter this store. */
final class AlertHistory {
    record Entry(String id, String type, String title, String detail, String target, long time, boolean read) {}
    private static final Object LOCK = new Object();
    private static volatile Boolean cachedUnread;
    private static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences("alert_history", Context.MODE_PRIVATE); }

    static boolean hasUnreadCached(Context c) {
        Boolean cached = cachedUnread;
        if (cached != null) return cached;
        if (android.os.Looper.getMainLooper() == android.os.Looper.myLooper()) return false;
        return hasUnread(c);
    }

    static boolean hasUnread(Context c) {
        for (var e : read(c)) if (!e.read()) return true;
        return false;
    }

    static List<Entry> read(Context c) {
        synchronized (LOCK) {
            var result = new ArrayList<Entry>();
            boolean unread = false;
            try {
                var array = new JSONArray(prefs(c).getString("entries", "[]"));
                for (int i = 0; i < array.length(); i++) {
                    var o = array.getJSONObject(i);
                    if (NotificationPolicy.retained(o.getLong("time"), System.currentTimeMillis())) {
                        var entry = new Entry(
                            o.getString("id"), o.getString("type"), o.getString("title"), o.getString("detail"),
                            o.optString("target"), o.getLong("time"), o.optBoolean("read"));
                        if (!entry.read()) unread = true;
                        result.add(entry);
                    }
                }
                if (result.size() < array.length()) write(c, result);
            } catch (JSONException invalid) { /* Ignore incomplete history; source transactions remain in the archive. */ }
            cachedUnread = unread;
            return result;
        }
    }
    private static void write(Context c, List<Entry> entries) {
        var array = new JSONArray();
        boolean unread = false;
        try {
            for (var entry : entries.subList(0, Math.min(300, entries.size()))) {
                if (!entry.read()) unread = true;
                var o = new JSONObject();
                o.put("id", entry.id()).put("type", entry.type()).put("title", entry.title()).put("detail", entry.detail())
                    .put("target", entry.target()).put("time", entry.time()).put("read", entry.read());
                array.put(o);
            }
            prefs(c).edit().putString("entries", array.toString()).apply();
            cachedUnread = unread;
        } catch (JSONException impossible) { throw new IllegalArgumentException(impossible); }
    }
    static void add(Context c, String id, String type, String title, String detail, String target) {
        synchronized (LOCK) {
            var entries = read(c);
            entries.removeIf(e -> e.id().equals(id));
            entries.add(0, new Entry(id, type, title, detail, target, System.currentTimeMillis(), false));
            write(c, entries);
        }
    }
    static void mark(Context c, String id) {
        synchronized (LOCK) {
            write(c, read(c).stream().map(e -> id == null || id.equals(e.id())
                ? new Entry(e.id(), e.type(), e.title(), e.detail(), e.target(), e.time(), true) : e).collect(java.util.stream.Collectors.toList()));
        }
    }
    static boolean contains(Context c, String id) { return read(c).stream().anyMatch(e -> id.equals(e.id())); }
    static void clear(Context c) { synchronized (LOCK) { prefs(c).edit().clear().apply(); cachedUnread = false; } }
}

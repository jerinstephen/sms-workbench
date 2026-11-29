package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;
import java.time.LocalTime;

final class NotificationPreferences {
    final SharedPreferences prefs;
    NotificationPreferences(Context context) { prefs = context.getSharedPreferences("notification_preferences", Context.MODE_PRIVATE); }
    boolean enabled(String type) { return prefs.getBoolean(type, false); }
    void enabled(String type, boolean value) { prefs.edit().putBoolean(type, value).apply(); }
    boolean feature(String key, boolean initial) { return prefs.getBoolean("awareness_" + key, initial); }
    void featureSet(String key, boolean value) { prefs.edit().putBoolean("awareness_" + key, value).apply(); }
    int level() { return Math.max(0,Math.min(2,prefs.getInt("mindful_level",0))); }
    void level(int level) { prefs.edit().putInt("mindful_level",level).apply(); }
    String privacy() { return prefs.getString("privacy", "amounts"); }
    void privacy(String mode) { prefs.edit().putString("privacy", mode).apply(); }
    int start() { return prefs.getInt("quiet_start", 23 * 60); }
    int end() { return prefs.getInt("quiet_end", 7 * 60); }
    boolean quiet() {
        var time = LocalTime.now();
        return enabled("quiet") && NotificationPolicy.quiet(time.getHour() * 60 + time.getMinute(), start(), end());
    }
}

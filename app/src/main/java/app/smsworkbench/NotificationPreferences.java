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
    int level() { return Math.max(0,Math.min(2,prefs.getInt("mindful_level",1))); }
    void level(int level) { prefs.edit().putInt("mindful_level",level).apply(); }
    int budgetThreshold() { return Math.max(50, Math.min(99, prefs.getInt("budget_threshold", 85))); }
    void budgetThreshold(int pct) { prefs.edit().putInt("budget_threshold", Math.max(50, Math.min(99, pct))).apply(); }
    long bigSpendPausePaise() { return Math.max(0L, prefs.getLong("big_spend_pause_paise", 0L)); }
    void bigSpendPausePaise(long paise) { prefs.edit().putLong("big_spend_pause_paise", Math.max(0L, paise)).apply(); }
    String privacy() { return prefs.getString("privacy", "amounts"); }
    void privacy(String mode) { prefs.edit().putString("privacy", mode).apply(); }
    long lowBalancePaise() { return Math.max(0L, prefs.getLong("low_balance_paise", 0L)); }
    void lowBalancePaise(long value) { prefs.edit().putLong("low_balance_paise", Math.max(0L, value)).apply(); }
    int start() { return prefs.getInt("quiet_start", 23 * 60); }
    int end() { return prefs.getInt("quiet_end", 7 * 60); }
    boolean quiet() {
        var time = LocalTime.now();
        return enabled("quiet") && NotificationPolicy.quiet(time.getHour() * 60 + time.getMinute(), start(), end());
    }
}

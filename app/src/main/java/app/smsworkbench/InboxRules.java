package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;

final class InboxRules {
    private final SharedPreferences config;
    InboxRules(Context context) { config = context.getSharedPreferences("inbox_rules", Context.MODE_PRIVATE); }
    boolean on(String type, String id) { return config.getBoolean(type + ":" + id, false); }
    void set(String type, String id, boolean value) { config.edit().putBoolean(type + ":" + id, value).apply(); }
    boolean unread(Ledger.Message message) { return message.type == 1 && !on("read", CategoryReview.fingerprint(message)); }
    void read(Ledger.Message message, boolean value) { set("read", CategoryReview.fingerprint(message), value); }
    static String senderId(String sender) {
        if (sender == null) return "";
        return sender.matches("[+0-9 ()-]+") ? sender.replaceAll("[^0-9+]", "") : sender.trim().toUpperCase(Locale.ROOT);
    }
}

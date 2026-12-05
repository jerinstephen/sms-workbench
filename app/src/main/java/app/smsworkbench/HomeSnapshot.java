package app.smsworkbench;

import android.content.Context;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

record HomeSnapshot(String accountLabel, String balanceText, boolean estimated,
                    String spentText, String incomeText, int transactionCount,
                    String uncategorizedText, int uncategorizedCount, long updatedAt) {
    private static final String PREFS = "home_snapshot";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    static HomeSnapshot read(Context context) {
        var prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long at = prefs.getLong("updated_at", 0L);
        if (at <= 0L) return null;
        return new HomeSnapshot(
            prefs.getString("account", "Account"),
            prefs.getString("balance", "₹0"),
            prefs.getBoolean("estimated", false),
            prefs.getString("spent", "₹0"),
            prefs.getString("income", "₹0"),
            prefs.getInt("tx_count", 0),
            prefs.getString("uncat_text", ""),
            prefs.getInt("uncat_count", 0),
            at
        );
    }

    static void save(Context context, String accountLabel, BigDecimal balance, boolean estimated,
                     BigDecimal spent, BigDecimal income, int txCount, BigDecimal uncatAmount, int uncatCount) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("account", accountLabel == null ? "Account" : accountLabel)
            .putString("balance", balance == null ? "₹0" : Trip.money(CategorySplit.paise(balance)))
            .putBoolean("estimated", estimated)
            .putString("spent", spent == null ? "₹0" : Trip.money(CategorySplit.paise(spent)))
            .putString("income", income == null ? "₹0" : Trip.money(CategorySplit.paise(income)))
            .putInt("tx_count", txCount)
            .putString("uncat_text", uncatAmount == null ? "" : Trip.money(CategorySplit.paise(uncatAmount)))
            .putInt("uncat_count", uncatCount)
            .putLong("updated_at", System.currentTimeMillis())
            .apply();
    }

    static void clear(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }

    String formattedTime(ZoneId zone) {
        return Instant.ofEpochMilli(updatedAt).atZone(zone).format(TIME).toLowerCase(Locale.ENGLISH);
    }
}

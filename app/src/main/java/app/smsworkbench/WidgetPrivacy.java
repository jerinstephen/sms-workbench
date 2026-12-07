package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;

/** Privacy, quick-cash chip presets, and category-widget configuration stored cleanly on-device. */
final class WidgetPrivacy {
    private static final String PREFS = "spending_widget";
    private static final String KEY_HIDE_AMOUNTS = "hide_widget_amounts";
    private static final String KEY_FIRST_RUN_TIP_DISMISSED = "widget_privacy_tip_dismissed";
    private static final String KEY_CASH_CHIPS = "log_cash_chips";
    private static final String KEY_CATEGORY_PREFIX = "cat_widget_";

    private WidgetPrivacy() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Preserve both legacy privacy choices when consolidating them into one switch. */
    static boolean hideAmountsSetting(Context context) {
        var p = prefs(context);
        if (!p.contains(KEY_HIDE_AMOUNTS)) {
            // Missing legacy keys meant hidden too. Never expose either family on upgrade.
            boolean hide = !p.getBoolean("show_amounts", false)
                || !p.getBoolean("show_card_amounts", false);
            p.edit().putBoolean(KEY_HIDE_AMOUNTS, hide).apply();
        }
        return p.getBoolean(KEY_HIDE_AMOUNTS, true);
    }

    static boolean hideAmounts(Context context) {
        return GateActivity.pinEnabled(context) || hideAmountsSetting(context);
    }

    static void setHideAmounts(Context context, boolean hide) {
        prefs(context).edit()
            .putBoolean(KEY_HIDE_AMOUNTS, hide)
            .putBoolean(KEY_FIRST_RUN_TIP_DISMISSED, true)
            .apply();
        WidgetUpdater.updateAll(context);
        if(hide)AppTasks.execute(()->FinanceAlerts.refreshPrivacy(context.getApplicationContext()));
    }

    static boolean shouldShowFirstRunTip(Context context) {
        var p = prefs(context);
        return !p.getBoolean(KEY_FIRST_RUN_TIP_DISMISSED, false) && !hideAmountsSetting(context);
    }

    static void dismissFirstRunTip(Context context) {
        prefs(context).edit().putBoolean(KEY_FIRST_RUN_TIP_DISMISSED, true).apply();
    }

    static int[] cashChips(Context context) {
        String raw = prefs(context).getString(KEY_CASH_CHIPS, "50,100,200");
        String[] parts = raw.split(",");
        if (parts.length == 3) {
            try {
                int a = Math.max(1, Integer.parseInt(parts[0].trim()));
                int b = Math.max(1, Integer.parseInt(parts[1].trim()));
                int c = Math.max(1, Integer.parseInt(parts[2].trim()));
                return new int[]{a, b, c};
            } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
        }
        return new int[]{50, 100, 200};
    }

    static void setCashChips(Context context, int c1, int c2, int c3) {
        String encoded = Math.max(1, c1) + "," + Math.max(1, c2) + "," + Math.max(1, c3);
        prefs(context).edit().putString(KEY_CASH_CHIPS, encoded).apply();
        WidgetUpdater.update(context, WidgetType.LOG_CASH_4X1);
    }

    static String categoryForWidget(Context context, int appWidgetId) {
        return prefs(context).getString(KEY_CATEGORY_PREFIX + appWidgetId, "");
    }

    static void setCategoryForWidget(Context context, int appWidgetId, String categoryId) {
        prefs(context).edit().putString(KEY_CATEGORY_PREFIX + appWidgetId, categoryId == null ? "" : categoryId).apply();
        WidgetUpdater.update(context, WidgetType.CATEGORY_LIMIT_2X2);
    }

    static void removeCategoryForWidget(Context context, int appWidgetId) {
        prefs(context).edit().remove(KEY_CATEGORY_PREFIX + appWidgetId).apply();
    }
}

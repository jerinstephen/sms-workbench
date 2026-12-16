package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;

/** Shared amount privacy settings. */
final class WidgetPrivacy {
    private static final String PREFS = "spending_widget";
    private static final String KEY_HIDE_AMOUNTS = "hide_widget_amounts";
    private static final String KEY_FIRST_RUN_TIP_DISMISSED = "widget_privacy_tip_dismissed";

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

}

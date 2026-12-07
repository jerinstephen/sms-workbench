package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.widget.RemoteViews;

import java.util.Set;

/** Maps LogCashState (W8 4x1) to RemoteViews with customizable quick chips + custom bottom-sheet trigger. */
final class LogCashWidgetRenderer {
    private static final int RC_CHIP_BASE = 4801;
    private static final int RC_CUSTOM_PLUS = 4804;

    private LogCashWidgetRenderer() {}

    static void updateLogCash(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.AllWidgetStates states,
            Set<WidgetType> filter
    ) {
        if (manager == null || states == null || !filter.contains(WidgetType.LOG_CASH_4X1)) return;
        int[] ids = WidgetUpdater.widgetIds(manager, context, LogCashWidget.class);
        if (ids.length == 0) return;

        ThemeTokens tokens = WidgetTheme.tokens(context);
        manager.updateAppWidget(ids, buildLogCash(context, states.logCash(), tokens));
    }

    static RemoteViews buildLogCash(
            Context context,
            WidgetStateRepository.LogCashState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_log_cash);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.LOG_CASH_4X1, WidgetType.ROUTE_ACTIVITY,
                WidgetType.LOG_CASH_4X1.requestCode, null));

        views.setTextColor(R.id.log_cash_title, tokens.ink());
        views.setTextColor(R.id.log_cash_sub, tokens.muted());

        int[] chipIds = {R.id.log_cash_chip_1, R.id.log_cash_chip_2, R.id.log_cash_chip_3};
        int[] chips = state.chipRupees();
        int chipDrawable = WidgetTheme.chipDrawable(context, tokens);
        for (int i = 0; i < chipIds.length; i++) {
            int rupees = i < chips.length ? chips[i] : (i == 0 ? 50 : i == 1 ? 100 : 200);
            long paise = rupees * 100L;
            views.setInt(chipIds[i], "setBackgroundResource", chipDrawable);
            views.setTextColor(chipIds[i], tokens.ink());
            views.setTextViewText(chipIds[i], MoneyFormat.wholePaise(paise));
            views.setOnClickPendingIntent(chipIds[i],
                WidgetRenderer.actionBroadcast(context, WidgetActionReceiver.ACTION_LOG_CASH,
                    "cash_" + rupees, RC_CHIP_BASE + i, null, null, null, null, paise, "Quick Cash"));
        }

        views.setTextColor(R.id.log_cash_plus_btn, WidgetTheme.onRoseColor(tokens));
        views.setOnClickPendingIntent(R.id.log_cash_plus_btn,
            WidgetRenderer.activityLink(context, QuickCashActivity.class, "quick_cash", RC_CUSTOM_PLUS, 0));
        return views;
    }
}
